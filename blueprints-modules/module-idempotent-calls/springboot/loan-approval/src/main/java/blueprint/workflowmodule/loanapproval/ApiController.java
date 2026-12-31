package blueprint.workflowmodule.loanapproval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import blueprint.workflowmodule.loanapproval.api.LoanApprovalApi;
import io.vanillabp.integration.spi.IdempotentCalls;
import io.vanillabp.integration.spi.IdempotentCalls.Guarantee;
import io.vanillabp.integration.spi.SameCallIsRunningException;
import lombok.extern.slf4j.Slf4j;

/**
 * The API of this use case. A caller may send the same request twice, for example because the
 * first answer got lost. The workflow starts once, and both requests get the same answer.
 *
 * <p>
 * It talks to {@link Service}, and to {@link IdempotentCalls} of VanillaBP. That a request comes
 * twice is a matter of HTTP, so it is settled here. The business code never sees the second one.
 * </p>
 *
 * <p>
 * The paths, the parameters and the answers come from {@link LoanApprovalApi}, the interface the
 * build generates from {@code src/main/resources/loan-approval/openapi/loan-approval.yaml}. This
 * class only implements it.
 * </p>
 */
@Slf4j
@RestController
public class ApiController implements LoanApprovalApi {

  /** The page which plays the caller, below the directory of this module like every resource. */
  private static final String START_FORM = "/loan-approval/start-form.html";

  @Autowired
  private Service loanApproval;

  @Autowired
  private IdempotentCalls idempotentCalls;

  /**
   * Shows the page which plays the caller. This is the one URL the README names.
   *
   * @return A page whose button sends the same request each time it is pressed.
   */
  @Override
  public String startForm() {

    try (var page = ApiController.class.getResourceAsStream(START_FORM)) {
      return new String(page.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }

  }

  /**
   * Starts a loan approval, once per key.
   *
   * <p>
   * {@code @Transactional} is the border of the promise. The reserved key, the aggregate and the
   * started workflow are in this one transaction, so they commit together or not at all. After a
   * rollback the key is free again, and the next request starts the workflow. The promise covers
   * nothing beyond this transaction: a mail sent in here may go out twice.
   * </p>
   *
   * @param idempotencyKey The key the caller gave this request.
   * @param amount         The amount requested.
   * @return The id of the loan request, the same one for each repetition.
   */
  @Override
  @Transactional
  public String start(
      final String idempotencyKey,
      final Integer amount) {

    // Without a key, nobody can tell a repetition from a new request. Accepting such a request
    // would work until the first answer gets lost, and then start a second workflow. A refusal
    // shows the mistake to whoever writes the caller. Spring refuses a missing header itself,
    // because the OpenAPI file says it is required. An empty one gets here.
    if (idempotencyKey.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The header 'Idempotency-Key' is empty");
    }

    // This blueprint has no login. A real application puts the name of the caller in front of the
    // key. Otherwise two customers who send the same key share one loan approval.
    final var requestId = idempotencyKey;

    return idempotentCalls.onceForKey(
        "loan-approval/start/"
            + requestId,
        Guarantee.AT_LEAST_ONCE,
        () -> startLoanApproval(requestId, amount),
        () -> loanRequestIdOf(requestId));

  }

  private String startLoanApproval(
      final String requestId,
      final Integer amount) {

    final var loanRequestId = UUID.randomUUID().toString();

    loanApproval.request(loanRequestId, requestId, amount);

    log.info(
        "Show the result -> http://localhost:8080/loan-approval/api/{}",
        loanRequestId);

    return loanRequestId;

  }

  /**
   * Answers a repetition. No answer was stored, so this reads the workflow aggregate again.
   * The aggregate is there, because it was committed together with the key.
   */
  private String loanRequestIdOf(
      final String requestId) {

    final var loanRequestId = loanApproval
        .getByRequest(requestId)
        .orElseThrow()
        .getLoanRequestId();

    log.info("The request for loan approval '{}' came again, so nothing is started", loanRequestId);

    return loanRequestId;

  }

  /**
   * The same request runs in another transaction at this moment. Nobody knows yet whether that
   * one commits, so there is no answer to give. The caller sends the request again later.
   *
   * @param e What VanillaBP reported. The transaction of this request is rolled back already.
   * @return The status 409.
   */
  @ExceptionHandler(SameCallIsRunningException.class)
  public ResponseEntity<Void> sameRequestIsRunning(
      final SameCallIsRunningException e) {

    return ResponseEntity
        .status(HttpStatus.CONFLICT)
        .build();

  }

  /**
   * Shows what the process did, which is the second half of operating it in a browser.
   *
   * @param loanRequestId The id returned by starting the process.
   * @return The workflow aggregate as it is stored right now.
   */
  @Override
  public String show(
      final String loanRequestId) {

    return loanApproval
        .get(loanRequestId)
        .map(Object::toString)
        .orElse("unknown loan request '"
            + loanRequestId
            + "'");

  }

}
