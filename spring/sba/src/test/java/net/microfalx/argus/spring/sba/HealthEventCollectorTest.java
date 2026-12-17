package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.domain.entities.Instance;
import de.codecentric.boot.admin.server.domain.events.InstanceEvent;
import de.codecentric.boot.admin.server.domain.values.Endpoints;
import de.codecentric.boot.admin.server.domain.values.InstanceId;
import de.codecentric.boot.admin.server.domain.values.Registration;
import de.codecentric.boot.admin.server.services.InstanceRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HealthEventCollectorTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    private final InstanceRegistry registry = mock(InstanceRegistry.class);
    private final HealthEventsProperties properties = new HealthEventsProperties();
    private final Map<InstanceId, List<Map<String, Object>>> responses = new HashMap<>();
    private final List<Instant> queries = new CopyOnWriteArrayList<>();
    private HealthEventCollector collector;

    @BeforeEach
    void setUp() {
        collector = new HealthEventCollector(registry, Flux.empty(), (instance, since) -> {
            queries.add(since);
            List<Map<String, Object>> events = responses.get(instance.getId());
            return events == null ? Flux.error(new IllegalStateException("Connection refused")) : Flux.fromIterable(events);
        }, properties, () -> NOW);
    }

    @Test
    void eventsAreCollectedOnce() {
        Instance instance = instance("a", true);
        when(registry.getInstances()).thenReturn(Flux.just(instance));
        responses.put(instance.getId(), List.of(event("1", "DEGRADATION", "2026-12-16T06:00:00-05:00"),
                event("2", "RECOVERY", "2026-12-16T11:30:00Z")));
        List<InstanceEvent> streamed = new CopyOnWriteArrayList<>();
        collector.stream().subscribe(streamed::add);

        collector.updateAll().block();
        collector.updateAll().block();

        List<InstanceEvent> events = collector.getEvents().collectList().block();
        assertThat(events).hasSize(2).allSatisfy(event -> assertThat(event.getInstance()).isEqualTo(instance.getId()));
        assertThat(events).extracting(InstanceEvent::getType)
                .containsExactlyInAnyOrder(HealthInstanceEvent.DEGRADED, HealthInstanceEvent.RECOVERED);
        assertThat(events).extracting(InstanceEvent::getTimestamp)
                .containsExactlyInAnyOrder(Instant.parse("2026-12-16T11:00:00Z"), Instant.parse("2026-12-16T11:30:00Z"));
        assertThat(((HealthInstanceEvent) events.get(0)).getHealth()).containsKeys("id", "kind", "summary");
        assertThat(streamed).hasSize(2);
        // first query loads the history, the next one starts at the most recent event
        assertThat(queries).containsExactly(NOW.minus(properties.getHistory()), Instant.parse("2026-12-16T11:30:00Z"));
    }

    @Test
    void instancesWithoutTheEndpointAreIgnored() {
        Instance instance = instance("a", false);
        when(registry.getInstances()).thenReturn(Flux.just(instance));

        collector.updateAll().block();

        assertThat(queries).isEmpty();
        assertThat(collector.getEvents().collectList().block()).isEmpty();
    }

    @Test
    void failuresAreIgnored() {
        Instance failing = instance("a", true);
        Instance working = instance("b", true);
        when(registry.getInstances()).thenReturn(Flux.just(failing, working));
        responses.put(working.getId(), List.of(event("1", "DEGRADATION", "2026-12-16T11:00:00Z")));

        collector.updateAll().block();

        assertThat(collector.getEvents().collectList().block()).hasSize(1);
    }

    @Test
    void onlyTheMostRecentEventsAreKept() {
        properties.setMaxEvents(2);
        Instance instance = instance("a", true);
        when(registry.getInstances()).thenReturn(Flux.just(instance));
        responses.put(instance.getId(), List.of(event("1", "DEGRADATION", "2026-12-16T09:00:00Z"),
                event("2", "RECOVERY", "2026-12-16T10:00:00Z"), event("3", "DEGRADATION", "2026-12-16T11:00:00Z")));

        collector.updateAll().block();

        assertThat(collector.getEvents().collectList().block()).extracting(e -> ((HealthInstanceEvent) e).getEventId())
                .containsExactlyInAnyOrder("2", "3");
    }

    @Test
    void eventsOfRemovedInstancesAreDropped() {
        Instance instance = instance("a", true);
        when(registry.getInstances()).thenReturn(Flux.just(instance));
        responses.put(instance.getId(), List.of(event("1", "DEGRADATION", "2026-12-16T11:00:00Z")));
        collector.updateAll().block();
        assertThat(collector.getEvents().collectList().block()).hasSize(1);

        when(registry.getInstances()).thenReturn(Flux.empty());
        collector.updateAll().block();

        assertThat(collector.getEvents().collectList().block()).isEmpty();
    }

    @Test
    void timeoutIsApplied() {
        properties.setTimeout(Duration.ofMillis(50));
        HealthEventCollector slow = new HealthEventCollector(registry, Flux.empty(),
                (instance, since) -> Flux.<Map<String, Object>>never(), properties, () -> NOW);
        when(registry.getInstances()).thenReturn(Flux.just(instance("a", true)));

        slow.updateAll().block(Duration.ofSeconds(5));

        assertThat(slow.getEvents().collectList().block()).isEmpty();
    }

    private static Instance instance(String id, boolean withEndpoint) {
        Instance instance = Instance.create(InstanceId.of(id))
                .register(Registration.create("app-" + id, "http://localhost:8080/actuator/health").build());
        Endpoints endpoints = withEndpoint
                ? Endpoints.single("health", "http://localhost:8080/actuator/health")
                .withEndpoint(HealthEventCollector.ENDPOINT, "http://localhost:8080/actuator/healthevents")
                : Endpoints.single("health", "http://localhost:8080/actuator/health");
        return instance.withEndpoints(endpoints);
    }

    private static Map<String, Object> event(String id, String kind, String createdAt) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("id", id);
        event.put("kind", kind);
        event.put("resource", "SERVICE");
        event.put("createdAt", createdAt);
        event.put("summary", "Service health changed");
        return event;
    }
}
