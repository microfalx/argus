package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Issue;
import net.microfalx.argus.api.IssueService;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;

import java.util.Collection;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Exposes the active issues through Spring Boot Actuator and allows them to be acknowledged.
 * <ul>
 *     <li>{@code GET /actuator/issues} - lists active issues, most severe first</li>
 *     <li>{@code GET /actuator/issues/{id}} - returns one active issue</li>
 *     <li>{@code POST /actuator/issues} - acknowledges all active issues</li>
 *     <li>{@code POST /actuator/issues/{id}} - acknowledges one active issue</li>
 * </ul>
 */
@Endpoint(id = "issues")
public class IssuesEndpoint {

    private final Supplier<IssueService> issueServiceSupplier;

    public IssuesEndpoint() {
        this(IssueService::getInstance);
    }

    IssuesEndpoint(Supplier<IssueService> issueServiceSupplier) {
        this.issueServiceSupplier = issueServiceSupplier;
    }

    @ReadOperation
    public Collection<IssueMetadata> getIssues() {
        IssueService issueService = getIssueService();
        return issueService.getActiveIssues().stream().sorted(IssueMetadata.ORDER).map(IssueMetadata::of).toList();
    }

    @ReadOperation
    public IssueMetadata getIssue(@Selector String id) {
        Issue issue = getIssueService().getIssue(id);
        return issue != null ? IssueMetadata.of(issue) : null;
    }

    @WriteOperation
    public Map<String, Object> acknowledgeAll() {
        return Map.of("acknowledged", getIssueService().acknowledgeIssues());
    }

    @WriteOperation
    public Map<String, Object> acknowledge(@Selector String id) {
        return Map.of("acknowledged", getIssueService().acknowledgeIssue(id) ? 1 : 0);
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
