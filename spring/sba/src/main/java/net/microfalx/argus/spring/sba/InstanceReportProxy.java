package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.domain.entities.Instance;
import de.codecentric.boot.admin.server.domain.values.InstanceId;
import de.codecentric.boot.admin.server.domain.values.Registration;
import de.codecentric.boot.admin.server.services.InstanceRegistry;
import de.codecentric.boot.admin.server.web.client.InstanceExchangeFilterFunctions;
import de.codecentric.boot.admin.server.web.client.InstanceWebClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.BodyExtractors;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Retrieves the Argus health report of a monitored instance, on behalf of the browser: the report is requested from the
 * instance by the server and streamed back, so the browser never calls the instance. The instances are usually internal
 * applications accessed over HTTP, and a browser refuses to load them in a page served over HTTPS (mixed content).
 * <p>
 * The location of the report and its token come from the live {@code health} endpoint of the instance, never from the
 * request. The calls go through SBA's {@link InstanceWebClient}, so they carry the same credentials and headers as the
 * status/info polling.
 * <p>
 * The report shares the origin of the SBA, but it is content produced by another application (and anybody may be allowed
 * to register one), so it is always sandboxed: its scripts run, without access to the session or the API of the SBA.
 */
public class InstanceReportProxy {

    private static final Logger LOGGER = LoggerFactory.getLogger(InstanceReportProxy.class);

    /**
     * Not under {@code /instances}, where the SBA answers every request for HTML with its own home page.
     */
    static final String PATH = "/argus/instances/{instanceId}/report";

    /**
     * The name under which SBA looks up the timeout of the report ({@code spring.boot.admin.monitor.timeout.report}).
     */
    static final String TIMEOUT_ID = "report";

    /**
     * The instance metadata with the base URL used by the server to access the report, when the service URL of the
     * instance is reachable only by browsers.
     */
    static final String BASE_URL_METADATA = "report-base-url";

    static final String CONTENT_SECURITY_POLICY = "sandbox allow-scripts allow-popups allow-downloads; frame-ancestors 'self'";

    private static final String TOKEN_PARAMETER = "token";
    private static final ParameterizedTypeReference<Map<String, Object>> HEALTH_TYPE = new ParameterizedTypeReference<>() {
    };

    private final InstanceRegistry registry;
    private final InstanceWebClient instanceWebClient;
    private final Duration readTimeout;

    /**
     * Creates the proxy.
     *
     * @param registry          the registry of instances
     * @param instanceWebClient the client used to call the instances
     * @param readTimeout       how long to wait for more content while the report is streamed
     */
    public InstanceReportProxy(InstanceRegistry registry, InstanceWebClient instanceWebClient, Duration readTimeout) {
        this.registry = registry;
        this.instanceWebClient = instanceWebClient;
        this.readTimeout = readTimeout;
    }

    /**
     * Retrieves the report of an instance.
     *
     * @param instanceId the identifier of the instance
     * @param parameters the report options (theme, navigation, etc), passed to the instance
     * @return the response, which describes the failure if the report cannot be retrieved (it never fails)
     */
    public Mono<ResponseEntity<Flux<DataBuffer>>> getReport(String instanceId, MultiValueMap<String, String> parameters) {
        return registry.getInstance(InstanceId.of(instanceId))
                .filter(Instance::isRegistered)
                .flatMap(instance -> getReportUri(instance, parameters)
                        .flatMap(uri -> forward(instance, uri))
                        .switchIfEmpty(Mono.fromSupplier(() -> error(HttpStatus.NOT_FOUND,
                                "The instance does not provide a health report")))
                        .onErrorResume(e -> Mono.just(failure(instance, e))))
                .switchIfEmpty(Mono.fromSupplier(() -> error(HttpStatus.NOT_FOUND, "The instance is not registered")));
    }

    private Mono<ResponseEntity<Flux<DataBuffer>>> forward(Instance instance, URI uri) {
        return instanceWebClient.instance(instance).get().uri(uri)
                .attribute(InstanceExchangeFilterFunctions.ATTRIBUTE_ENDPOINT, TIMEOUT_ID)
                .accept(MediaType.TEXT_HTML, MediaType.ALL)
                .retrieve()
                // errors are described by the body, let them through
                .onStatus(HttpStatusCode::isError, response -> Mono.empty())
                .toEntityFlux(BodyExtractors.toDataBuffers())
                .map(this::toResponse);
    }

    private ResponseEntity<Flux<DataBuffer>> toResponse(ResponseEntity<Flux<DataBuffer>> response) {
        Flux<DataBuffer> body = response.getBody();
        if (response.getStatusCode().is3xxRedirection()) {
            // usually to a login page
            if (body != null) body.subscribe(DataBufferUtils.releaseConsumer());
            return error(HttpStatus.BAD_GATEWAY, "The instance redirected the request for the health report");
        }
        MediaType contentType = response.getHeaders().getContentType();
        return respond(response.getStatusCode(), contentType != null ? contentType : MediaType.TEXT_HTML,
                body != null ? body.timeout(readTimeout) : Flux.empty());
    }

    private ResponseEntity<Flux<DataBuffer>> failure(Instance instance, Throwable e) {
        // the message can contain the URL, and with it the token
        LOGGER.warn("Failed to retrieve the health report of {} ({}): {}", instance.getRegistration().getName(),
                instance.getId(), e.getClass().getSimpleName());
        LOGGER.debug("Health report failure", e);
        return e instanceof TimeoutException
                ? error(HttpStatus.GATEWAY_TIMEOUT, "The instance did not provide the health report in time")
                : error(HttpStatus.BAD_GATEWAY, "The health report could not be retrieved from the instance");
    }

    /**
     * Asks the instance where its report is.
     *
     * @return the URI, empty if the instance has no report
     */
    private Mono<URI> getReportUri(Instance instance, MultiValueMap<String, String> parameters) {
        if (!instance.getEndpoints().isPresent("health")) return Mono.empty();
        // an unhealthy instance answers with 503, and still has a report
        return instanceWebClient.instance(instance).get().uri("health")
                .exchangeToMono(response -> response.bodyToMono(HEALTH_TYPE))
                .mapNotNull(health -> getReportUri(instance, health, parameters));
    }

    private static URI getReportUri(Instance instance, Map<String, Object> health, MultiValueMap<String, String> parameters) {
        if (!(health.get("components") instanceof Map<?, ?> components)
                || !(components.get("health") instanceof Map<?, ?> indicator)
                || !(indicator.get("details") instanceof Map<?, ?> details)
                || !(details.get("reportPath") instanceof String path)) {
            return null;
        }
        String baseUrl = getBaseUrl(instance.getRegistration());
        if (!StringUtils.hasText(path) || !StringUtils.hasText(baseUrl)) return null;
        MultiValueMap<String, String> query = new LinkedMultiValueMap<>(parameters);
        query.remove(TOKEN_PARAMETER);
        if (details.get("reportToken") instanceof String token) query.set(TOKEN_PARAMETER, token);
        return buildUri(baseUrl, path, query);
    }

    private static String getBaseUrl(Registration registration) {
        String baseUrl = registration.getMetadata().get(BASE_URL_METADATA);
        return StringUtils.hasText(baseUrl) ? baseUrl : registration.getServiceUrl();
    }

    static URI buildUri(String baseUrl, String path, MultiValueMap<String, String> query) {
        String base = StringUtils.trimTrailingCharacter(baseUrl, '/');
        String basePath = URI.create(base).getRawPath();
        String reportPath = UriUtils.encodePath("/" + StringUtils.trimLeadingCharacter(path, '/'), UTF_8);
        // both the service URL and the report path contain the context path of the application
        if (StringUtils.hasLength(basePath) && !reportPath.startsWith(basePath + "/")) reportPath = basePath + reportPath;
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(base).replacePath(reportPath);
        query.forEach((name, values) -> values.forEach(value -> builder.queryParam(UriUtils.encode(name, UTF_8),
                UriUtils.encode(value, UTF_8))));
        return builder.build(true).toUri();
    }

    private static ResponseEntity<Flux<DataBuffer>> error(HttpStatus status, String message) {
        return respond(status, new MediaType(MediaType.TEXT_PLAIN, UTF_8),
                Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(message.getBytes(UTF_8))));
    }

    private static ResponseEntity<Flux<DataBuffer>> respond(HttpStatusCode status, MediaType contentType,
                                                            Flux<DataBuffer> body) {
        return ResponseEntity.status(status)
                .contentType(contentType)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", CONTENT_SECURITY_POLICY)
                .body(body);
    }
}
