package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Resource;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HealthEventsEndpointTest {

    @Test
    void eventsOfAllTypesAreReturnedWithTheirResourceType() {
        Health impacted = new Health("server");
        impacted.update("Memory", "Heap", 5);
        Health.Event degradation = impacted.toEvent(Health.Area.HEALTHY, null);
        Health healthy = new Health("database");
        healthy.update("Connections", "Pool", 9);
        Health.Event recovery = healthy.toEvent(Health.Area.FAULTY, null);

        HealthService healthService = mock(HealthService.class);
        when(healthService.getEvents(any(), any(), any())).thenReturn(List.of());
        when(healthService.getEvents(eq(Resource.Type.SERVER), any(), any())).thenReturn(List.of(degradation));
        when(healthService.getEvents(eq(Resource.Type.DATABASE), any(), any())).thenReturn(List.of(recovery));

        List<HealthEventMetadata> events = new HealthEventsEndpoint(() -> healthService).getEvents(null, null);

        assertThat(events).hasSize(2);
        HealthEventMetadata server = events.stream().filter(e -> e.getResource() == Resource.Type.SERVER)
                .findFirst().orElseThrow();
        assertThat(server.getId()).isEqualTo(degradation.getId());
        assertThat(server.getKind()).isEqualTo(Health.Event.Kind.DEGRADATION);
        assertThat(server.getFrom()).isEqualTo(Health.Area.HEALTHY);
        assertThat(server.getTo()).isEqualTo(Health.Area.IMPACTED);
        assertThat(server.isEpisodeStart()).isTrue();
        assertThat(server.getCreatedAt()).isNotNull();
        assertThat(server.getItems()).isNotEmpty();
        assertThat(server.getItems().get(0).getName()).isEqualTo("Heap");
        assertThat(server.getSummary()).startsWith("Server health degraded from HEALTHY to IMPACTED");

        HealthEventMetadata database = events.stream().filter(e -> e.getResource() == Resource.Type.DATABASE)
                .findFirst().orElseThrow();
        assertThat(database.getKind()).isEqualTo(Health.Event.Kind.RECOVERY);
        assertThat(database.isEpisodeEnd()).isTrue();
    }

    @Test
    void sinceAndTypeAreApplied() {
        HealthService healthService = mock(HealthService.class);
        when(healthService.getEvents(any(), any(), any())).thenReturn(List.of());

        List<HealthEventMetadata> events = new HealthEventsEndpoint(() -> healthService)
                .getEvents("2026-12-16T10:00:00Z", "database");

        assertThat(events).isEmpty();
        LocalDateTime start = LocalDateTime.ofInstant(java.time.Instant.parse("2026-12-16T10:00:00Z"),
                ZoneId.systemDefault());
        verify(healthService).getEvents(eq(Resource.Type.DATABASE), eq(start), isNull());
    }

    @Test
    void invalidArgumentsAreRejected() {
        HealthService healthService = mock(HealthService.class);
        HealthEventsEndpoint endpoint = new HealthEventsEndpoint(() -> healthService);

        assertThatThrownBy(() -> endpoint.getEvents("yesterday", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> endpoint.getEvents(null, "planet")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unavailableServiceFails() {
        assertThatThrownBy(() -> new HealthEventsEndpoint(() -> null).getEvents(null, null))
                .isInstanceOf(IllegalStateException.class);
    }
}
