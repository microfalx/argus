package net.microfalx.argus.spring.deploy;

import de.codecentric.boot.admin.server.config.AdminServerProperties;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Secures the Spring Boot Admin UI and REST API.
 * <p>
 * The credentials come from {@code spring.security.user.name}/{@code spring.security.user.password}, which are
 * mapped to the {@code SBA_USERNAME}/{@code SBA_PASSWORD} environment variables in {@code application.properties}.
 * If no password is configured, security is disabled (everything is accessible) and a warning is logged.
 * <p>
 * The registration endpoint ({@code POST /instances}, {@code DELETE /instances/{id}}) stays open, so any
 * application can register (and deregister) itself without credentials. The status endpoint ({@code GET /status})
 * is also open, so the application can be validated without credentials.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfiguration {

    private static final Logger LOGGER = LoggerFactory.getLogger(SecurityConfiguration.class);

    static final String PASSWORD_PROPERTY = "spring.security.user.password";

    private static final PathPatternRequestMatcher.Builder MATCHER = PathPatternRequestMatcher.withDefaults();

    private final AdminServerProperties adminServer;
    private final WebEndpointProperties webEndpoint;

    public SecurityConfiguration(AdminServerProperties adminServer, WebEndpointProperties webEndpoint) {
        this.adminServer = adminServer;
        this.webEndpoint = webEndpoint;
    }

    /**
     * Returns whether security is enabled, which happens only when a password is configured.
     *
     * @param environment the environment
     * @return {@code true} if a password is configured, {@code false} otherwise
     */
    static boolean isEnabled(Environment environment) {
        return StringUtils.hasText(environment.getProperty(PASSWORD_PROPERTY));
    }

    @Bean
    @Conditional(Disabled.class)
    public SecurityFilterChain openFilterChain(HttpSecurity http) throws Exception {
        LOGGER.warn("Security is DISABLED since no password is configured (SBA_PASSWORD environment variable); "
                + "the UI, the REST API, the actuator endpoints and the health report are accessible to everybody");
        http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin))
                .csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }

    /**
     * Replaces the default user (with a generated password) registered by Spring Boot when security is disabled.
     */
    @Bean
    @Conditional(Disabled.class)
    public UserDetailsService noUsers() {
        return new InMemoryUserDetailsManager();
    }

    @Bean
    @Conditional(Enabled.class)
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        SavedRequestAwareAuthenticationSuccessHandler successHandler = new SavedRequestAwareAuthenticationSuccessHandler();
        successHandler.setTargetUrlParameter("redirectTo");
        successHandler.setDefaultTargetUrl(adminServer.path("/"));

        String actuator = webEndpoint.getBasePath();
        http.authorizeHttpRequests(requests -> requests
                        .requestMatchers(MATCHER.matcher(adminServer.path("/assets/**"))).permitAll()
                        .requestMatchers(MATCHER.matcher(adminServer.path("/login"))).permitAll()
                        // used to validate the application (container health checks, load balancers, etc)
                        .requestMatchers(MATCHER.matcher(HttpMethod.GET, StatusController.PATH)).permitAll()
                        // registration is open to everybody
                        .requestMatchers(MATCHER.matcher(HttpMethod.POST, adminServer.path("/instances"))).permitAll()
                        .requestMatchers(MATCHER.matcher(HttpMethod.DELETE, adminServer.path("/instances/*"))).permitAll()
                        // health (details only when authorized) and info of the SBA itself
                        .requestMatchers(MATCHER.matcher(actuator + "/health"), MATCHER.matcher(actuator + "/health/**"),
                                MATCHER.matcher(actuator + "/info")).permitAll()
                        // the report checks the session or the report token on its own
                        .requestMatchers(MATCHER.matcher(ReportController.PATH), MATCHER.matcher(ReportController.PATH + "/**")).permitAll()
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .anyRequest().authenticated())
                .formLogin(login -> login.loginPage(adminServer.path("/login")).successHandler(successHandler))
                .logout(logout -> logout.logoutUrl(adminServer.path("/logout")))
                // used by the SBA to poll its own actuator endpoints (credentials passed as instance metadata)
                .httpBasic(Customizer.withDefaults())
                // the health report is displayed in an iframe by the SBA UI
                .headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin))
                .csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .ignoringRequestMatchers(
                                MATCHER.matcher(HttpMethod.POST, adminServer.path("/instances")),
                                MATCHER.matcher(HttpMethod.DELETE, adminServer.path("/instances/*")),
                                MATCHER.matcher(actuator + "/**")))
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class);
        return http.build();
    }

    static class Enabled implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return isEnabled(context.getEnvironment());
        }
    }

    static class Disabled implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !isEnabled(context.getEnvironment());
        }
    }

    /**
     * Spring Security defers loading the CSRF token, so the {@code XSRF-TOKEN} cookie (read by the SBA UI) would
     * never be written; touching the token forces it into the cookie.
     */
    private static class CsrfCookieFilter extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (csrfToken != null) csrfToken.getToken();
            chain.doFilter(request, response);
        }
    }
}
