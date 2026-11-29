package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Issue;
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
 * A Spring Boot health indicator exposing the active (not acknowledged) issues.
 * <p>
 * The indicator reports {@link HealthHealthIndicator#IMPACTED} when there is at least one active issue with
 * {@link Issue.Severity#HIGH} or {@link Issue.Severity#CRITICAL} severity, {@link Status#UP} otherwise.
 * Issues can be acknowledged with the {@link IssuesEndpoint}.
 */
public class IssuesHealthIndicator extends AbstractHealthIndicator {

    static final int MAX_ITEMS = 20;

    private final Supplier<IssueService> issueServiceSupplier;

    public IssuesHealthIndicator() {
        this(IssueService::getInstance);
    }

    IssuesHealthIndicator(Supplier<IssueService> issueServiceSupplier) {
        this.issueServiceSupplier = issueServiceSupplier;
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        IssueService issueService = resolveIssueService();
        if (issueService == null) {
            builder.unknown().withDetail("reason", "Argus IssueService is unavailable");
            return;
        }
        List<Issue> issues = issueService.getActiveIssues().stream().sorted(IssueMetadata.ORDER).toList();
        Issue.Severity severity = issues.isEmpty() ? null : issues.get(0).getSeverity();
        builder.status(toStatus(severity)).withDetails(toDetails(issues, severity));
    }

    static Status toStatus(Issue.Severity severity) {
        if (severity == null) return Status.UP;
        return switch (severity) {
            case HIGH, CRITICAL -> IMPACTED;
            default -> Status.UP;
        };
    }

    private Map<String, Object> toDetails(Collection<Issue> issues, Issue.Severity severity) {
        Map<String, Object> severities = new LinkedHashMap<>();
        for (int i = Issue.Severity.values().length - 1; i >= 0; i--) {
            Issue.Severity current = Issue.Severity.values()[i];
            severities.put(current.name(), issues.stream().filter(issue -> issue.getSeverity() == current).count());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("count", issues.size());
        details.put("pendingOccurrences", issues.stream().mapToLong(Issue::getPendingOccurrences).sum());
        if (severity != null) details.put("severity", severity.name());
        details.put("severities", severities);
        details.put("items", issues.stream().limit(MAX_ITEMS).map(IssueMetadata::of).toList());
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
