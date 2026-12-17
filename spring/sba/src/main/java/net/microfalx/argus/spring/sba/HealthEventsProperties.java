package net.microfalx.argus.spring.sba;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Settings of the collector which brings the Argus health events of the monitored instances into the SBA Journal.
 */
@ConfigurationProperties(prefix = HealthEventsProperties.PREFIX)
public class HealthEventsProperties {

    public static final String PREFIX = "argus.sba.health-events";

    /**
     * Whether the health events are collected and shown in the Journal.
     */
    private boolean enabled = true;

    /**
     * How often the instances are polled for new health events.
     */
    private Duration interval = Duration.ofSeconds(30);

    /**
     * How long to wait for an instance to return its health events.
     */
    private Duration timeout = Duration.ofSeconds(10);

    /**
     * How far back health events are loaded (and kept), when an instance is seen for the first time.
     */
    private Duration history = Duration.ofDays(7);

    /**
     * The maximum number of (most recent) health events kept for each instance.
     */
    private int maxEvents = 100;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Duration getInterval() {
        return interval;
    }

    public void setInterval(Duration interval) {
        this.interval = interval;
    }

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }

    public Duration getHistory() {
        return history;
    }

    public void setHistory(Duration history) {
        this.history = history;
    }

    public int getMaxEvents() {
        return maxEvents;
    }

    public void setMaxEvents(int maxEvents) {
        this.maxEvents = maxEvents;
    }
}
