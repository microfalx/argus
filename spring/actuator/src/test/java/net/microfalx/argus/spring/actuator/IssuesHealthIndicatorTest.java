package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Issue;
import net.microfalx.argus.api.IssueService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IssuesHealthIndicatorTest {

    @Test
    void upWhenNoIssues() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.getActiveIssues()).thenReturn(List.of());

        Health health = new IssuesHealthIndicator(() -> issueService).health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("count", 0).doesNotContainKey("severity");
        assertThat((List<?>) health.getDetails().get("items")).isEmpty();
    }

    @Test
    void upWhenOnlyMinorIssues() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.getActiveIssues()).thenReturn(List.of(
                Issue.create(Issue.Type.STABILITY, "Warn").withSeverity(Issue.Severity.LOW)));

        Health health = new IssuesHealthIndicator(() -> issueService).health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("severity", "LOW");
    }

    @Test
    void impactedWhenSevereIssues() {
        Issue low = Issue.create(Issue.Type.STABILITY, "Warn").withSeverity(Issue.Severity.LOW);
        Issue critical = Issue.create(Issue.Type.CONNECTIVITY, "Database").withSeverity(Issue.Severity.CRITICAL);
        IssueService issueService = mock(IssueService.class);
        when(issueService.getActiveIssues()).thenReturn(List.of(low, critical));

        Health health = new IssuesHealthIndicator(() -> issueService).health();

        assertThat(health.getStatus()).isEqualTo(HealthHealthIndicator.IMPACTED);
        assertThat(health.getDetails()).containsEntry("count", 2).containsEntry("severity", "CRITICAL");
        @SuppressWarnings("unchecked")
        Map<String, Object> severities = (Map<String, Object>) health.getDetails().get("severities");
        assertThat(severities).containsEntry("CRITICAL", 1L).containsEntry("LOW", 1L).containsEntry("HIGH", 0L);
        @SuppressWarnings("unchecked")
        List<IssueMetadata> items = (List<IssueMetadata>) health.getDetails().get("items");
        assertThat(items).extracting(IssueMetadata::getId).containsExactly(critical.getId(), low.getId());
    }

    @Test
    void unknownWhenServiceUnavailable() {
        Health health = new IssuesHealthIndicator(() -> null).health();

        assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
    }
}
