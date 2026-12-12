package net.microfalx.argus.spring.report;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * The contract of a controller which renders the health report (the whole report or one of its fragments).
 * <p>
 * The request mappings of the endpoints are declared here, so every implementation exposes the same API. An
 * implementation is a {@link org.springframework.stereotype.Controller} mapped (usually) under {@link #PATH}, which
 * decides how a report is created and who is allowed to see it, and delegates the rendering to a
 * {@link ReportHelper}.
 */
public interface ReportController {

    /**
     * The default path where the report is served.
     */
    String PATH = "/support/report";

    /**
     * Renders the whole report.
     *
     * @param dynamic      {@code true} to render a dynamic report (with navigation), {@code false} for a static one
     * @param secure       {@code true} to mask sensitive information, {@code false} otherwise
     * @param token        the token (secret key) used to access the report, can be null
     * @param theme        the theme of the report, can be null (current/default theme)
     * @param navTheme     the theme of the navigation, can be null (default theme)
     * @param navCollapsed {@code true} to render the navigation collapsed, {@code false} otherwise
     * @return the response
     */
    @GetMapping(value = "", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<StreamingResponseBody> home(@RequestParam(value = "dynamic", defaultValue = "true") boolean dynamic,
                                               @RequestParam(value = "secure", defaultValue = "false") boolean secure,
                                               @RequestParam(value = "token", required = false) String token,
                                               @RequestParam(value = "theme", required = false) String theme,
                                               @RequestParam(value = "navTheme", required = false) String navTheme,
                                               @RequestParam(value = "navCollapsed", required = false) boolean navCollapsed);

    /**
     * Renders a fragment of the report.
     *
     * @param id      the identifier of the fragment
     * @param dynamic {@code true} to render a dynamic report (with navigation), {@code false} for a static one
     * @param secure  {@code true} to mask sensitive information, {@code false} otherwise
     * @param token   the token (secret key) used to access the report, can be null
     * @return the response
     */
    @GetMapping(value = "{id}", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<StreamingResponseBody> fragment(@PathVariable("id") String id,
                                                   @RequestParam(value = "dynamic", defaultValue = "true") boolean dynamic,
                                                   @RequestParam(value = "secure", defaultValue = "false") boolean secure,
                                                   @RequestParam(value = "token", defaultValue = "false") String token);
}
