package blueprint.application;

import java.util.Optional;
import java.util.Set;

import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerRequestFilter;

import jakarta.ws.rs.container.ContainerRequestContext;

/**
 * Refuses a request to the API of the workflow module which a browser sent for a page of
 * another site, if the request may change something.
 *
 * <p>
 * A browser keeps the HTTP Basic login and sends it with every later request to this
 * application, also with a request which a page of another site starts, for example a form
 * which posts to an endpoint. The browser names the site in the header {@code Sec-Fetch-Site},
 * which no page can set. {@code same-origin} is a page of this application, {@code none} is an
 * address the user typed or a bookmark; both are let in. {@code same-site} is another origin
 * on the same site, for example another port of {@code localhost}, and is refused like
 * {@code cross-site}. Clients which are not browsers, a CRM or curl, send no such header and
 * are let in. GET, HEAD, OPTIONS and TRACE only read, so they are let in as well.
 * </p>
 *
 * <p>
 * The filter runs before the request is matched to an endpoint, so it covers every endpoint
 * below {@code /loan-approval/api}, also one added later.
 * </p>
 */
public class RequestsFromAnotherSite {

  /** The methods which only read and never change anything. */
  private static final Set<String> READING_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

  /**
   * Answers 403 to a request which changes something for another site.
   *
   * @param request The request.
   * @return 403 for a refused request, nothing for every other one.
   */
  @ServerRequestFilter(preMatching = true)
  public Optional<RestResponse<Void>> refuseRequestsFromAnotherSite(
      final ContainerRequestContext request) {

    if (!request
        .getUriInfo()
        .getPath()
        .startsWith("/loan-approval/api/")) {
      return Optional.empty();
    }
    if (READING_METHODS.contains(request.getMethod())) {
      return Optional.empty();
    }
    final var site = request.getHeaderString("Sec-Fetch-Site");
    if (site == null || site.equals("same-origin") || site.equals("none")) {
      return Optional.empty();
    }
    return Optional.of(RestResponse.status(RestResponse.Status.FORBIDDEN));

  }

}
