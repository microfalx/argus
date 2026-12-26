package net.microfalx.argus.spring.workload;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Resource;
import net.microfalx.argus.api.Workload;
import net.microfalx.jvm.ServerMetrics;
import net.microfalx.jvm.VirtualMachineMetrics;
import org.apache.tomcat.util.threads.VirtualThreadExecutor;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.embedded.jetty.JettyServletWebServerFactory;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.server.ServletWebServerFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Starts real containers, with the filter and the workload registered by the listener declared in spring.factories.
 */
class WebServerWorkloadTest {

    private final HttpClient client = HttpClient.newHttpClient();

    @ParameterizedTest
    @ValueSource(strings = {"Tomcat", "Jetty"})
    void tracksRequests(String container) throws Exception {
        TestServlet servlet = new TestServlet();
        TestApplication.servlet = servlet;
        SpringApplication application = new SpringApplication(TestApplication.class);
        String id;
        try (ConfigurableApplicationContext context = application.run("--test.container=" + container)) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            id = container.toLowerCase() + "_" + port;
            Workload initial = await(id, w -> true);
            assertEquals(container + " " + port, initial.getName());
            assertEquals(Workload.Type.WEB, initial.getType());
            assertTrue(initial.getMaxActive().orElseThrow() > 0);
            assertTrue(initial.getQueueCapacity().isEmpty(), "unbounded by default");

            assertEquals(200, get(port, "ok").get().statusCode());
            assertEquals(404, get(port, "missing").get().statusCode());
            assertEquals(503, get(port, "error").get().statusCode());
            assertEquals(500, get(port, "exception").get().statusCode());
            await(id, w -> w.getCompleted().orElse(0) == 2 && w.getFailed().orElse(0) == 2);

            CompletableFuture<HttpResponse<String>> blocked = get(port, "block");
            assertTrue(servlet.blocked.await(10, TimeUnit.SECONDS));
            Workload active = await(id, w -> w.getActive().orElse(0) >= 1);
            assertEquals(0, active.getWaiting().orElseThrow());
            servlet.release.countDown();
            assertEquals(200, blocked.get().statusCode());

            CompletableFuture<HttpResponse<String>> async = get(port, "async");
            await(id, w -> w.getWaiting().orElse(0) == 1);
            servlet.async.get(10, TimeUnit.SECONDS).dispatch("/dispatched");
            assertEquals(200, async.get().statusCode());

            CompletableFuture<HttpResponse<String>> asyncError = get(port, "async-error");
            await(id, w -> w.getWaiting().orElse(0) == 1);
            AsyncContext errorContext = servlet.asyncError.get(10, TimeUnit.SECONDS);
            ((HttpServletResponse) errorContext.getResponse()).setStatus(500);
            errorContext.complete();
            assertEquals(500, asyncError.get().statusCode());

            await(id, w -> w.getWaiting().orElse(0) == 0 && w.getCompleted().orElse(0) == 4 && w.getFailed().orElse(0) == 3);

            // a client which disconnects is not a failure
            try (Socket socket = new Socket("localhost", port)) {
                socket.getOutputStream().write("GET /stream HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                assertTrue(socket.getInputStream().read() > 0);
                await(id, w -> w.getWaiting().orElse(0) == 1);
            }
            await(id, w -> w.getWaiting().orElse(0) == 0 && w.getCompleted().orElse(0) == 5 && w.getFailed().orElse(0) == 3);

            HealthService healthService = HealthService.getInstance();
            VirtualMachineMetrics.get().scrape();
            ServerMetrics.get().scrape();
            healthService.update();
            Health health = healthService.getHealth(Resource.Type.SERVICE);
            assertTrue(health.getGroups().stream().anyMatch(group -> "Workloads".equals(group.getName())),
                    "part of the service health");
        }
        assertNull(find(id), "unregistered when the application stops");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Tomcat", "Jetty"})
    void tracksRequestsWithVirtualThreads(String container) throws Exception {
        TestServlet servlet = new TestServlet();
        TestApplication.servlet = servlet;
        SpringApplication application = new SpringApplication(TestApplication.class);
        try (ConfigurableApplicationContext context = application.run("--test.container=" + container, "--test.virtual=true")) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            String id = container.toLowerCase() + "_" + port;
            CompletableFuture<HttpResponse<String>> blocked = get(port, "block");
            assertTrue(servlet.blocked.await(10, TimeUnit.SECONDS));
            Workload workload = await(id, w -> w.getActive().orElse(0) == 1);
            assertTrue(workload.getMaxActive().isEmpty());
            assertTrue(workload.getQueued().isEmpty());
            servlet.release.countDown();
            assertEquals(200, blocked.get().statusCode());
        }
    }

    @Test
    void ignoresApplicationsWithoutWebServer() {
        SpringApplication application = new SpringApplication(Object.class);
        application.setWebApplicationType(org.springframework.boot.WebApplicationType.NONE);
        try (ConfigurableApplicationContext context = application.run()) {
            assertFalse(context.containsBean(InitializeWorkload.FILTER_BEAN_NAME));
        }
    }

    private CompletableFuture<HttpResponse<String>> get(int port, String path) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/" + path))
                .timeout(Duration.ofSeconds(20)).build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    private static Workload find(String id) {
        return HealthService.getInstance().getWorkloads().stream().filter(w -> w.getId().equals(id)).findFirst().orElse(null);
    }

    private static Workload await(String id, Predicate<Workload> condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        Workload workload = find(id);
        while (workload == null || !condition.test(workload)) {
            if (System.nanoTime() > deadline) fail("Unexpected workload '" + id + "': " + workload);
            Thread.sleep(20);
            workload = find(id);
        }
        return workload;
    }

    @Configuration
    static class TestApplication {

        private static TestServlet servlet;

        @Bean
        ServletWebServerFactory webServerFactory(Environment environment) {
            boolean virtual = environment.getProperty("test.virtual", Boolean.class, false);
            if ("Jetty".equals(environment.getProperty("test.container"))) {
                JettyServletWebServerFactory factory = new JettyServletWebServerFactory(0);
                if (virtual) {
                    QueuedThreadPool threadPool = new QueuedThreadPool();
                    threadPool.setVirtualThreadsExecutor(Executors.newVirtualThreadPerTaskExecutor());
                    factory.setThreadPool(threadPool);
                }
                return factory;
            }
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
            if (virtual) {
                factory.addProtocolHandlerCustomizers(handler -> handler.setExecutor(new VirtualThreadExecutor("test-")));
            }
            return factory;
        }

        @Bean
        ServletRegistrationBean<TestServlet> testServlet() {
            ServletRegistrationBean<TestServlet> registration = new ServletRegistrationBean<>(servlet, "/*");
            registration.setAsyncSupported(true);
            return registration;
        }
    }

    static class TestServlet extends HttpServlet {

        private final CountDownLatch blocked = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final CompletableFuture<AsyncContext> async = new CompletableFuture<>();
        private final CompletableFuture<AsyncContext> asyncError = new CompletableFuture<>();

        private void stream(AsyncContext context) {
            try {
                while (true) {
                    context.getResponse().getOutputStream().write(new byte[1024]);
                    context.getResponse().flushBuffer();
                    Thread.sleep(20);
                }
            } catch (IOException | InterruptedException | IllegalStateException e) {
                try {
                    context.complete();
                } catch (IllegalStateException ignored) {
                    // already completed by the container
                }
            }
        }

        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
            switch (request.getRequestURI()) {
                case "/missing" -> response.sendError(404);
                case "/error" -> response.setStatus(503);
                case "/exception" -> throw new IllegalStateException("Expected");
                case "/block" -> {
                    blocked.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                case "/stream" -> {
                    AsyncContext context = request.startAsync();
                    Thread.ofVirtual().start(() -> stream(context));
                }
                case "/async" -> async.complete(request.startAsync());
                case "/async-error" -> asyncError.complete(request.startAsync());
                default -> response.getWriter().print("ok");
            }
        }
    }
}
