package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Issue;
import net.microfalx.argus.api.IssueService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class IssuesEndpointTest {

    @Test
    void listsIssuesMostSevereFirst() {
        Issue low = Issue.create(Issue.Type.STABILITY, "Warn").withSeverity(Issue.Severity.LOW);
        Issue high = Issue.create(Issue.Type.LATENCY, "Slow").withSeverity(Issue.Severity.HIGH);
        IssueService issueService = mock(IssueService.class);
        when(issueService.getActiveIssues()).thenReturn(List.of(low, high));
        when(issueService.getIssue(high.getId())).thenReturn(high);

        IssuesEndpoint endpoint = new IssuesEndpoint(() -> issueService);

        assertThat(endpoint.getIssues()).extracting(IssueMetadata::getId).containsExactly(high.getId(), low.getId());
        assertThat(endpoint.getIssue(high.getId()).getSeverity()).isEqualTo(Issue.Severity.HIGH);
        assertThat(endpoint.getIssue("missing")).isNull();
    }

    @Test
    void acknowledgesIssues() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.acknowledgeIssues()).thenReturn(3L);
        when(issueService.acknowledgeIssue("a")).thenReturn(true);

        IssuesEndpoint endpoint = new IssuesEndpoint(() -> issueService);

        assertThat(endpoint.acknowledgeAll()).containsEntry("acknowledged", 3L);
        assertThat(endpoint.acknowledge("a")).containsEntry("acknowledged", 1);
        assertThat(endpoint.acknowledge("b")).containsEntry("acknowledged", 0);
        verify(issueService).acknowledgeIssues();
    }

    @Test
    void failsWhenServiceUnavailable() {
        IssuesEndpoint endpoint = new IssuesEndpoint(() -> null);

        assertThatThrownBy(endpoint::acknowledgeAll).isInstanceOf(IllegalStateException.class);
    }
}
