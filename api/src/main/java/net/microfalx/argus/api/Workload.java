package net.microfalx.argus.api;

import lombok.Getter;
import lombok.ToString;
import net.microfalx.lang.NamedIdentityAware;

import java.io.Serial;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.ArgumentUtils.requireNotEmpty;

/**
 * An immutable snapshot of the work performed by a service: web requests, jobs, messages, etc.
 * <p>
 * The units of work in flight are tracked by three gauges, and each unit is counted by only one of them:
 * <ul>
 *     <li>{@link #getActive() active}: being processed</li>
 *     <li>{@link #getWaiting() waiting}: started, but waiting for something else to continue</li>
 *     <li>{@link #getQueued() queued}: not started, there is no room to process it</li>
 * </ul>
 * The {@code completed}, {@code failed} and {@code rejected} counters are cumulative, and each finished unit of
 * work is counted by only one of them.
 * <p>
 * A metric which is not supported by the source of the workload (or a limit which does not exist) is empty.
 *
 * @see WorkloadProvider
 */
@ToString(callSuper = true)
public final class Workload extends NamedIdentityAware<String> {

    @Serial private static final long serialVersionUID = 4821097735120664183L;

    /**
     * The type of work.
     */
    @Getter private final Type type;

    /**
     * Indicates whether the workload is only displayed, without changing the health score of the service.
     */
    @Getter private boolean informational;

    private Integer active;
    private Integer maxActive;
    private Integer waiting;
    private Integer queued;
    private Integer queueCapacity;
    private Long completed;
    private Long failed;
    private Long rejected;

    /**
     * Creates a workload without any metrics.
     *
     * @param id   the identifier, stable between snapshots
     * @param name the name
     * @param type the type
     * @return a non-null instance
     */
    public static Workload create(String id, String name, Type type) {
        return new Workload(id, name, type);
    }

    private Workload(String id, String name, Type type) {
        requireNotEmpty(name);
        requireNonNull(type);
        setId(id);
        setName(name);
        this.type = type;
    }

    /**
     * Returns the number of units of work being processed.
     */
    public OptionalInt getActive() {
        return toOptional(active);
    }

    /**
     * Returns the maximum number of units of work which can be processed at the same time.
     */
    public OptionalInt getMaxActive() {
        return toOptional(maxActive);
    }

    /**
     * Returns the number of units of work which started, but wait for something else to continue.
     */
    public OptionalInt getWaiting() {
        return toOptional(waiting);
    }

    /**
     * Returns the number of units of work which did not start, since there is no room to process them.
     */
    public OptionalInt getQueued() {
        return toOptional(queued);
    }

    /**
     * Returns the maximum number of units of work which can be queued, empty if the queue is unbounded.
     */
    public OptionalInt getQueueCapacity() {
        return toOptional(queueCapacity);
    }

    /**
     * Returns the number of units of work completed successfully since the workload was created.
     */
    public OptionalLong getCompleted() {
        return toOptional(completed);
    }

    /**
     * Returns the number of units of work which failed since the workload was created.
     */
    public OptionalLong getFailed() {
        return toOptional(failed);
    }

    /**
     * Returns the number of units of work refused since the workload was created.
     */
    public OptionalLong getRejected() {
        return toOptional(rejected);
    }

    /**
     * Returns the value of a metric.
     *
     * @param metric the metric
     * @return the value, empty if the metric is not supported
     */
    public OptionalLong getValue(Metric metric) {
        requireNonNull(metric);
        Number value = switch (metric) {
            case ACTIVE -> active;
            case WAITING -> waiting;
            case QUEUED -> queued;
            case COMPLETED -> completed;
            case FAILED -> failed;
            case REJECTED -> rejected;
        };
        return value != null ? OptionalLong.of(value.longValue()) : OptionalLong.empty();
    }

    /**
     * Returns the number of units of work accepted, but not finished: active, waiting and queued.
     *
     * @return a positive integer
     */
    public int getInFlight() {
        return getActive().orElse(0) + getWaiting().orElse(0) + getQueued().orElse(0);
    }

    public Workload withActive(int active) {
        Workload copy = (Workload) copy();
        copy.active = requirePositive(active, "active");
        return copy;
    }

    public Workload withMaxActive(int maxActive) {
        Workload copy = (Workload) copy();
        copy.maxActive = requirePositive(maxActive, "maxActive");
        return copy;
    }

    public Workload withWaiting(int waiting) {
        Workload copy = (Workload) copy();
        copy.waiting = requirePositive(waiting, "waiting");
        return copy;
    }

    public Workload withQueued(int queued) {
        Workload copy = (Workload) copy();
        copy.queued = requirePositive(queued, "queued");
        return copy;
    }

    public Workload withQueueCapacity(int queueCapacity) {
        Workload copy = (Workload) copy();
        copy.queueCapacity = requirePositive(queueCapacity, "queueCapacity");
        return copy;
    }

    public Workload withCompleted(long completed) {
        Workload copy = (Workload) copy();
        copy.completed = requirePositive(completed, "completed");
        return copy;
    }

    public Workload withFailed(long failed) {
        Workload copy = (Workload) copy();
        copy.failed = requirePositive(failed, "failed");
        return copy;
    }

    public Workload withRejected(long rejected) {
        Workload copy = (Workload) copy();
        copy.rejected = requirePositive(rejected, "rejected");
        return copy;
    }

    /**
     * Changes whether the workload is only displayed, without changing the health score of the service.
     *
     * @param informational {@code true} to exclude the workload from the score, {@code false} otherwise
     * @return a new instance
     */
    public Workload withInformational(boolean informational) {
        Workload copy = (Workload) copy();
        copy.informational = informational;
        return copy;
    }

    @Override
    public Workload withDescription(String description) {
        return (Workload) super.withDescription(description);
    }

    private static <N extends Number> N requirePositive(N value, String name) {
        if (value.longValue() < 0) {
            throw new IllegalArgumentException("The value of '" + name + "' cannot be negative: " + value);
        }
        return value;
    }

    private static OptionalInt toOptional(Integer value) {
        return value != null ? OptionalInt.of(value) : OptionalInt.empty();
    }

    private static OptionalLong toOptional(Long value) {
        return value != null ? OptionalLong.of(value) : OptionalLong.empty();
    }

    /**
     * An enum which provides the metrics which change while the work is performed.
     */
    @Getter
    public enum Metric {

        ACTIVE(false),
        WAITING(false),
        QUEUED(false),
        COMPLETED(true),
        FAILED(true),
        REJECTED(true);

        /**
         * Indicates whether the metric is a counter which only grows, instead of a gauge.
         */
        private final boolean cumulative;

        Metric(boolean cumulative) {
            this.cumulative = cumulative;
        }
    }

    /**
     * An enum which provides the type of work.
     */
    public enum Type {

        /**
         * Requests served by a web container.
         */
        WEB,

        /**
         * Jobs (tasks) executed in background.
         */
        JOB,

        /**
         * Messages consumed from a broker.
         */
        MESSAGING,

        /**
         * Any other type of work.
         */
        OTHER
    }
}
