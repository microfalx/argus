package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Alert;
import net.microfalx.argus.api.IssueService;
import net.microfalx.argus.api.LoggerEvent;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AlertsHealthIndicatorTest {

    @Test
    void upWhenOnlyWarnings() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.getActiveAlerts()).thenReturn(List.of(alert("w1", LoggerEvent.Level.WARN, false)));

        Health health = new AlertsHealthIndicator(() -> issueService).health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("count", 1).containsEntry("severity", "WARN");
    }

    @Test
    void impactedWhenErrorsAndAcknowledgedAlertsIgnored() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.getActiveAlerts()).thenReturn(List.of(
                alert("w1", LoggerEvent.Level.WARN, false),
                alert("e1", LoggerEvent.Level.ERROR, false),
                alert("e2", LoggerEvent.Level.ERROR, true)));

        Health health = new AlertsHealthIndicator(() -> issueService).health();

        assertThat(health.getStatus()).isEqualTo(HealthHealthIndicator.IMPACTED);
        assertThat(health.getDetails()).containsEntry("count", 2).containsEntry("pendingOccurrences", 2L);
        @SuppressWarnings("unchecked")
        List<AlertMetadata> items = (List<AlertMetadata>) health.getDetails().get("items");
        assertThat(items).extracting(AlertMetadata::getId).containsExactly("e1", "w1");
        assertThat(items).allSatisfy(item -> assertThat(item.getFailureStackTrace()).isNull());
    }

    @Test
    void unknownWhenServiceUnavailable() {
        Health health = new AlertsHealthIndicator(() -> null).health();

        assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
    }

    static Alert alert(String id, LoggerEvent.Level level, boolean acknowledged) {
        return Alert.builder().id(id).message("Message " + id).level(level).acknowledged(acknowledged)
                .createdAt(System.currentTimeMillis()).modifiedAt(System.currentTimeMillis())
                .totalOccurrences(1).pendingOccurrences(acknowledged ? 0 : 1)
                .failureStackTrace("stack").build();
    }
}
