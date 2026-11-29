package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.IssueService;
import net.microfalx.argus.api.LoggerEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static net.microfalx.argus.spring.actuator.AlertsHealthIndicatorTest.alert;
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
}
