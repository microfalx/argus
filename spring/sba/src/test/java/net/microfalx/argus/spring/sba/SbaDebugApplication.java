package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.config.EnableAdminServer;
import net.microfalx.metrics.statistics.Trend;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Standalone launcher to manually exercise Spring Boot Admin (and the Argus Wallboard score
 * extension) in a browser. Lives under src/test so it never ships in the module's jar.
 * <p>
 * It registers itself as a monitored client so the Wallboard has at least one hexagon to show,
 * and fakes a "health" indicator producing a random Argus-style score (1-10, see
 * {@link net.microfalx.argus.api.Health#MIN}/{@link net.microfalx.argus.api.Health#MAX}) and a
 * matching one-line report (shown as the badge tooltip) on every poll - a real {@code HealthService} isn't available here (it lives in the Service
 * Locator repo), so this stands in for {@code argus-actuator}'s HealthHealthIndicator under the
 * same "health" key.
 * <p>
 * Run it, then open http://localhost:8080/wallboard. To see the avg/min/max badge on a hexagon
 * with more than one instance, run a second copy with {@code -Dserver.port=8081} alongside it;
 * both self-register under the same application name.
 */
@SpringBootApplication
@EnableAdminServer
public class SbaDebugApplication {

    public static void main(String[] args) {
        SpringApplication.run(SbaDebugApplication.class, args);
    }

    @Bean
    public HealthIndicator health() {
        return () -> {
            float score = 1f + ThreadLocalRandom.current().nextFloat() * 9f;
            String report = String.format("Debug\n   • Random\n      ▪ Score: %.1f", score);
            String reportHtml = String.format("Debug<br>&nbsp;&nbsp;&bull; Random<br>&nbsp;&nbsp;&nbsp;&nbsp;"
                    + "&#9642; Score: <b>%.1f</b>", score);
            Trend[] trends = Trend.values();
            Trend trend = trends[ThreadLocalRandom.current().nextInt(trends.length)];
            return Health.up().withDetail("score", score).withDetail("trend", trend.name()).withDetail("report", report)
                    .withDetail("reportHtml", reportHtml)
                    .withDetail("reportSummaryHtml", String.format("&#9679; Debug / Random / Score: <b>%.1f</b>", score))
                    // No real report page here; any local page enables the "Health Report" tab
                    .withDetail("reportPath", "/actuator/health")
                    .build();
        };
    }

    // Fake pending issues/alerts, standing in for argus-spring-actuator's Issues/AlertsEndpoint
    // (same endpoint ids and JSON shape) so the Applications list counts and the
    // "Issues"/"Alerts" instance tabs can be exercised. Acknowledged entries are gone until a restart.

    private final FakePending issues = new FakePending(List.of(
            fakeIssue("CRITICAL", "CONNECTIVITY", "Database", "Database is not reachable", 5, 12),
            fakeIssue("MEDIUM", "LATENCY", "Web", "Slow responses on /api/orders", 4, 4),
            fakeIssue("LOW", "STABILITY", "Logger", "Warn", 2, 37)));

    private final FakePending alerts = new FakePending(List.of(
            fakeAlert("ERROR", "Failed to process order 42", "Timeout", 3, 9),
            fakeAlert("WARN", "Cache is 90% full", "N/A", 1, 1)));

    // Stands in for argus-spring-actuator's LoggerHealthIndicator (same key and JSON shape), so the Warnings/Errors
    // counts of the Applications list can be exercised.
    @Bean
    public HealthIndicator loggerHealthIndicator() {
        Map<String, Object> warnings = fakeLogCounts(10, 50, 200);
        Map<String, Object> errors = fakeLogCounts(5, 20, 100);
        return () -> Health.up().withDetail("windows", LOG_WINDOWS).withDetail("warnings", warnings)
                .withDetail("errors", errors).build();
    }

    // Stands in for argus-spring-actuator's UptimeInfoContributor (same key and JSON shape), so the uptime next to the
    // version in the Applications list can be exercised.
    @Bean
    public InfoContributor uptimeInfoContributor() {
        OffsetDateTime startedAt = OffsetDateTime.now();
        return builder -> {
            Duration uptime = Duration.between(startedAt, OffsetDateTime.now());
            builder.withDetail("build", Map.of("version", "1.0.0-DEBUG"));
            builder.withDetail("uptime", Map.of("startedAt", startedAt.toString(),
                    "duration", uptime.toMinutes() + "m " + uptime.toSecondsPart() + "s"));
        };
    }

    @Bean
    public FakeIssuesEndpoint fakeIssuesEndpoint() {
        return new FakeIssuesEndpoint(issues);
    }

    @Bean
    public FakeAlertsEndpoint fakeAlertsEndpoint() {
        return new FakeAlertsEndpoint(alerts);
    }

    @Bean
    public FakeResourceEndpoint fakeResourceEndpoint() {
        return new FakeResourceEndpoint();
    }

    @Bean
    public FakeDiagnosticsEndpoint fakeDiagnosticsEndpoint() {
        return new FakeDiagnosticsEndpoint();
    }

    @Bean
    public FakeHealthEventsEndpoint fakeHealthEventsEndpoint() {
        return new FakeHealthEventsEndpoint();
    }

    private static final List<String> LOG_WINDOWS = List.of("startup", "5m", "1h", "24h");

    // A count above the first threshold is a warning (yellow), above the second an error (red).
    private static Map<String, Object> fakeLogCounts(int warning, int error, int maximum) {
        Map<String, Object> counts = new LinkedHashMap<>();
        List<String> report = new ArrayList<>();
        for (String window : LOG_WINDOWS) {
            int count = ThreadLocalRandom.current().nextInt(maximum);
            counts.put(window, count);
            String color = count >= error ? "#aa0000" : count >= warning ? "#aa5500" : "#00aa00";
            report.add("<span style=\"color: " + color + "\">" + count + "</span>");
        }
        counts.put("reportHtml", String.join("/", report));
        Map<String, Object> trends = new LinkedHashMap<>();
        for (String window : LOG_WINDOWS.subList(1, LOG_WINDOWS.size())) {
            trends.put(window, Trend.values()[ThreadLocalRandom.current().nextInt(Trend.values().length)].name());
        }
        counts.put("trends", trends);
        return counts;
    }

    private static Map<String, Object> fakeIssue(String severity, String type, String module, String name, int pending, int total) {
        Map<String, Object> issue = new LinkedHashMap<>();
        issue.put("id", UUID.randomUUID().toString());
        issue.put("name", name);
        issue.put("description", "Fake issue for SBA debugging");
        issue.put("attributesDescription", "host=db-01, pool=primary");
        issue.put("type", type);
        issue.put("severity", severity);
        issue.put("module", module);
        issue.put("pendingOccurrences", pending);
        issue.put("totalOccurrences", total);
        issue.put("createdAt", LocalDateTime.now().minusDays(3).toString());
        issue.put("createdAge", "3d ago");
        issue.put("modifiedAt", LocalDateTime.now().toString());
        issue.put("modifiedAge", "1m 51s ago");
        if (pending < total) {
            issue.put("acknowledgedAt", LocalDateTime.now().minusHours(2).toString());
            issue.put("acknowledgedAge", "2h ago");
        }
        return issue;
    }

    private static Map<String, Object> fakeAlert(String severity, String message, String failureType, int pending, int total) {
        Map<String, Object> alert = new LinkedHashMap<>();
        alert.put("id", UUID.randomUUID().toString());
        alert.put("message", message);
        alert.put("severity", severity);
        alert.put("failureType", failureType);
        alert.put("pendingOccurrences", pending);
        alert.put("totalOccurrences", total);
        alert.put("createdAt", LocalDateTime.now().minusHours(6).toString());
        alert.put("createdAge", "6h ago");
        alert.put("modifiedAt", LocalDateTime.now().toString());
        alert.put("modifiedAge", "5m 2s ago");
        if (pending < total) {
            alert.put("acknowledgedAt", LocalDateTime.now().minusMinutes(40).toString());
            alert.put("acknowledgedAge", "40m ago");
        }
        return alert;
    }

    static class FakePending {

        private final Map<String, Map<String, Object>> items = new ConcurrentHashMap<>();

        FakePending(List<Map<String, Object>> seed) {
            seed.forEach(item -> items.put((String) item.get("id"), item));
        }

        // Most severe first: seeds are declared in that order, so keep insertion order of the remaining ones.
        List<Map<String, Object>> list() {
            return items.values().stream()
                    .sorted(Comparator.comparingInt(item -> -rank((String) item.get("severity"))))
                    .toList();
        }

        Map<String, Object> acknowledgeAll() {
            int count = items.size();
            items.clear();
            return Map.of("acknowledged", count);
        }

        Map<String, Object> acknowledge(String id) {
            return Map.of("acknowledged", items.remove(id) != null ? 1 : 0);
        }

        private static int rank(String severity) {
            return switch (severity) {
                case "CRITICAL", "ERROR" -> 4;
                case "HIGH" -> 3;
                case "MEDIUM", "WARN" -> 2;
                case "LOW" -> 1;
                default -> 0;
            };
        }
    }

    @Endpoint(id = "issues")
    static class FakeIssuesEndpoint {

        private final FakePending pending;

        FakeIssuesEndpoint(FakePending pending) {
            this.pending = pending;
        }

        @ReadOperation
        public List<Map<String, Object>> list() {
            return pending.list();
        }

        @WriteOperation
        public Map<String, Object> acknowledgeAll() {
            return pending.acknowledgeAll();
        }

        @WriteOperation
        public Map<String, Object> acknowledge(@Selector String id) {
            return pending.acknowledge(id);
        }
    }

    @Endpoint(id = "alerts")
    static class FakeAlertsEndpoint {

        private final FakePending pending;

        FakeAlertsEndpoint(FakePending pending) {
            this.pending = pending;
        }

        @ReadOperation
        public List<Map<String, Object>> list() {
            return pending.list();
        }

        @WriteOperation
        public Map<String, Object> acknowledgeAll() {
            return pending.acknowledgeAll();
        }

        @WriteOperation
        public Map<String, Object> acknowledge(@Selector String id) {
            return pending.acknowledge(id);
        }
    }

    // Stands in for argus-spring-actuator's ResourceEndpoint (same endpoint id and JSON shape, only the service with its
    // Tenured memory pool and process memory, and the server), so the memory usage of the Applications list and the Servers view can
    // be exercised.
    @Endpoint(id = "resource")
    static class FakeResourceEndpoint {

        // SBA detects the endpoint only when it has an operation without a selector
        @ReadOperation
        public Map<String, Object> getResources() {
            return Map.of("SERVICE", List.of(getResource("service")), "SERVER", List.of(getResource("server")));
        }

        @ReadOperation
        public Map<String, Object> getResource(@Selector String type) {
            if ("server".equalsIgnoreCase(type)) return Map.of("id", "debug", "name", "Debug", "type", "SERVER", "data", fakeServer());
            if (!"service".equalsIgnoreCase(type)) return null;
            return Map.of("id", "1", "name", "Debug", "type", "SERVICE",
                    "data", Map.of("memoryPools", List.of(fakePool("TENURED", 1024)), "process", fakeProcess(2048)));
        }

        private static Map<String, Object> fakeProcess(long megabytes) {
            long maximum = megabytes * 1024 * 1024;
            Trend[] trends = Trend.values();
            return Map.of("memoryMaximum", maximum, "memoryResident", ThreadLocalRandom.current().nextLong(1, maximum),
                    "memoryResidentTrend", trends[ThreadLocalRandom.current().nextInt(trends.length)].name());
        }

        private static Map<String, Object> fakeServer() {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            long gigabyte = 1024L * 1024 * 1024;
            Map<String, Object> server = new LinkedHashMap<>();
            server.put("hostname", "debug");
            server.put("cores", 8);
            server.put("cpuTotal", random.nextFloat() * 100);
            server.put("memoryTotal", 32 * gigabyte);
            server.put("memoryActuallyUsed", random.nextLong(32 * gigabyte));
            server.put("diskTotal", 512 * gigabyte);
            server.put("diskUsed", random.nextLong(512 * gigabyte));
            server.put("load1", random.nextFloat() * 8);
            server.put("load5", random.nextFloat() * 8);
            server.put("load15", random.nextFloat() * 8);
            for (String metric : List.of("cpuTotal", "memoryActuallyUsed", "diskUsed", "load1", "load5", "load15")) {
                server.put(metric + "Trend", Trend.values()[random.nextInt(Trend.values().length)].name());
            }
            return server;
        }

        private static Map<String, Object> fakePool(String type, long megabytes) {
            long maximum = megabytes * 1024 * 1024;
            Trend[] trends = Trend.values();
            return Map.of("type", type, "maximum", maximum, "capacity", maximum, "committed", maximum,
                    "used", ThreadLocalRandom.current().nextLong(maximum),
                    "usedTrend", trends[ThreadLocalRandom.current().nextInt(trends.length)].name());
        }
    }

    // Stands in for argus-spring-actuator's DiagnosticsEndpoint (same endpoint id and JSON shape), so the
    // "Thread Dump"/"Memory Histogram"/"VM Report" instance tabs and Applications list actions can be exercised. The thread
    // dump is real (from the thread MBean), the histogram is made up.
    @Endpoint(id = "diagnostics")
    static class FakeDiagnosticsEndpoint {

        @ReadOperation
        public List<String> types() {
            return List.of("thread-dump", "histogram", "vm-report");
        }

        @WriteOperation
        public Map<String, Object> collect(@Selector String type) {
            long start = System.currentTimeMillis();
            String content = switch (type) {
                case "thread-dump" -> threadDump();
                case "histogram" -> histogram();
                case "vm-report" -> "VM Info\n=======\nJava " + System.getProperty("java.version") + " ("
                        + System.getProperty("java.vm.name") + ")\n\nNative Memory\n=============\n"
                        + "Native memory tracking is not enabled\n";
                default -> throw new IllegalArgumentException("Unsupported diagnostics type: " + type);
            };
            Map<String, Object> diagnostics = new LinkedHashMap<>();
            diagnostics.put("id", UUID.randomUUID().toString());
            diagnostics.put("name", type);
            diagnostics.put("description", "Fake diagnostics for SBA debugging");
            diagnostics.put("type", type.toUpperCase().replace('-', '_'));
            diagnostics.put("durationMillis", System.currentTimeMillis() - start);
            diagnostics.put("size", content.length());
            diagnostics.put("mimeType", "text/plain");
            diagnostics.put("content", content);
            return diagnostics;
        }

        private static String threadDump() {
            StringBuilder builder = new StringBuilder();
            for (java.lang.management.ThreadInfo thread : java.lang.management.ManagementFactory.getThreadMXBean()
                    .dumpAllThreads(true, true)) {
                builder.append('"').append(thread.getThreadName()).append("\" #").append(thread.getThreadId())
                        .append('\n').append("   java.lang.Thread.State: ").append(thread.getThreadState()).append('\n');
                for (StackTraceElement element : thread.getStackTrace()) {
                    builder.append("\tat ").append(element).append('\n');
                }
                builder.append('\n');
            }
            return builder.toString();
        }

        private static String histogram() {
            StringBuilder builder = new StringBuilder(" num     #instances         #bytes  class name (module)\n"
                    + "-------------------------------------------------------\n");
            String[] classes = {"[B (java.base@21)", "java.lang.String (java.base@21)", "java.util.HashMap$Node (java.base@21)",
                    "[Ljava.lang.Object; (java.base@21)", "java.util.concurrent.ConcurrentHashMap$Node (java.base@21)"};
            long total = 0;
            for (int i = 0; i < classes.length; i++) {
                long instances = ThreadLocalRandom.current().nextLong(1_000, 500_000) / (i + 1);
                long bytes = instances * (16 + 8L * (classes.length - i));
                total += bytes;
                builder.append(String.format("%4d:%15d%15d  %s%n", i + 1, instances, bytes, classes[i]));
            }
            return builder.append(String.format("Total%30d%n", total)).toString();
        }
    }

    // Stands in for argus-spring-actuator's HealthEventsEndpoint (same endpoint id and JSON shape), so the health
    // events can be seen in the Journal: a short history is made up at startup, then the service alternates between
    // a degradation and a recovery every minute (picked up by the next poll, see argus.sba.health-events.interval).
    @Endpoint(id = "healthevents")
    static class FakeHealthEventsEndpoint {

        private final List<Map<String, Object>> events = new ArrayList<>();
        private String episodeId;

        FakeHealthEventsEndpoint() {
            java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
            add(now.minusHours(5), "SERVICE", "HEALTHY", "IMPACTED", 6.1f);
            add(now.minusHours(4), "SERVICE", "IMPACTED", "FAULTY", 3.2f);
            add(now.minusHours(3), "SERVICE", "FAULTY", "HEALTHY", 8.7f);
            add(now.minusMinutes(30), "DATABASE", "HEALTHY", "IMPACTED", 5.4f);
        }

        @ReadOperation
        public synchronized List<Map<String, Object>> list(@org.springframework.lang.Nullable String since) {
            java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
            Map<String, Object> last = events.get(events.size() - 1);
            if (java.time.ZonedDateTime.parse((String) last.get("createdAt")).isBefore(now.minusMinutes(1))) {
                boolean impacted = "IMPACTED".equals(last.get("to"));
                add(now, "DATABASE", (String) last.get("to"), impacted ? "HEALTHY" : "IMPACTED", impacted ? 8.9f : 5.4f);
            }
            java.time.Instant start = since == null ? java.time.Instant.EPOCH : java.time.Instant.parse(since);
            return events.stream().filter(event -> !java.time.ZonedDateTime.parse((String) event.get("createdAt"))
                    .toInstant().isBefore(start)).toList();
        }

        private void add(java.time.ZonedDateTime createdAt, String resource, String from, String to, float score) {
            String id = UUID.randomUUID().toString();
            boolean recovery = "HEALTHY".equals(to) || ("IMPACTED".equals(to) && "FAULTY".equals(from));
            if ("HEALTHY".equals(from)) episodeId = id;
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("id", id);
            event.put("episodeId", episodeId);
            event.put("kind", recovery ? "RECOVERY" : "DEGRADATION");
            event.put("resource", resource);
            event.put("scope", "RESOURCE");
            event.put("from", from);
            event.put("to", to);
            event.put("score", score);
            event.put("severity", score >= 7 ? "NONE" : score >= 4 ? "HIGH" : "CRITICAL");
            event.put("episodeStart", "HEALTHY".equals(from));
            event.put("episodeEnd", "HEALTHY".equals(to));
            event.put("createdAt", createdAt.toOffsetDateTime().toString());
            String direction = recovery ? "recovered" : "degraded";
            String name = resource.charAt(0) + resource.substring(1).toLowerCase();
            event.put("summary", String.format("%s health %s from %s to %s (score %.1f)%s", name, direction, from, to,
                    score, recovery ? "" : ", worst: Connections 3.1"));
            event.put("groups", Map.of("General", score));
            if (!recovery) {
                event.put("items", List.of(Map.of("name", "Connections", "group", "Pool", "score", 3.1f,
                        "value", 95f, "description", "95% of the pool in use")));
            }
            events.add(event);
        }
    }
}
