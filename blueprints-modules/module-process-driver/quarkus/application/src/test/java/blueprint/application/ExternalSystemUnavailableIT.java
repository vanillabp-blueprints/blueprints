package blueprint.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.util.Map;

import org.junit.jupiter.api.Test;

import blueprint.workflowmodule.loanapproval.api.client.LoanApprovalApi;
import blueprint.workflowmodule.loanapproval.api.client.model.Unavailable;
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

/**
 * What a user sees when a system around the application does not answer.
 *
 * <p>
 * The test runs the application in the profile {@code real}, the way it runs in production. The
 * addresses of the real systems come from the environment there. Here they point at a port where
 * nothing answers. So no simulator is needed, and none may answer.
 * </p>
 */
@QuarkusTest
@WithTestResource(ExternalSystemUnavailableIT.TheRealSystemsAreMissing.class)
public class ExternalSystemUnavailableIT {

  /**
   * The environment variables of the profile 'real', as an operator would set them.
   */
  public static class TheRealSystemsAreMissing implements QuarkusTestResourceLifecycleManager {

    @Override
    public Map<String, String> start() {

      // A port which was free a moment ago, so nothing answers there.
      final var nowhere = "http://localhost:"
          + freePort();

      return Map.of(
          "CREDIT_RATING_URL", nowhere,
          "E_SIGNATURE_URL", nowhere,
          "E_SIGNATURE_CALLBACK_URL", "http://localhost:8080/e-signature/callback",
          "BUSINESS_COCKPIT_URL", nowhere);

    }

    @Override
    public void stop() {

      // Nothing was started.

    }

  }

  @TestHTTPResource
  URI application;

  @Test
  public void aMissingCreditRatingIsA503WhichNamesItsRole() {

    // The API of the module, through the client the build generates from its OpenAPI file.
    final var loanApproval = QuarkusRestClientBuilder
        .newBuilder()
        .baseUri(application)
        .build(LoanApprovalApi.class);

    final var refused = catchThrowableOfType(
        WebApplicationException.class,
        () -> loanApproval.request("C-1001", "Jane Doe", 5000));

    assertThat(refused.getResponse().getStatus()).isEqualTo(Response.Status.SERVICE_UNAVAILABLE.getStatusCode());
    final var answer = refused.getResponse().readEntity(Unavailable.class);
    assertThat(answer.getExternalSystem()).isEqualTo("credit-rating");
    assertThat(answer.getStatus()).isEqualTo(Response.Status.SERVICE_UNAVAILABLE.getStatusCode());

  }

  private static int freePort() {

    try (var socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException("No free port", e);
    }

  }

}
