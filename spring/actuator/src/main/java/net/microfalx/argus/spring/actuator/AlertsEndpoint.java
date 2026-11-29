package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Alert;
import net.microfalx.argus.api.IssueService;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Exposes the pending alerts through Spring Boot Actuator and allows them to be acknowledged.
 * <ul>
 *     <li>{@code GET /actuator/alerts} - lists pending alerts, most severe first</li>
 *     <li>{@code GET /actuator/alerts/{id}} - returns one alert, including the failure stack trace</li>
 *     <li>{@code POST /actuator/alerts} - acknowledges all pending alerts</li>
 *     <li>{@code POST /actuator/alerts/{id}} - acknowledges one pending alert</li>
 * </ul>
 */
@Endpoint(id = "alerts")
public class AlertsEndpoint {

    private final Supplier<IssueService> issueServiceSupplier;

    public AlertsEndpoint() {
        this(IssueService::getInstance);
    }

    AlertsEndpoint(Supplier<IssueService> issueServiceSupplier) {
        this.issueServiceSupplier = issueServiceSupplier;
    }

    @ReadOperation
    public Collection<AlertMetadata> getAlerts() {
        return getPendingAlerts(getIssueService()).stream().map(AlertMetadata::of).toList();
    }

    @ReadOperation
    public AlertMetadata getAlert(@Selector String id) {
        Alert alert = getIssueService().getAlert(id);
        return alert != null ? AlertMetadata.of(alert, true) : null;
    }

    @WriteOperation
    public Map<String, Object> acknowledgeAll() {
        return Map.of("acknowledged", getIssueService().acknowledgeAlerts());
    }

    @WriteOperation
    public Map<String, Object> acknowledge(@Selector String id) {
        return Map.of("acknowledged", getIssueService().acknowledgeAlert(id) ? 1 : 0);
    }

    /**
     * Returns the pending alerts, most severe first.
     *
     * @param issueService the logger service
     * @return a non-null instance
     */
    static List<Alert> getPendingAlerts(IssueService issueService) {
        Collection<Alert> alerts = issueService.getActiveAlerts();
        if (alerts == null) return List.of();
        return alerts.stream().filter(alert -> !alert.isAcknowledged()).sorted(AlertMetadata.ORDER).toList();
    }

    private IssueService getIssueService() {
        IssueService issueService;
        try {
            issueService = issueServiceSupplier.get();
        } catch (Exception e) {
            throw new IllegalStateException("Argus IssueService is unavailable", e);
        }
        if (issueService == null) throw new IllegalStateException("Argus IssueService is unavailable");
        return issueService;
    }
}
