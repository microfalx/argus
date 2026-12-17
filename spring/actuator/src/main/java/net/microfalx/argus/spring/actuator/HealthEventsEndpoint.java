package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Resource;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.lang.Nullable;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Supplier;

import static net.microfalx.lang.StringUtils.isEmpty;

/**
 * Exposes the health events (threshold crossings: degradations and recoveries, see {@link Health.Event}) through
 * Spring Boot Actuator.
 * <ul>
 *     <li>{@code GET /actuator/healthevents} - the events of all resource types, oldest first</li>
 *     <li>{@code GET /actuator/healthevents?since=2026-12-16T10:00:00Z} - only the events recorded at or after a
 *     given time (an ISO-8601 instant or date-time with offset)</li>
 *     <li>{@code GET /actuator/healthevents?type=database} - only the events of a resource type</li>
 * </ul>
 * At most {@link #MAX_EVENTS} (the most recent) events are returned. Spring Boot Admin (with {@code argus-spring-sba})
 * polls this endpoint and shows the events in its Journal, next to the {@code UP}/{@code DOWN} status changes.
 */
@Endpoint(id = HealthEventsEndpoint.ID)
public class HealthEventsEndpoint {

    public static final String ID = "healthevents";

    /**
     * The maximum number of events returned by one call.
     */
    static final int MAX_EVENTS = 1000;

    private final Supplier<HealthService> healthServiceSupplier;

    public HealthEventsEndpoint() {
        this(HealthService::getInstance);
    }

    HealthEventsEndpoint(Supplier<HealthService> healthServiceSupplier) {
        this.healthServiceSupplier = healthServiceSupplier;
    }

    @ReadOperation
    public List<HealthEventMetadata> getEvents(@Nullable String since, @Nullable String type) {
        HealthService healthService = getHealthService();
        LocalDateTime start = parseSince(since);
        Collection<Resource.Type> types = isEmpty(type) ? List.of(Resource.Type.values()) : List.of(parseType(type));
        List<HealthEventMetadata> events = new ArrayList<>();
        for (Resource.Type resourceType : types) {
            Collection<Health.Event> eventsByType = healthService.getEvents(resourceType, start, null);
            if (eventsByType == null) continue;
            for (Health.Event event : eventsByType) {
                events.add(HealthEventMetadata.of(resourceType, event));
            }
        }
        events.sort(Comparator.comparing(HealthEventMetadata::getCreatedAt));
        return events.size() > MAX_EVENTS ? List.copyOf(events.subList(events.size() - MAX_EVENTS, events.size())) : events;
    }

    private LocalDateTime parseSince(String since) {
        if (isEmpty(since)) return null;
        Instant instant;
        try {
            instant = Instant.parse(since);
        } catch (DateTimeParseException e) {
            try {
                instant = OffsetDateTime.parse(since).toInstant();
            } catch (DateTimeParseException e2) {
                throw new IllegalArgumentException("Invalid 'since' (expected an ISO-8601 instant): " + since, e2);
            }
        }
        // events are stored with a local time
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }

    private Resource.Type parseType(String type) {
        try {
            return Resource.Type.valueOf(type.toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw new IllegalArgumentException("Unknown resource type: " + type, e);
        }
    }

    private HealthService getHealthService() {
        HealthService healthService;
        try {
            healthService = healthServiceSupplier.get();
        } catch (Exception e) {
            throw new IllegalStateException("Argus HealthService is unavailable", e);
        }
        if (healthService == null) throw new IllegalStateException("Argus HealthService is unavailable");
        return healthService;
    }
}
