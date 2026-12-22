package blueprint.application;

import java.util.Set;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

import blueprint.workflowmodule.loanapproval.config.Permission;
import jakarta.servlet.http.HttpServletRequest;

/**
 * How users log in. This is the part of security which belongs to the application: it is the
 * same for every workflow module the application hosts, and it differs from one deployment to
 * the next. Which user may work on which user task is decided by the modules themselves (see
 * {@link Permission}).
 *
 * <p>
 * This blueprint logs in with HTTP Basic against six demo users, so a browser is enough to try
 * it. A real application takes its users from an identity provider instead, and maps their
 * roles to the authorities of its modules.
 * </p>
 */
@Configuration
public class SecurityConfiguration {

  /** The methods which only read and never change anything. */
  private static final Set<String> READING_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

  /**
   * Every request below {@code /loan-approval/api}, the API of the workflow module, needs a
   * user who logged in. Everything else is not touched, for example the web applications of
   * an embedded BPMS, which bring their own login.
   *
   * <p>
   * A browser keeps the HTTP Basic login and sends it with every later request to this
   * application, also with a request which a page of another site starts, for example a form
   * which posts to an endpoint. So CSRF protection stays on for every request which may change
   * something and which a browser sends for another site. The browser names the site in the
   * header {@code Sec-Fetch-Site}, which no page can set. No CSRF token is handed out, so such
   * a request is always refused with 403. Clients which are not browsers, a CRM or curl, send
   * no such header, and a page of this application's own origin is let in. An application
   * whose own pages log in with a session cookie keeps the token check of Spring Security for
   * every request.
   * </p>
   *
   * @param http The builder of the filter chain.
   * @return The filter chain for the API.
   * @throws Exception If the chain cannot be built.
   */
  @Bean
  public SecurityFilterChain api(
      final HttpSecurity http) throws Exception {

    return http
        .securityMatcher("/loan-approval/api/**")
        .authorizeHttpRequests(requests -> requests
            .anyRequest()
            .authenticated())
        .httpBasic(Customizer.withDefaults())
        .csrf(csrf -> csrf.requireCsrfProtectionMatcher(SecurityConfiguration::changesSomethingForAnotherSite))
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();

  }

  /**
   * Whether a browser sent this request for a page of another site, and whether it may change
   * something. GET, HEAD, OPTIONS and TRACE only read.
   *
   * <p>
   * {@code same-origin} is a page of this application, {@code none} is an address the user
   * typed or a bookmark. {@code same-site} is another origin on the same site, for example
   * another port of {@code localhost}, and is refused like {@code cross-site}.
   * </p>
   *
   * @param request The request.
   * @return {@code true} if the request has to be refused.
   */
  static boolean changesSomethingForAnotherSite(
      final HttpServletRequest request) {

    if (READING_METHODS.contains(request.getMethod())) {
      return false;
    }
    final var site = request.getHeader("Sec-Fetch-Site");
    return site != null && !site.equals("same-origin") && !site.equals("none");

  }

  /**
   * The demo users. The password is {@code demo} for all of them. A real application does not
   * keep users here.
   *
   * <ul>
   * <li>{@code alice} and {@code erin} are advisors. They request loans and call their
   * customers.</li>
   * <li>{@code lea} leads the advisors and hands a customer to another advisor.</li>
   * <li>{@code bob} assesses risks.</li>
   * <li>{@code carol} assesses risks and approves loans, so the four-eyes principle matters
   * for her.</li>
   * <li>{@code dave} approves loans.</li>
   * </ul>
   *
   * @return The demo users.
   */
  @Bean
  public UserDetailsService demoUsers() {

    return new InMemoryUserDetailsManager(
        user("alice", Permission.REQUEST_LOAN, Permission.CALL_CUSTOMER), user("erin", Permission.REQUEST_LOAN,
            Permission.CALL_CUSTOMER), user("lea", Permission.CHANGE_ADVISOR), user("bob",
                Permission.ASSESS_RISK), user("carol", Permission.ASSESS_RISK,
                    Permission.APPROVE_LOAN), user("dave", Permission.APPROVE_LOAN));

  }

  private static UserDetails user(
      final String name,
      final String... authorities) {

    return User
        .withUsername(name)
        .password("{noop}demo")
        .authorities(authorities)
        .build();

  }

}
