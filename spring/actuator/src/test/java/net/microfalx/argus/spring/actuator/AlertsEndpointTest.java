package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Alert;
import net.microfalx.argus.api.IssueService;
import net.microfalx.argus.api.LoggerEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AlertsEndpointTest {

    @Test
    void listsPendingAlertsWithoutStackTrace() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.getActiveAlerts()).thenReturn(List.of(
                alert("w1", LoggerEvent.Level.WARN, false),
                alert("e1", LoggerEvent.Level.ERROR, true)));

        AlertsEndpoint endpoint = new AlertsEndpoint(() -> issueService);

        assertThat(endpoint.getAlerts()).extracting(AlertMetadata::getId).containsExactly("w1");
        assertThat(endpoint.getAlerts().iterator().next().getFailureStackTrace()).isNull();
    }

    @Test
    void listsAlertsMostSevereFirst() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.getActiveAlerts()).thenReturn(List.of(
                alert("w1", LoggerEvent.Level.WARN, false),
                alert("e1", LoggerEvent.Level.ERROR, false)));

        AlertsEndpoint endpoint = new AlertsEndpoint(() -> issueService);

        assertThat(endpoint.getAlerts()).extracting(AlertMetadata::getId).containsExactly("e1", "w1");
    }

    @Test
    void alertDetailsIncludeStackTrace() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.getAlert("e1")).thenReturn(alert("e1", LoggerEvent.Level.ERROR, false));

        AlertsEndpoint endpoint = new AlertsEndpoint(() -> issueService);

        assertThat(endpoint.getAlert("e1").getFailureStackTrace()).isEqualTo("stack");
        assertThat(endpoint.getAlert("missing")).isNull();
    }

    @Test
    void acknowledgesAlerts() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.acknowledgeAlerts()).thenReturn(5L);
        when(issueService.acknowledgeAlert("e1")).thenReturn(true);

        AlertsEndpoint endpoint = new AlertsEndpoint(() -> issueService);

        assertThat(endpoint.acknowledgeAll()).containsEntry("acknowledged", 5L);
        assertThat(endpoint.acknowledge("e1")).containsEntry("acknowledged", 1);
        assertThat(endpoint.acknowledge("e2")).containsEntry("acknowledged", 0);
    }

    static Alert alert(String id, LoggerEvent.Level level, boolean acknowledged) {
        return Alert.builder().id(id).message("Message " + id).level(level).acknowledged(acknowledged)
                .createdAt(System.currentTimeMillis()).modifiedAt(System.currentTimeMillis())
                .totalOccurrences(1).pendingOccurrences(acknowledged ? 0 : 1)
                .failureStackTrace("stack").build();
    }
}
