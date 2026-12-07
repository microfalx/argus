package net.microfalx.argus.spring.deploy;

import lombok.extern.slf4j.Slf4j;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.report.Report;
import net.microfalx.argus.report.ReportService;
import net.microfalx.lang.EnumUtils;
import net.microfalx.resource.Resource;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.Objects;

import static java.nio.charset.StandardCharsets.UTF_8;
import static net.microfalx.lang.ExceptionUtils.getRootCauseDescription;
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
@Slf4j
@RestController
@RequestMapping(ReportController.PATH)
public class ReportController {

    static final String PATH = "/support/report";

    private final Environment environment;

    public ReportController(Environment environment) {
        this.environment = environment;
    }

    @GetMapping(produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<StreamingResponseBody> report(@RequestParam(value = "dynamic", defaultValue = "true") boolean dynamic,
                                                        @RequestParam(value = "token", required = false) String token,
                                                        @RequestParam(value = "theme", required = false) String theme) {
        return render(null, dynamic, token, theme);
    }

    @GetMapping(value = "{id}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<StreamingResponseBody> fragment(@PathVariable("id") String id,
                                                          @RequestParam(value = "dynamic", defaultValue = "true") boolean dynamic,
                                                          @RequestParam(value = "token", required = false) String token,
                                                          @RequestParam(value = "theme", required = false) String theme) {
        return render(id, dynamic, token, theme);
    }

    private ResponseEntity<StreamingResponseBody> render(String fragment, boolean dynamic, String token, String theme) {
        if (!isAuthorized(token)) {
            return error(HttpStatus.FORBIDDEN, "Authentication or a valid report token is required");
        }
        try {
            Report report = ReportService.getInstance().createReport().setDynamic(dynamic);
            if (isNotEmpty(fragment)) report.setFragment(fragment);
            if (isNotEmpty(theme)) report.setTheme(EnumUtils.fromName(Report.Theme.class, theme, report.getTheme()));
            Resource body = Resource.temporary("report", "html");
            report.render(body);
            StreamingResponseBody stream = outputStream -> {
                try (var inputStream = body.getInputStream()) {
                    inputStream.transferTo(outputStream);
                }
            };
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_HTML_VALUE).body(stream);
        } catch (Exception e) {
            LOGGER.warn("Failed to generate report, root cause: {}", getRootCauseDescription(e));
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "Error generating report: " + getRootCauseDescription(e));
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

    private ResponseEntity<StreamingResponseBody> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN_VALUE)
                .body(outputStream -> outputStream.write(message.getBytes(UTF_8)));
    }
}
