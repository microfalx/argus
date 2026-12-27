package net.microfalx.argus.spring.sba;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.codecentric.boot.admin.server.domain.entities.Instance;
import de.codecentric.boot.admin.server.domain.values.Endpoints;
import de.codecentric.boot.admin.server.domain.values.InstanceId;
import de.codecentric.boot.admin.server.domain.values.Registration;
import de.codecentric.boot.admin.server.services.InstanceRegistry;
import de.codecentric.boot.admin.server.web.client.InstanceExchangeFilterFunctions;
import de.codecentric.boot.admin.server.web.client.InstanceWebClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InstanceReportProxyTest {

    private static final String HEALTH = """
            {"status":"OUT_OF_SERVICE","components":{"health":{"status":"OUT_OF_SERVICE",
            "details":{"reportPath":"/support/report","reportToken":"a+b&c"}}}}""";

    private final InstanceRegistry registry = mock(InstanceRegistry.class);
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String url;
    private ServletReportController controller;

    private volatile String health = HEALTH;
    private volatile int reportStatus = 200;
    private volatile String report = "<html>" + "é".repeat(500_000) + "</html>";

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/actuator/health", exchange -> respond(exchange, 503, "application/json", health));
        server.createContext("/support/report", exchange -> {
            queries.add(exchange.getRequestURI().getRawQuery());
            if (reportStatus == 302) exchange.getResponseHeaders().add("Location", "/login");
            respond(exchange, reportStatus, "text/html", report);
        });
        server.start();
        url = "http://" + server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort();
        InstanceWebClient client = InstanceWebClient.builder()
                .filter(InstanceExchangeFilterFunctions.rewriteEndpointUrl()).build();
        controller = new ServletReportController(new InstanceReportProxy(registry, client, Duration.ofSeconds(10)));
        when(registry.getInstance(any())).thenReturn(Mono.empty());
        register(url, Map.of());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void reportIsStreamed() throws IOException {
        ResponseEntity<StreamingResponseBody> response = get("a");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_HTML);
        assertThat(response.getHeaders().getFirst("Content-Security-Policy")).startsWith("sandbox ")
                .doesNotContain("allow-same-origin");
        assertThat(read(response)).isEqualTo(report);
        // the token comes from the instance, not from the browser
        assertThat(queries).containsExactly("navTheme=light&token=a%2Bb%26c");
    }

    @Test
    void metadataOverridesTheServiceUrl() throws IOException {
        register("https://argus.invalid", Map.of(InstanceReportProxy.BASE_URL_METADATA, url));
        assertThat(read(get("a"))).isEqualTo(report);
    }

    @Test
    void errorsOfTheInstanceAreForwarded() throws IOException {
        reportStatus = 403;
        report = "Not allowed";
        ResponseEntity<StreamingResponseBody> response = get("a");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(read(response)).isEqualTo("Not allowed");
    }

    @Test
    void redirectsAreNotFollowed() {
        reportStatus = 302;
        assertThat(get("a").getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void missingInstanceOrReport() {
        assertThat(get("b").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        health = "{\"status\":\"UP\"}";
        assertThat(get("a").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(queries).isEmpty();
    }

    @Test
    void unreachableInstance() {
        server.stop(0);
        assertThat(get("a").getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void contextPathIsNotRepeated() {
        MultiValueMap<String, String> query = new LinkedMultiValueMap<>();
        assertThat(InstanceReportProxy.buildUri("http://host:81/app/", "/app/support/report", query))
                .isEqualTo(URI.create("http://host:81/app/support/report"));
        assertThat(InstanceReportProxy.buildUri("http://host/proxy", "/support/report", query))
                .isEqualTo(URI.create("http://host/proxy/support/report"));
        assertThat(InstanceReportProxy.buildUri("http://host/", "support/report", query))
                .isEqualTo(URI.create("http://host/support/report"));
    }

    private ResponseEntity<StreamingResponseBody> get(String id) {
        MultiValueMap<String, String> parameters = new LinkedMultiValueMap<>();
        parameters.add("navTheme", "light");
        parameters.add("token", "ignored");
        return controller.report(id, parameters);
    }

    private void register(String serviceUrl, Map<String, String> metadata) {
        InstanceId id = InstanceId.of("a");
        Instance instance = Instance.create(id)
                .register(Registration.create("app", url + "/actuator/health").serviceUrl(serviceUrl)
                        .metadata(metadata).build())
                .withEndpoints(Endpoints.single("health", url + "/actuator/health"));
        when(registry.getInstance(id)).thenReturn(Mono.just(instance));
    }

    private static String read(ResponseEntity<StreamingResponseBody> response) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);
        return output.toString(UTF_8);
    }

    private static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (exchange) {
            exchange.getResponseBody().write(bytes);
        }
    }
}
