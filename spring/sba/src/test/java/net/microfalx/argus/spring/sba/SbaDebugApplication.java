package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.config.EnableAdminServer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.LocalDateTime;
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
            return Health.up().withDetail("score", score).withDetail("report", report)
                    .withDetail("reportHtml", reportHtml)
                    .withDetail("reportSummaryHtml", String.format("&#9679; Debug / Random / Score: <b>%.1f</b>", score))
                    // No real report page here; any local page enables the "Health Report" tab
                    .withDetail("reportPath", "/actuator/health")
                    .build();
        };
    }

    // Fake pending issues/alerts, standing in for argus-spring-actuator's Issues/AlertsHealthIndicator and
    // Issues/AlertsEndpoint (same keys, endpoint ids and JSON shape) so the Applications list counts and the
    // "Issues"/"Alerts" instance tabs can be exercised. Acknowledged entries are gone until a restart.

    private final FakePending issues = new FakePending(List.of(
            fakeIssue("CRITICAL", "CONNECTIVITY", "Database", "Database is not reachable", 5, 12),
            fakeIssue("MEDIUM", "LATENCY", "Web", "Slow responses on /api/orders", 4, 4),
            fakeIssue("LOW", "STABILITY", "Logger", "Warn", 2, 37)));

    private final FakePending alerts = new FakePending(List.of(
            fakeAlert("ERROR", "Failed to process order 42", "Timeout", 3, 9),
            fakeAlert("WARN", "Cache is 90% full", "N/A", 1, 1)));

    @Bean
    public HealthIndicator issuesHealthIndicator() {
        return issues::health;
    }

    @Bean
    public HealthIndicator alertsHealthIndicator() {
        return alerts::health;
    }

    @Bean
    public FakeIssuesEndpoint fakeIssuesEndpoint() {
        return new FakeIssuesEndpoint(issues);
    }

    @Bean
    public FakeAlertsEndpoint fakeAlertsEndpoint() {
        return new FakeAlertsEndpoint(alerts);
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

        Health health() {
            List<Map<String, Object>> list = list();
            Health.Builder builder = Health.up().withDetail("count", list.size()).withDetail("items", list);
            if (!list.isEmpty()) builder.withDetail("severity", list.get(0).get("severity"));
            return builder.build();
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
}
