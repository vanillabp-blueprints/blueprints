package blueprint.workflowmodule.loanapproval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import blueprint.workflowmodule.WorkflowModuleTest;
import blueprint.workflowmodule.loanapproval.client.LoanApprovalApi;
import blueprint.workflowmodule.loanapproval.model.AggregateRepository;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

/**
 * The integration test of this workflow module. It plays a caller which sends a request twice,
 * and it does so over HTTP, because the key travels in a header.
 *
 * <p>
 * Each workflow has one aggregate. So the test counts the aggregates to say how many workflows
 * were started. It asks the BPMS nothing.
 * </p>
 */
@QuarkusTest
public class LoanApprovalIT extends WorkflowModuleTest {

  /** The other side of the API, for the tests which need the transaction of a request. */
  @Inject
  ApiController api;

  @Inject
  AggregateRepository loanApprovals;

  @Inject
  EntityManager database;

  /** The address of the application under test. */
  @TestHTTPResource("/")
  URI application;

  /** The caller. The build generates it from the OpenAPI file of the module. */
  private LoanApprovalApi caller;

  @BeforeEach
  public void createCaller() {

    caller = QuarkusRestClientBuilder
        .newBuilder()
        .baseUri(application)
        .build(LoanApprovalApi.class);

  }

  @Test
  public void theSameRequestTwiceStartsOneWorkflow() {

    final var before = numberOfWorkflows();
    final var idempotencyKey = newKey();

    final var answer = caller.start(idempotencyKey, 5000);
    final var answerToTheRepetition = caller.start(idempotencyKey, 5000);

    assertThat(answerToTheRepetition).isEqualTo(answer);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);

    final var loanRequest = awaitAggregate(
        loanApprovals::findByIdOptional,
        answer,
        aggregate -> aggregate.getCreditRating() != null);
    assertThat(loanRequest.getCreditRating()).isEqualTo(50);

    // The workflow has ended meanwhile. The answer is still the same, because it is read from the
    // aggregate.
    assertThat(caller.start(idempotencyKey, 5000)).isEqualTo(answer);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);

  }

  @Test
  public void twoKeysStartTwoWorkflows() {

    final var before = numberOfWorkflows();

    final var answer = caller.start(newKey(), 5000);
    final var otherAnswer = caller.start(newKey(), 5000);

    assertThat(otherAnswer).isNotEqualTo(answer);
    assertThat(numberOfWorkflows()).isEqualTo(before + 2);

  }

  @Test
  public void aRequestWithoutAKeyIsRefused() {

    final var before = numberOfWorkflows();

    // The generated caller leaves a header out which has no value.
    assertThat(statusOf(() -> caller.start(null, 5000)))
        .isEqualTo(Response.Status.BAD_REQUEST);
    assertThat(statusOf(() -> caller.start("", 5000)))
        .isEqualTo(Response.Status.BAD_REQUEST);

    assertThat(numberOfWorkflows()).isEqualTo(before);

  }

  @Test
  public void twoRequestsAtTheSameTimeStartOneWorkflow() throws Exception {

    final var before = numberOfWorkflows();
    final var idempotencyKey = newKey();
    final var bothAreReady = new CyclicBarrier(2);
    final Callable<Object> request = () -> {
      bothAreReady.await();
      try {
        return caller.start(idempotencyKey, 5000);
      } catch (WebApplicationException e) {
        return statusOf(e);
      }
    };

    final List<Object> answers = new ArrayList<>();
    try (var callers = Executors.newFixedThreadPool(2)) {
      for (final var answer : callers.invokeAll(List.of(request, request))) {
        answers.add(answer.get());
      }
    }

    // The second one either came after the commit of the first one and got its answer, or it was
    // sent away.
    final var loanRequestId = caller.start(idempotencyKey, 5000);
    assertThat(answers)
        .contains(loanRequestId)
        .isSubsetOf(loanRequestId, Response.Status.CONFLICT);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);

  }

  @Test
  public void aRepetitionIsSentAwayIfTheFirstRequestIsStillRunning() {

    final var before = numberOfWorkflows();
    final var idempotencyKey = newKey();

    // This transaction stands for the first request. It has reserved the key and has not
    // committed yet. The repetition waits for it.
    final var repetition = QuarkusTransaction.requiringNew().call(() -> {
      api.start(idempotencyKey, 5000);
      final var sent = CompletableFuture.supplyAsync(() -> statusOf(() -> caller.start(idempotencyKey, 5000)));
      await()
          .atMost(TIMEOUT)
          // This thread has the transaction.
          .pollInSameThread()
          .until(this::theRepetitionWaitsForTheKey);
      return sent;
    });

    assertThat(repetition).succeedsWithin(TIMEOUT).isEqualTo(Response.Status.CONFLICT);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);

    // Later the caller tries again, and gets the answer.
    final var loanRequestId = caller.start(idempotencyKey, 5000);
    assertThat(awaitAggregate(loanApprovals::findByIdOptional, loanRequestId).getRequestId())
        .isEqualTo(idempotencyKey);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);

  }

  @Test
  public void aRollbackGivesTheKeyBack() {

    final var before = numberOfWorkflows();
    final var idempotencyKey = newKey();

    QuarkusTransaction.begin();
    api.start(idempotencyKey, 5000);
    QuarkusTransaction.rollback();
    assertThat(numberOfWorkflows()).isEqualTo(before);

    final var loanRequestId = caller.start(idempotencyKey, 5000);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);
    assertThat(awaitAggregate(loanApprovals::findByIdOptional, loanRequestId).getRequestId())
        .isEqualTo(idempotencyKey);

  }

  @Test
  public void thePageWhichPlaysTheCallerIsServed() {

    assertThat(caller.startForm()).contains("Idempotency-Key", "Request the loan");

  }

  private static String newKey() {

    return UUID.randomUUID().toString();

  }

  private long numberOfWorkflows() {

    return QuarkusTransaction.requiringNew().call(loanApprovals::count);

  }

  /**
   * Whether the repetition got as far as the database, where it has to wait. H2, the database of
   * this test, knows what every connection does at the moment.
   */
  private boolean theRepetitionWaitsForTheKey() {

    return !database
        .createNativeQuery(
            "SELECT 1 FROM INFORMATION_SCHEMA.SESSIONS WHERE EXECUTING_STATEMENT LIKE 'INSERT INTO VANILLABP_IDEMPOTENT_CALL%'")
        .getResultList()
        .isEmpty();

  }

  private static Response.StatusType statusOf(
      final ThrowingCallable request) {

    return statusOf(catchThrowableOfType(WebApplicationException.class, request));

  }

  private static Response.StatusType statusOf(
      final WebApplicationException refusal) {

    return refusal
        .getResponse()
        .getStatusInfo()
        .toEnum();

  }

}
