package net.microfalx.argus.spring.sba;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Retrieves a report through a running SBA, which monitors itself, with both kinds of web servers.
 */
class SbaReportTest {

    private static final Pattern ID = Pattern.compile("\"id\":\"([0-9a-f]{12})\"");

    private final HttpClient client = HttpClient.newHttpClient();

    @ParameterizedTest
    @EnumSource(value = WebApplicationType.class, names = {"SERVLET", "REACTIVE"})
    void reportIsServedByTheSba(WebApplicationType type) throws Exception {
        int port = findPort();
        try (ConfigurableApplicationContext ignored = new SpringApplicationBuilder(SbaDebugApplication.class)
                .web(type).run("--server.port=" + port)) {
            String url = "http://localhost:" + port;
            String id = waitForInstance(url);

            // like an iframe does it
            HttpResponse<String> response = get(url + "/argus/instances/" + id + "/report?navTheme=light", "text/html");

            assertThat(response.statusCode()).isEqualTo(200);
            // the "report" of the debug application is its health
            assertThat(response.body()).contains("\"components\"");
            assertThat(response.headers().firstValue("Content-Security-Policy"))
                    .hasValue(InstanceReportProxy.CONTENT_SECURITY_POLICY);
            assertThat(get(url + "/argus/instances/missing/report", "text/html").statusCode()).isEqualTo(404);
        }
    }

    private String waitForInstance(String url) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < end) {
            String body = get(url + "/instances", "application/json").body();
            Matcher matcher = ID.matcher(body);
            // the endpoints are detected after the registration
            if (matcher.find() && body.contains("\"healthevents\"")) return matcher.group(1);
            Thread.sleep(100);
        }
        throw new AssertionError("The SBA did not register itself");
    }

    private HttpResponse<String> get(String url, String accept) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).header("Accept", accept)
                .timeout(Duration.ofSeconds(20)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static int findPort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
