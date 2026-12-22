package blueprint.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * A browser sends the HTTP Basic login it keeps with every request to the application, also
 * with one which a page of another site starts. {@link SecurityConfiguration} refuses such a
 * request if it may change something, and lets in the same request from a client which is not
 * a browser and from a page of the application's own origin.
 *
 * <p>
 * The request says that the advisor did not reach the customer. It is a POST without a body,
 * the kind of request a form of another site can send. The loan request does not exist, so a request which gets through
 * answers 404. A refused one answers 403 before it reaches the workflow module.
 * </p>
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public class RequestsFromAnotherSiteTest {

  private static final int REFUSED = 403;

  private static final int UNKNOWN_LOAN_REQUEST = 404;

  @LocalServerPort
  private int port;

  private final HttpClient client = HttpClient.newHttpClient();

  @Test
  public void aBrowserRequestForAnotherSiteIsRefused() throws Exception {

    assertThat(send("cross-site")).isEqualTo(REFUSED);

  }

  @Test
  public void aBrowserRequestForAnotherOriginOfTheSameSiteIsRefused() throws Exception {

    assertThat(send("same-site")).isEqualTo(REFUSED);

  }

  @Test
  public void aBrowserRequestOfTheApplicationsOwnOriginIsLetIn() throws Exception {

    assertThat(send("same-origin")).isEqualTo(UNKNOWN_LOAN_REQUEST);

  }

  @Test
  public void aClientWhichIsNotABrowserIsLetIn() throws Exception {

    assertThat(send(null)).isEqualTo(UNKNOWN_LOAN_REQUEST);

  }

  private int send(
      final String fetchSite) throws Exception {

    final var login = Base64
        .getEncoder()
        .encodeToString("alice:demo".getBytes(StandardCharsets.UTF_8));
    final var request = HttpRequest
        .newBuilder(URI.create("http://localhost:"
            + port
            + "/loan-approval/api/no-such-loan-request/call-customer/no-such-task/not-reached"))
        .header("Authorization", "Basic "
            + login)
        .header("Content-Type", "application/json")
        .method("POST", HttpRequest.BodyPublishers.ofString(""));
    if (fetchSite != null) {
      request.header("Sec-Fetch-Site", fetchSite);
    }
    return client
        .send(request.build(), HttpResponse.BodyHandlers.discarding())
        .statusCode();

  }

}
