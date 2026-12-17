package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.domain.entities.Instance;
import de.codecentric.boot.admin.server.domain.events.InstanceEndpointsDetectedEvent;
import de.codecentric.boot.admin.server.domain.events.InstanceEvent;
import de.codecentric.boot.admin.server.domain.values.InstanceId;
import de.codecentric.boot.admin.server.services.InstanceRegistry;
import de.codecentric.boot.admin.server.web.client.InstanceWebClient;
import org.reactivestreams.Publisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * Collects the Argus health events of the monitored instances, so they can be shown in the SBA Journal.
 * <p>
 * Every {@link HealthEventsProperties#getInterval() interval}, and as soon as the endpoints of an instance are
 * detected, each registered instance exposing the {@code healthevents} actuator endpoint is asked for the events
 * recorded since the last one it returned (or, the first time, within the {@link HealthEventsProperties#getHistory()
 * history}). The calls go through SBA's {@link InstanceWebClient}, so they carry the same credentials, headers and
 * timeouts as the status/info polling.
 * <p>
 * The applications persist their health events, so the collector keeps them only in memory (the most recent
 * {@link HealthEventsProperties#getMaxEvents()} per instance): after a restart of the SBA they are loaded again.
 * New events are also published to the {@link #stream() stream} consumed by the live Journal.
 */
public class HealthEventCollector {

    private static final Logger LOGGER = LoggerFactory.getLogger(HealthEventCollector.class);

    static final String ENDPOINT = "healthevents";

    private static final int CONCURRENCY = 8;
    private static final ParameterizedTypeReference<Map<String, Object>> EVENT_TYPE = new ParameterizedTypeReference<>() {
    };

    private final InstanceRegistry registry;
    private final Publisher<InstanceEvent> instanceEvents;
    private final BiFunction<Instance, Instant, Flux<Map<String, Object>>> fetcher;
    private final HealthEventsProperties properties;
    private final Supplier<Instant> clock;

    private final Map<InstanceId, InstanceEvents> events = new ConcurrentHashMap<>();
    private final Sinks.Many<InstanceEvent> sink = Sinks.many().multicast().directBestEffort();
    private final AtomicLong sequence = new AtomicLong();

    private volatile Scheduler scheduler;
    private volatile Disposable subscription;

    public HealthEventCollector(InstanceRegistry registry, Publisher<InstanceEvent> instanceEvents,
                                InstanceWebClient instanceWebClient, HealthEventsProperties properties) {
        this(registry, instanceEvents, (instance, since) -> instanceWebClient.instance(instance).get()
                .uri(ENDPOINT + "?since={since}", since.toString())
                .retrieve().bodyToFlux(EVENT_TYPE), properties, Instant::now);
    }

    HealthEventCollector(InstanceRegistry registry, Publisher<InstanceEvent> instanceEvents,
                         BiFunction<Instance, Instant, Flux<Map<String, Object>>> fetcher,
                         HealthEventsProperties properties, Supplier<Instant> clock) {
        this.registry = registry;
        this.instanceEvents = instanceEvents;
        this.fetcher = fetcher;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Starts polling the instances.
     */
    public void start() {
        scheduler = Schedulers.newSingle("argus-health-events");
        Flux<Void> periodic = Flux.interval(Duration.ZERO, properties.getInterval(), scheduler)
                .onBackpressureDrop()
                .concatMap(tick -> updateAll().onErrorResume(this::logFailure), 1);
        Flux<Void> detected = Flux.from(instanceEvents)
                .ofType(InstanceEndpointsDetectedEvent.class)
                .flatMap(event -> registry.getInstance(event.getInstance())
                        .flatMap(this::update).onErrorResume(this::logFailure));
        subscription = Flux.merge(periodic, detected).subscribe();
    }

    /**
     * Stops polling the instances.
     */
    public void stop() {
        if (subscription != null) subscription.dispose();
        if (scheduler != null) scheduler.dispose();
    }

    /**
     * Returns the collected health events of all instances.
     *
     * @return a non-null instance
     */
    public Flux<InstanceEvent> getEvents() {
        return Flux.defer(() -> Flux.fromIterable(events.values()).flatMapIterable(InstanceEvents::list));
    }

    /**
     * Returns the health events collected from now on.
     *
     * @return a non-null instance
     */
    public Flux<InstanceEvent> stream() {
        return sink.asFlux();
    }

    /**
     * Polls all the instances which expose health events and forgets the instances which are gone.
     *
     * @return a mono which completes when all instances were polled
     */
    Mono<Void> updateAll() {
        return registry.getInstances().collectList().flatMapMany(instances -> {
            Set<InstanceId> ids = new HashSet<>();
            instances.forEach(instance -> ids.add(instance.getId()));
            events.keySet().retainAll(ids);
            return Flux.fromIterable(instances);
        }).flatMap(this::update, CONCURRENCY).then();
    }

    /**
     * Polls one instance for new health events.
     *
     * @param instance the instance
     * @return a mono which completes when the instance was polled (it never fails)
     */
    Mono<Void> update(Instance instance) {
        if (!instance.isRegistered() || !instance.getEndpoints().isPresent(ENDPOINT)) return Mono.empty();
        InstanceEvents instanceEvents = events.computeIfAbsent(instance.getId(),
                id -> new InstanceEvents(id, clock.get().minus(properties.getHistory())));
        return fetcher.apply(instance, instanceEvents.getSince())
                .collectList()
                .timeout(properties.getTimeout())
                .doOnNext(payloads -> publish(instanceEvents.add(payloads)))
                .doOnError(e -> LOGGER.debug("Failed to retrieve health events of {} ({}): {}",
                        instance.getRegistration().getName(), instance.getId(), e.getMessage()))
                .onErrorResume(e -> Mono.empty())
                .then();
    }

    private Mono<Void> logFailure(Throwable throwable) {
        LOGGER.warn("Failed to collect health events", throwable);
        return Mono.empty();
    }

    private void publish(List<HealthInstanceEvent> newEvents) {
        synchronized (sink) {
            for (HealthInstanceEvent event : newEvents) {
                sink.tryEmitNext(event);
            }
        }
    }

    /**
     * Converts a health event, as returned by the actuator endpoint, into an instance event.
     *
     * @param instance the instance
     * @param payload  the event
     * @return the instance event, {@code null} if the event cannot be converted
     */
    HealthInstanceEvent toInstanceEvent(InstanceId instance, Map<String, Object> payload) {
        Object id = payload.get("id");
        Instant timestamp = parseTimestamp(payload.get("createdAt"));
        if (id == null || timestamp == null) return null;
        String type = "RECOVERY".equals(payload.get("kind")) ? HealthInstanceEvent.RECOVERED : HealthInstanceEvent.DEGRADED;
        return new HealthInstanceEvent(instance, sequence.incrementAndGet(), type, timestamp, id.toString(), payload);
    }

    private static Instant parseTimestamp(Object value) {
        if (value instanceof Number number) {
            // epoch seconds (with a fraction) when dates are written as timestamps
            double seconds = number.doubleValue();
            return Instant.ofEpochSecond((long) seconds, Math.round((seconds - Math.floor(seconds)) * 1e9));
        } else if (value instanceof String text) {
            try {
                return ZonedDateTime.parse(text).toInstant();
            } catch (DateTimeParseException e) {
                try {
                    return Instant.parse(text);
                } catch (DateTimeParseException e2) {
                    return null;
                }
            }
        }
        return null;
    }

    /**
     * The health events of one instance.
     */
    private final class InstanceEvents {

        private final InstanceId instance;
        private final Map<String, HealthInstanceEvent> byId = new HashMap<>();
        private Instant since;

        private InstanceEvents(InstanceId instance, Instant since) {
            this.instance = instance;
            this.since = since;
        }

        /**
         * Returns the time of the most recent event, which is the start of the next query: anchored on the clock
         * of the instance, so a clock skew between the SBA and the instance does not lose events. The most recent
         * event is returned again, and ignored.
         */
        synchronized Instant getSince() {
            return since;
        }

        synchronized List<HealthInstanceEvent> list() {
            return List.copyOf(byId.values());
        }

        synchronized List<HealthInstanceEvent> add(List<Map<String, Object>> payloads) {
            List<HealthInstanceEvent> added = new ArrayList<>();
            for (Map<String, Object> payload : payloads) {
                Object id = payload.get("id");
                if (id == null || byId.containsKey(id.toString())) continue;
                HealthInstanceEvent event = toInstanceEvent(instance, payload);
                if (event == null) continue;
                byId.put(event.getEventId(), event);
                added.add(event);
                if (event.getTimestamp().isAfter(since)) since = event.getTimestamp();
            }
            if (byId.size() > properties.getMaxEvents()) {
                byId.values().stream().sorted(Comparator.comparing(InstanceEvent::getTimestamp))
                        .limit(byId.size() - properties.getMaxEvents()).toList()
                        .forEach(event -> {
                            byId.remove(event.getEventId());
                            added.remove(event);
                        });
            }
            return added;
        }
    }
}
