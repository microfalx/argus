package net.microfalx.argus.spring.report;

import lombok.extern.slf4j.Slf4j;
import net.microfalx.argus.api.Failure;
import net.microfalx.argus.report.Report;
import net.microfalx.lang.EnumUtils;
import net.microfalx.resource.Resource;
import org.slf4j.event.Level;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.nio.charset.StandardCharsets.UTF_8;
import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.StringUtils.isNotEmpty;

/**
 * Renders reports on behalf of a {@link ReportController}.
 * <p>
 * The helper holds the common part of serving a report: it creates the report, applies the request options
 * (fragment, dynamic, secure, themes), renders it into a temporary resource, and streams it back (or streams
 * the error, with an HTTP status matching the failure). The parts which differ between applications are provided
 * by the controller:
 * <ul>
 *     <li>the report factory, which creates (and customizes, like the default theme) the report</li>
 *     <li>the access validator, which receives the token passed with the request and throws a
 *     {@link SecurityException} if the caller cannot access the report</li>
 * </ul>
 */
@Slf4j
public class ReportHelper {

    private static final String HEADER_X_FRAME_OPTIONS = "X-Frame-Options";
    private static final String HEADER_CSP = "Content-Security-Policy";
    private static final String ALLOW_ALL_FRAMES = "frame-ancestors *";

    private final Supplier<Report> reportFactory;
    private final Consumer<String> accessValidator;

    /**
     * Creates a helper.
     *
     * @param reportFactory   the factory which creates a new report
     * @param accessValidator validates the token received with the request, throws a {@link SecurityException}
     *                        if the access is not allowed
     */
    public ReportHelper(Supplier<Report> reportFactory, Consumer<String> accessValidator) {
        requireNonNull(reportFactory);
        requireNonNull(accessValidator);
        this.reportFactory = reportFactory;
        this.accessValidator = accessValidator;
    }

    /**
     * Renders the whole report.
     *
     * @see ReportController#home(boolean, boolean, String, String, String, boolean)
     */
    public ResponseEntity<StreamingResponseBody> home(boolean dynamic, boolean secure, String token, String theme,
                                                      String navTheme, boolean navCollapsed) {
        try {
            checkAccess(token);
            Report report = createReport().setDynamic(dynamic).setSecure(secure);
            updateTheme(report, theme, navTheme, navCollapsed);
            return render(report);
        } catch (Exception e) {
            return error("Error generating report", e);
        }
    }

    /**
     * Renders a fragment of the report.
     *
     * @see ReportController#fragment(String, boolean, boolean, String)
     */
    public ResponseEntity<StreamingResponseBody> fragment(String id, boolean dynamic, boolean secure, String token) {
        try {
            checkAccess(token);
            Report report = createReport();
            report.setFragment(id).setDynamic(dynamic).setSecure(secure);
            return render(report);
        } catch (Exception e) {
            return error("Error generating report fragment '" + id + "'", e);
        }
    }

    /**
     * Validates the access to the report.
     *
     * @param token the token received with the request, can be null
     * @throws SecurityException if the access is not allowed
     */
    public void checkAccess(String token) {
        accessValidator.accept(token);
    }

    /**
     * Creates a new report.
     *
     * @return a non-null instance
     */
    public Report createReport() {
        return requireNonNull(reportFactory.get());
    }

    /**
     * Renders the report into a temporary resource and streams it to the client.
     *
     * @param report the report
     * @return the response
     * @throws Exception if the report cannot be rendered
     */
    public ResponseEntity<StreamingResponseBody> render(Report report) throws Exception {
        requireNonNull(report);
        Resource reportBody = Resource.temporary("report", "html");
        report.render(reportBody);
        return stream(report, reportBody);
    }

    /**
     * Streams a rendered report to the client.
     *
     * @param report     the report
     * @param reportBody the rendered report
     * @return the response
     */
    public ResponseEntity<StreamingResponseBody> stream(Report report, Resource reportBody) {
        LOGGER.info("Streaming report {} to client", report.getName());
        StreamingResponseBody responseBody = outputStream -> {
            try (var inputStream = reportBody.getInputStream()) {
                inputStream.transferTo(outputStream);
            }
            LOGGER.info("Report streamed successfully");
        };
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_HTML_VALUE)
                .header(HEADER_X_FRAME_OPTIONS, "ALLOWALL")
                .header(HEADER_CSP, ALLOW_ALL_FRAMES)
                .body(responseBody);
    }

    /**
     * Streams an error to the client, with an HTTP status derived from the failure.
     *
     * @param message the message
     * @param e       the failure
     * @return the response
     */
    public ResponseEntity<StreamingResponseBody> error(String message, Throwable e) {
        Failure failure = Failure.of(e);
        String body = message + ", reason: " + getErrorMessage(failure);
        Level level = failure.getType().isSecurity() ? Level.DEBUG : Level.WARN;
        LOGGER.atLevel(level).log(body);
        return error(getStatus(failure), body);
    }

    /**
     * Streams an error to the client.
     *
     * @param status  the HTTP status
     * @param message the message
     * @return the response
     */
    public ResponseEntity<StreamingResponseBody> error(HttpStatus status, String message) {
        StreamingResponseBody responseBody = outputStream -> outputStream.write(message.getBytes(UTF_8));
        return ResponseEntity.status(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN_VALUE)
                .header(HEADER_X_FRAME_OPTIONS, "ALLOWALL")
                .header(HEADER_CSP, ALLOW_ALL_FRAMES)
                .body(responseBody);
    }

    /**
     * Updates the theme of the report and its navigation, based on the request parameters.
     *
     * @param report       the report
     * @param theme        the theme of the report, can be null (keeps the current theme)
     * @param navTheme     the theme of the navigation, can be null (keeps the current theme)
     * @param navCollapsed {@code true} to render the navigation collapsed, {@code false} otherwise
     */
    public static void updateTheme(Report report, String theme, String navTheme, boolean navCollapsed) {
        report.setTheme(getTheme(theme, report.getTheme()));
        Report.Navigation navigation = new Report.Navigation(getTheme(navTheme, report.getNavigation().getTheme()))
                .withCollapsed(navCollapsed);
        report.setNavigation(navigation);
    }

    /**
     * Returns the theme with the given name.
     *
     * @param theme        the name of the theme, can be null
     * @param defaultTheme the theme returned when the name is missing or invalid
     * @return the theme
     */
    public static Report.Theme getTheme(String theme, Report.Theme defaultTheme) {
        if (isNotEmpty(theme)) {
            return EnumUtils.fromName(Report.Theme.class, theme, defaultTheme);
        } else {
            return defaultTheme;
        }
    }

    private static HttpStatus getStatus(Failure failure) {
        return switch (failure.getType()) {
            case AUTHENTICATION -> HttpStatus.UNAUTHORIZED;
            case AUTHORIZATION -> HttpStatus.FORBIDDEN;
            case CONFLICT -> HttpStatus.CONFLICT;
            case TIMED_OUT, OVERLOAD, RESOURCE_BUSY -> HttpStatus.REQUEST_TIMEOUT;
            case RESOURCE_NOT_FOUND, RESOURCE_UNAVAILABLE -> HttpStatus.NOT_FOUND;
            case CONNECTIVITY, NETWORK, SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case ILLEGAL_INPUT, ILLEGAL_OUTPUT -> HttpStatus.BAD_REQUEST;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private static String getErrorMessage(Failure failure) {
        String message = failure.getRootCauseMessage();
        String name = failure.getRootCauseName();
        return switch (failure.getType()) {
            case AUTHENTICATION -> "authentication failed: " + message;
            case AUTHORIZATION -> "authorization failed: " + message;
            case CONFLICT -> "conflict occurred";
            case TIMED_OUT, OVERLOAD, RESOURCE_BUSY -> "request timed out: " + name;
            case RESOURCE_NOT_FOUND, RESOURCE_UNAVAILABLE -> "resource not found: " + message;
            case CONNECTIVITY, NETWORK, SERVICE_UNAVAILABLE -> "service unavailable: " + name;
            case ILLEGAL_INPUT, ILLEGAL_OUTPUT -> "illegal input/output: " + name;
            default -> "internal server error: " + name;
        };
    }
}
