package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Alert;
import net.microfalx.argus.api.IssueService;
import org.springframework.boot.actuate.health.AbstractHealthIndicator;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static net.microfalx.argus.spring.actuator.HealthHealthIndicator.IMPACTED;

/**
 * A Spring Boot health indicator exposing the pending (not acknowledged) alerts.
 * <p>
 * The indicator reports {@link HealthHealthIndicator#IMPACTED} when there is at least one pending alert with
 * {@link Alert.Severity#ERROR} severity, {@link Status#UP} otherwise. Alerts can be acknowledged with the
 * {@link AlertsEndpoint}.
 */
public class AlertsHealthIndicator extends AbstractHealthIndicator {

    static final int MAX_ITEMS = 20;

    private final Supplier<IssueService> issueServiceSupplier;

    public AlertsHealthIndicator() {
        this(IssueService::getInstance);
    }

    AlertsHealthIndicator(Supplier<IssueService> issueServiceSupplier) {
        this.issueServiceSupplier = issueServiceSupplier;
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        IssueService issueService = resolveIssueService();
        if (issueService == null) {
            builder.unknown().withDetail("reason", "Argus IssueService is unavailable");
            return;
        }
        List<Alert> alerts = AlertsEndpoint.getPendingAlerts(issueService);
        Alert.Severity severity = alerts.isEmpty() ? null : AlertMetadata.severityOf(alerts.get(0));
        builder.status(toStatus(severity)).withDetails(toDetails(alerts, severity));
    }

    static Status toStatus(Alert.Severity severity) {
        return severity == Alert.Severity.ERROR ? IMPACTED : Status.UP;
    }

    private Map<String, Object> toDetails(Collection<Alert> alerts, Alert.Severity severity) {
        Map<String, Object> severities = new LinkedHashMap<>();
        for (int i = Alert.Severity.values().length - 1; i >= 0; i--) {
            Alert.Severity current = Alert.Severity.values()[i];
            severities.put(current.name(), alerts.stream().filter(alert -> AlertMetadata.severityOf(alert) == current).count());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("count", alerts.size());
        details.put("pendingOccurrences", alerts.stream().mapToLong(Alert::getPendingOccurrences).sum());
        if (severity != null) details.put("severity", severity.name());
        details.put("severities", severities);
        details.put("items", alerts.stream().limit(MAX_ITEMS).map(AlertMetadata::of).toList());
        return details;
    }

    private IssueService resolveIssueService() {
        try {
            return issueServiceSupplier.get();
        } catch (Exception e) {
            return null;
        }
    }
}
