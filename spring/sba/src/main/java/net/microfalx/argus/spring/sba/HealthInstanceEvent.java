package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.domain.events.InstanceEvent;
import de.codecentric.boot.admin.server.domain.values.InstanceId;

import java.io.Serial;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * An Argus health event (a threshold crossing reported by the {@code healthevents} actuator endpoint), presented
 * as a Spring Boot Admin {@link InstanceEvent} so the Journal lists it next to the {@code STATUS_CHANGED} events.
 * <p>
 * The event never enters SBA's event store (it does not change the state of the instance); it is only merged
 * into the {@code /instances/events} responses by {@link ArgusInstancesController}. The Journal shows its
 * {@link #getType() type} in the "Event" column and the {@link #getHealth() payload} (as returned by the
 * actuator endpoint) when the row is expanded.
 */
public final class HealthInstanceEvent extends InstanceEvent {

    @Serial
    private static final long serialVersionUID = 4271089534211873261L;

    /**
     * The health got worse (crossed the warning or error threshold downwards).
     */
    public static final String DEGRADED = "HEALTH_DEGRADED";

    /**
     * The health got better (crossed the error or warning threshold upwards).
     */
    public static final String RECOVERED = "HEALTH_RECOVERED";

    private final String eventId;
    private final Map<String, Object> health;

    HealthInstanceEvent(InstanceId instance, long version, String type, Instant timestamp, String eventId,
                        Map<String, Object> health) {
        super(instance, version, type, timestamp);
        this.eventId = eventId;
        this.health = Collections.unmodifiableMap(new LinkedHashMap<>(health));
    }

    /**
     * Returns the identifier of the Argus health event.
     *
     * @return a non-null instance
     */
    String getEventId() {
        return eventId;
    }

    /**
     * Returns the health event, as returned by the actuator endpoint.
     *
     * @return a non-null instance
     */
    public Map<String, Object> getHealth() {
        return health;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof HealthInstanceEvent that)) return false;
        return getInstance().equals(that.getInstance()) && eventId.equals(that.eventId);
    }

    @Override
    public int hashCode() {
        return 31 * getInstance().hashCode() + eventId.hashCode();
    }

    @Override
    public String toString() {
        return "HealthInstanceEvent{instance=" + getInstance() + ", type=" + getType() + ", timestamp="
                + getTimestamp() + ", eventId=" + eventId + '}';
    }
}
