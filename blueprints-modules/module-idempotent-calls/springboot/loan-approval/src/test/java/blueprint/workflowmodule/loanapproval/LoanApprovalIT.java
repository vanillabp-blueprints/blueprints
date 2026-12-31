package blueprint.workflowmodule.loanapproval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import blueprint.workflowmodule.WorkflowModuleTest;
import blueprint.workflowmodule.loanapproval.client.LoanApprovalApi;
import blueprint.workflowmodule.loanapproval.model.AggregateRepository;
import jakarta.persistence.EntityManager;

/**
 * The integration test of this workflow module. It plays a caller which sends a request twice,
 * and it does so over HTTP, because the key travels in a header.
 *
 * <p>
 * Each workflow has one aggregate. So the test counts the aggregates to say how many workflows
 * were started. It asks the BPMS nothing.
 * </p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class LoanApprovalIT extends WorkflowModuleTest {

  /** The other side of the API, for the tests which need the transaction of a request. */
  @Autowired
  private ApiController api;

  @Autowired
  private AggregateRepository loanApprovals;

  @Autowired
  private TransactionTemplate transaction;

  @Autowired
  private EntityManager database;

  /** The port of the application under test. */
  @LocalServerPort
  private int port;

  /** The caller. The build generates it from the OpenAPI file of the module. */
  private LoanApprovalApi caller;

  @BeforeEach
  public void createCaller() {

    caller = callerWith(RestClient.builder());

  }

  private LoanApprovalApi callerWith(
      final RestClient.Builder client) {

    return HttpServiceProxyFactory
        .builderFor(RestClientAdapter.create(client
            .baseUrl("http://localhost:"
                + port)
            .build()))
        .build()
        .createClient(LoanApprovalApi.class);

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
        loanApprovals,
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

    // The generated caller cannot forget a header which the OpenAPI file requires. So this one
    // loses it on the way.
    final var forgetfulCaller = callerWith(RestClient
        .builder()
        .requestInterceptor((
            outgoing,
            body,
            execution) -> {
          outgoing.getHeaders().remove("Idempotency-Key");
          return execution.execute(outgoing, body);
        }));
    assertThat(statusOf(() -> forgetfulCaller.start(newKey(), 5000)))
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(statusOf(() -> caller.start("", 5000)))
        .isEqualTo(HttpStatus.BAD_REQUEST);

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
      } catch (RestClientResponseException e) {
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
        .isSubsetOf(loanRequestId, HttpStatus.CONFLICT);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);

  }

  @Test
  public void aRepetitionIsSentAwayIfTheFirstRequestIsStillRunning() {

    final var before = numberOfWorkflows();
    final var idempotencyKey = newKey();

    // This transaction stands for the first request. It has reserved the key and has not
    // committed yet. The repetition waits for it.
    final var repetition = transaction.execute(status -> {
      api.start(idempotencyKey, 5000);
      final var sent = CompletableFuture.supplyAsync(() -> statusOf(() -> caller.start(idempotencyKey, 5000)));
      await()
          .atMost(TIMEOUT)
          // This thread has the transaction.
          .pollInSameThread()
          .until(this::theRepetitionWaitsForTheKey);
      return sent;
    });

    assertThat(repetition).succeedsWithin(TIMEOUT).isEqualTo(HttpStatus.CONFLICT);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);

    // Later the caller tries again, and gets the answer.
    final var loanRequestId = caller.start(idempotencyKey, 5000);
    assertThat(awaitAggregate(loanApprovals, loanRequestId).getRequestId())
        .isEqualTo(idempotencyKey);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);

  }

  @Test
  public void aRollbackGivesTheKeyBack() {

    final var before = numberOfWorkflows();
    final var idempotencyKey = newKey();

    transaction.executeWithoutResult(status -> {
      api.start(idempotencyKey, 5000);
      status.setRollbackOnly();
    });
    assertThat(numberOfWorkflows()).isEqualTo(before);

    final var loanRequestId = caller.start(idempotencyKey, 5000);
    assertThat(numberOfWorkflows()).isEqualTo(before + 1);
    assertThat(awaitAggregate(loanApprovals, loanRequestId).getRequestId())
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

    return loanApprovals.count();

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

  private static HttpStatusCode statusOf(
      final ThrowingCallable request) {

    return statusOf(catchThrowableOfType(RestClientResponseException.class, request));

  }

  private static HttpStatusCode statusOf(
      final RestClientResponseException refusal) {

    return refusal.getStatusCode();

  }

}
