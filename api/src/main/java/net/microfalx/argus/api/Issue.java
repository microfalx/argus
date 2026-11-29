package net.microfalx.argus.api;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import net.microfalx.lang.*;
import net.microfalx.lang.annotation.Name;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import static java.util.Collections.emptyMap;
import static java.util.Collections.unmodifiableMap;
import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.ArgumentUtils.requireNotEmpty;
import static net.microfalx.lang.ExceptionUtils.getRootCauseDescription;
import static net.microfalx.lang.StringUtils.*;
import static net.microfalx.lang.TextUtils.abbreviateMiddle;

/**
 * An issue represents a problem detected in the system, which can be reported and tracked.
 * <p>
 * An issue, compared with an alert, is a voluntary declaration of a "problem" from a service.
 */
@Getter
@ToString
@Slf4j
public class Issue implements Identifiable<String>, Nameable, Descriptable, Timestampable<LocalDateTime>, Cloneable {

    private String id;
    private String name;
    private Type type;
    private String module = "-";
    private String description;
    private long firstDetectedAt = System.currentTimeMillis();
    private long lastDetectedAt = firstDetectedAt;
    private Map<String, Object> attributes;
    private int totalOccurrences = 1;
    private int pendingOccurrences = 1;
    private Severity severity = Severity.MEDIUM;
    private Class<?> throwableClass;
    private boolean failed;
    private boolean acknowledged;
    private long acknowledgedAt;

    public static Issue create(Type type, String name) {
        return new Issue(type, name);
    }

    public static Issue create(Type type, String... names) {
        return new Issue(type, abbreviateMiddle(String.join(" : ", names), 60));
    }

    /**
     * Used by serialization (stores).
     */
    @SuppressWarnings("unused")
    private Issue() {
    }

    private Issue(Type type, String name) {
        requireNotEmpty(type);
        this.type = type;
        this.name = defaultIfEmpty(name, NA_STRING);
        updateId();
    }

    @Override
    public LocalDateTime getCreatedAt() {
        return getFirstDetectedAt();
    }

    @Override
    public LocalDateTime getModifiedAt() {
        return getLastDetectedAt();
    }

    /**
     * Returns when the issue was first detected.
     *
     * @return a non-null instance
     */
    public LocalDateTime getFirstDetectedAt() {
        return TimeUtils.toLocalDateTime(firstDetectedAt);
    }

    /**
     * Returns when the issue was last detected.
     *
     * @return a non-null instance
     */
    public LocalDateTime getLastDetectedAt() {
        return TimeUtils.toLocalDateTime(lastDetectedAt);
    }

    /**
     * Returns when the issue was last acknowledged.
     *
     * @return the timestamp, {@code null} if the issue was never acknowledged
     */
    public LocalDateTime getAcknowledgedAt() {
        return acknowledgedAt > 0 ? TimeUtils.toLocalDateTime(acknowledgedAt) : null;
    }

    /**
     * Returns the attributes associated with this issue.
     *
     * @return a non-null instance
     */
    public Map<String, Object> getAttributes() {
        return attributes != null ? unmodifiableMap(attributes) : emptyMap();
    }

    /**
     * Changes the module of this issue.
     *
     * @param module the new module
     * @return a new instance with the updated description
     */
    public Issue withModule(String module) {
        try {
            requireNotEmpty(module);
            Issue copy = copy();
            copy.module = module;
            copy.updateId();
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue module {}", module);
            this.failed = true;
            return this;
        }
    }

    /**
     * Changes the description of this issue.
     *
     * @param description the new description
     * @return a new instance with the updated description
     */
    public Issue withDescription(String description) {
        try {
            Issue copy = copy();
            copy.description = description;
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue description");
            this.failed = true;
            return this;
        }
    }

    /**
     * Changes the description of this issue.
     *
     * @param pattern the new pattern for the description
     * @param args    the arguments passed to format the description
     * @return a new instance with the updated description
     */
    public Issue withDescription(String pattern, Object... args) {
        try {
            Issue copy = copy();
            copy.description = formatMessage(pattern, args);
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue description");
            this.failed = true;
            return this;
        }
    }

    /**
     * Changes the description of this issue including the root cause message of the exception.
     *
     * @param pattern   the new pattern for the description
     * @param args      the arguments passed to format the description
     * @param throwable the exception
     * @return a new instance with the updated description
     */
    public Issue withDescription(Throwable throwable, String pattern, Object... args) {
        try {
            Issue copy = copy();
            copy.description = formatMessage(pattern, args) + ", root cause: " + getRootCauseDescription(throwable);
            copy.throwableClass = throwable != null ? throwable.getClass() : null;
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue description");
            this.failed = true;
            return this;
        }
    }

    /**
     * Changes the severity of this issue.
     *
     * @param severity the new severity
     * @return a new instance with the updated severity
     */
    public Issue withSeverity(Severity severity) {
        try {
            requireNonNull(severity);
            Issue copy = copy();
            copy.severity = severity;
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue severity {]", severity);
            this.failed = true;
            return this;
        }
    }

    /**
     * Changes the total number of occurrences of this issue.
     *
     * @param totalOccurrences the new total occurrences
     * @return a new instance with the updated occurrences
     */
    public Issue withTotalOccurrences(int totalOccurrences) {
        try {
            Issue copy = copy();
            copy.totalOccurrences = totalOccurrences;
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue total occurrences");
            this.failed = true;
            return this;
        }
    }

    /**
     * Changes the number of occurrences of this issue since the last acknowledgement.
     *
     * @param pendingOccurrences the new pending occurrences
     * @return a new instance with the updated occurrences
     */
    public Issue withPendingOccurrences(int pendingOccurrences) {
        try {
            Issue copy = copy();
            copy.pendingOccurrences = pendingOccurrences;
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue pending occurrences");
            this.failed = true;
            return this;
        }
    }

    /**
     * Registers a new detection of this issue, which increments both the total and pending occurrences.
     *
     * @param detectedAt the time when the issue was detected
     * @return a new instance with the updated occurrences
     */
    public Issue withDetectedAt(LocalDateTime detectedAt) {
        try {
            Issue copy = copy();
            requireNonNull(detectedAt);
            long timestamp = TimeUtils.toMillis(detectedAt);
            if (copy.firstDetectedAt == 0) copy.firstDetectedAt = timestamp;
            copy.lastDetectedAt = timestamp;
            copy.totalOccurrences++;
            copy.pendingOccurrences++;
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue detection time");
            this.failed = true;
            return this;
        }
    }

    /**
     * Changes the acknowledgement state of this issue.
     * <p>
     * Acknowledging an issue resets the pending occurrences and records the acknowledgement time
     * (see {@link #getAcknowledgedAt()}), which is kept when the issue is reopened by a new occurrence.
     *
     * @param acknowledged {@code true} if the issue was acknowledged, {@code false} otherwise
     * @return a new instance with the updated acknowledgement state
     */
    public Issue withAcknowledged(boolean acknowledged) {
        try {
            Issue copy = copy();
            copy.acknowledged = acknowledged;
            if (acknowledged) {
                copy.pendingOccurrences = 0;
                copy.acknowledgedAt = System.currentTimeMillis();
            }
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to change issue acknowledgement");
            this.failed = true;
            return this;
        }
    }

    /**
     * Adds an attribute to this issue.
     *
     * @param name  the name of the attribute
     * @param value the value of the attribute
     * @return a new instance with the added attribute
     */
    public Issue withAttribute(String name, Object value) {
        try {
            requireNotEmpty(name);
            Issue copy = copy();
            copy.attributes = new HashMap<>(copy.attributes != null ? copy.attributes : emptyMap());
            copy.attributes.put(name, merge(copy.attributes.get(name), value));
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to update issue attribute {}", name);
            this.failed = true;
            return this;
        }
    }

    /**
     * Adds a counter attribute to this issue.
     *
     * @param name the name of the attribute
     * @return a new instance with the added attribute
     */
    public Issue withAttributeCounter(String name) {
        return withAttribute(name, 1);
    }

    /**
     * Merges this issue with another one.
     * <p>
     * A merged issue is a new occurrence of the problem, so it is no longer acknowledged.
     *
     * @param other the other issue
     * @return a new instance representing the merged issue
     */
    public Issue merge(Issue other) {
        if (other == null) return this;
        try {
            Issue copy = copy();
            copy.firstDetectedAt = Math.min(copy.firstDetectedAt, other.firstDetectedAt);
            copy.lastDetectedAt = Math.max(copy.lastDetectedAt, other.lastDetectedAt);
            copy.totalOccurrences = copy.totalOccurrences + other.totalOccurrences;
            copy.pendingOccurrences = copy.pendingOccurrences + other.pendingOccurrences;
            copy.attributes = merge(copy.attributes, other.attributes);
            copy.acknowledged = false;
            copy.acknowledgedAt = Math.max(copy.acknowledgedAt, other.acknowledgedAt);
            return copy;
        } catch (Exception e) {
            logError(e, "Failed to merge issue {}", other.getName());
            this.failed = true;
            return this;
        }
    }

    /**
     * Registers this issue for reporting.
     */
    public void register() {
        try {
            if (!failed) IssueService.getInstance().register(this);
        } catch (Exception e) {
            logError(e, "Failed to register issue {}", getName());
        }
    }

    /**
     * Returns a description of attributes.
     *
     * @return a non-null instance
     */
    public String getAttributesDescription() {
        if (attributes == null || attributes.isEmpty()) return EMPTY_STRING;
        StringBuilder builder = new StringBuilder();
        attributes.forEach((k, v) -> builder.append(k).append("=").append(v).append(", "));
        if (builder.length() > 2) builder.setLength(builder.length() - 2);
        return defaultIfEmpty(builder.toString(), NA_STRING);
    }

    private void updateId() {
        try {
            Hashing hashing = Hashing.create();
            hashing.update(type.name().toLowerCase());
            hashing.update(StringUtils.toIdentifier(module));
            hashing.update(StringUtils.toIdentifier(name));
            if (throwableClass != null) hashing.update(throwableClass.getName());
            this.id = hashing.asString();
        } catch (Exception e) {
            logError(e, "Failed to update identifier for issue {}", getName());
            this.failed = true;
        }
    }

    private Issue copy() {
        try {
            Issue copy = (Issue) clone();
            copy.attributes = new HashMap<>(attributes != null ? attributes : emptyMap());
            return copy;
        } catch (CloneNotSupportedException e) {
            return ExceptionUtils.rethrowExceptionAndReturn(e);
        }
    }

    private Map<String, Object> merge(Map<String, Object> currentMap, Map<String, Object> newMap) {
        if (currentMap == null || newMap == null) return null;
        Map<String, Object> merged = new java.util.HashMap<>(currentMap);
        newMap.forEach((k, v) -> merged.put(k, merge(merged.get(k), v)));
        return merged;
    }

    private Object merge(Object previous, Object current) {
        if (previous instanceof Number previousNumber && current instanceof Number newNumber) {
            if (previousNumber instanceof Double || newNumber instanceof Double) {
                return previousNumber.doubleValue() + newNumber.doubleValue();
            } else if (previousNumber instanceof Float || newNumber instanceof Float) {
                return previousNumber.floatValue() + newNumber.floatValue();
            } else if (previousNumber instanceof Long || newNumber instanceof Long) {
                return previousNumber.longValue() + newNumber.longValue();
            } else {
                return previousNumber.intValue() + newNumber.intValue();
            }
        }
        return current;
    }

    private void logError(Throwable throwable, String message, Object... args) {
        try {
            if (throwable != null) {
                LOGGER.atError().setCause(throwable).log(message, args);
            } else {
                LOGGER.error(message, args);
            }
        } catch (Exception e) {
            // if it really happens during logging, we don't want to do anything about it
        }
    }

    /**
     * An enum representing the type of the issue.
     */
    public enum Type {

        /**
         * Vulnerabilities, auth issues, data leaks, misconfigurations
         */
        @Name("Security")
        SECURITY,

        /**
         * Denial of Service, excessive requests, abuse
         */
        @Name("Denial of Service")
        DOS,

        /**
         * Slow responses, high latency, excessive resource usage
         */
        @Name("Performance")
        PERFORMANCE,

        /**
         * Downtime, service interruptions, network issues
         */
        @Name("Availability")
        AVAILABILITY,

        /**
         * DNS issues, firewall blocks, routing problems, service availability
         */
        @Name("Connectivity")
        CONNECTIVITY,

        /**
         * Crashes, deadlocks, unhandled exceptions, memory leaks
         */
        @Name("Stability")
        STABILITY,

        /**
         * Bad configuration/variables, secrets, feature flags, misconfigured limits
         */
        @Name("Configuration")
        CONFIGURATION,

        /**
         * Missing metrics, logs, traces, poor visibility
         */
        @Name("Observability")
        OBSERVABILITY,

        /**
         * Corrupted data, duplicates, missing records
         */
        @Name("Data Integrity")
        DATA_INTEGRITY,

        /**
         * Recurring incidents, flaky behavior, intermittent service instability
         */
        @Name("Reliability")
        RELIABILITY,

        /**
         * Capacity pressure in compute/memory/queues/connections before hard failures
         */
        @Name("Capacity")
        CAPACITY,

        /**
         * Upstream/downstream or third-party dependency degradation impacting service behavior
         */
        @Name("Dependency")
        DEPENDENCY,

        /**
         * Circuit-breaker/fallback/retry pressure and other resilience-mechanism related issues
         */
        @Name("Resilience")
        RESILIENCE,

        /**
         * Sustained latency/SLO degradation observed at service level
         */
        @Name("Latency")
        LATENCY,

        /**
         * Throughput drops, processing slowdowns, queue/backlog growth
         */
        @Name("Throughput")
        THROUGHPUT
    }

    /**
     * A severity associated with the issue.
     */
    public enum Severity {

        /**
         * Notice level issue - informational only
         */
        @Name("Notice")
        NOTICE,

        /**
         * Low severity issue - minor impact
         */
        @Name("Low")
        LOW,

        /**
         * Medium severity issue - moderate impact
         */
        @Name("Medium")
        MEDIUM,

        /**
         * High severity issue - significant impact
         */
        @Name("High")
        HIGH,

        /**
         * Critical severity issue - severe impact
         */
        @Name("Critical")
        CRITICAL;

        /**
         * Returns the severity as a glyph for display purposes.
         *
         * @return a non-null instance
         */
        public String getGlyph() {
            return switch (this) {
                case NOTICE -> Glyph.WHITE_CIRCLE;
                case LOW -> Glyph.BLUE_CIRCLE;
                case MEDIUM -> Glyph.YELLOW_CIRCLE;
                case HIGH -> Glyph.ORANGE_CIRCLE;
                case CRITICAL -> Glyph.RED_CIRCLE;
            };
        }
    }
}
