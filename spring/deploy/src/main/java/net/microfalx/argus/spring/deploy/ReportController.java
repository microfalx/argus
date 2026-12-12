package net.microfalx.argus.spring.deploy;

import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.report.ReportService;
import net.microfalx.argus.spring.report.ReportHelper;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.Objects;

import static net.microfalx.lang.StringUtils.isEmpty;
import static net.microfalx.lang.StringUtils.isNotEmpty;

/**
 * Serves the Argus health report of the SBA itself, at the path advertised by the {@code health} indicator
 * (displayed by the "Health Report" tab).
 * <p>
 * When security is disabled (no password configured) the report is accessible to everybody; otherwise it is
 * available to authenticated users, or to anybody presenting the report token
 * (see {@link net.microfalx.argus.api.HealthSettings#getReportToken()}).
 */
@RestController
@RequestMapping(ReportController.PATH)
public class ReportController implements net.microfalx.argus.spring.report.ReportController {

    private final Environment environment;
    private final ReportHelper helper;

    public ReportController(Environment environment) {
        this.environment = environment;
        this.helper = new ReportHelper(() -> ReportService.getInstance().createReport(), this::checkToken);
    }

    @Override
    public ResponseEntity<StreamingResponseBody> home(boolean dynamic, boolean secure, String token, String theme,
                                                      String navTheme, boolean navCollapsed) {
        return helper.home(dynamic, secure, token, theme, navTheme, navCollapsed);
    }

    @Override
    public ResponseEntity<StreamingResponseBody> fragment(String id, boolean dynamic, boolean secure, String token) {
        return helper.fragment(id, dynamic, secure, token);
    }

    private void checkToken(String token) {
        if (!isAuthorized(token)) {
            throw new SecurityException("Authentication or a valid report token is required");
        }
    }

    private boolean isAuthorized(String token) {
        if (!SecurityConfiguration.isEnabled(environment)) return true;
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)) {
            return true;
        }
        String expectedToken = HealthService.getInstance().getSettings().getReportToken();
        return isNotEmpty(expectedToken) && !isEmpty(token) && Objects.equals(expectedToken, token);
    }
}
