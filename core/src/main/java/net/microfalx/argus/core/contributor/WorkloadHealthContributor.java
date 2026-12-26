package net.microfalx.argus.core.contributor;

import net.microfalx.argus.api.*;
import net.microfalx.lang.annotation.Order;
import net.microfalx.lang.annotation.Provider;
import net.microfalx.lang.annotation.Tag;
import net.microfalx.metrics.Batch;
import net.microfalx.metrics.Metric;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tracks the saturation, the queue and the failure rate of each {@link Workload}, calculated over the
 * {@link HealthSettings#getHealthInterval() health interval}.
 */
@SuppressWarnings("FieldMayBeFinal")
@Provider
@Order(20)
@Tag("workload")
public class WorkloadHealthContributor extends AbstractHealthContributor {

    private final static String GROUP = "Workloads";

    /**
     * The minimum number of units of work finished during the interval required to score the failure rate; with
     * fewer, a single failure would be enough to report the service as faulty.
     */
    static final int MINIMUM_FINISHED = 20;

    private final Map<String, Deque<Sample>> samples = new HashMap<>();

    @Override
    public String getName() {
        return GROUP;
    }

    @Override
    public boolean supports(Resource.Type type) {
        return type == Resource.Type.SERVICE;
    }

    @Override
    public void update(Health health) {
        HealthService healthService = HealthService.getInstance();
        update(health, healthService.getWorkloads(), Instant.now(), healthService.getSettings().getHealthInterval());
    }

    @Override
    public void update(Batch batch) {
        update(batch, HealthService.getInstance().getWorkloads());
    }

    @Override
    public Collection<Thresholds> getThresholds() {
        return List.of(ACTIVE, QUEUE_USAGE, QUEUED, FAILURES);
    }

    void update(Health health, Collection<Workload> workloads, Instant now, Duration interval) {
        synchronized (lock) {
            samples.keySet().retainAll(workloads.stream().map(Workload::getId).collect(Collectors.toSet()));
            if (workloads.isEmpty()) return;
            Health.Group group = health.getGroup(GROUP);
            for (Workload workload : workloads) {
                Deque<Sample> history = updateHistory(workload, now, interval);
                Health.Group workloadGroup = group.getGroup(workload.getName());
                updateActive(workloadGroup, workload, history);
                updateQueued(workloadGroup, workload, history);
                updateFailures(workloadGroup, workload, history);
            }
        }
    }

    void update(Batch batch, Collection<Workload> workloads) {
        for (Workload workload : workloads) {
            workload.getActive().ifPresent(value -> add(batch, workload, "active", value));
            workload.getWaiting().ifPresent(value -> add(batch, workload, "waiting", value));
            workload.getQueued().ifPresent(value -> add(batch, workload, "queued", value));
            workload.getCompleted().ifPresent(value -> add(batch, workload, "completed", value));
            workload.getFailed().ifPresent(value -> add(batch, workload, "failed", value));
            workload.getRejected().ifPresent(value -> add(batch, workload, "rejected", value));
        }
    }

    private Deque<Sample> updateHistory(Workload workload, Instant now, Duration interval) {
        Deque<Sample> history = samples.computeIfAbsent(workload.getId(), id -> new ArrayDeque<>());
        // the counters went back, the source of the workload was restarted
        if (!history.isEmpty() && isReset(history.getLast().workload(), workload)) history.clear();
        history.addLast(new Sample(now, workload));
        Instant start = now.minus(interval);
        while (history.size() > 1 && history.getFirst().timestamp().isBefore(start)) history.removeFirst();
        return history;
    }

    private void updateActive(Health.Group group, Workload workload, Deque<Sample> history) {
        int maximum = workload.getMaxActive().orElse(0);
        if (workload.getActive().isEmpty() || maximum == 0) return;
        Health.Item item = Health.Item.create(ACTIVE, getAverage(history, Workload::getActive), maximum, Unit.COUNTER);
        // using all the available capacity is not an error, as long as the work does not have to wait
        update(group, workload, item.withMinimumScore(Health.WITH_ISSUES));
    }

    private void updateQueued(Health.Group group, Workload workload, Deque<Sample> history) {
        if (workload.getQueued().isEmpty()) return;
        float average = getAverage(history, Workload::getQueued);
        int capacity = workload.getQueueCapacity().orElse(0);
        update(group, workload, capacity > 0 ? Health.Item.create(QUEUE_USAGE, average, capacity, Unit.COUNTER)
                : asCounterItem(QUEUED, Math.round(average)));
    }

    private void updateFailures(Health.Group group, Workload workload, Deque<Sample> history) {
        if (workload.getFailed().isEmpty() && workload.getRejected().isEmpty()) return;
        // without the successful ones, there is nothing to compare the failures with
        if (workload.getCompleted().isEmpty()) return;
        Workload first = history.getFirst().workload();
        long failures = getFailures(workload) - getFailures(first);
        long finished = failures + workload.getCompleted().orElse(0) - first.getCompleted().orElse(0);
        if (finished < MINIMUM_FINISHED) return;
        update(group, workload, Health.Item.create(FAILURES, failures, finished, Unit.COUNTER));
    }

    private void update(Health.Group group, Workload workload, Health.Item item) {
        if (workload.isInformational()) {
            // an item without a score is displayed, but ignored when the score is calculated
            item = Health.Item.create(item.getName(), Health.NA).withDescription(item.getDescription());
        }
        group.update(item);
    }

    private static float getAverage(Deque<Sample> history, Function<Workload, OptionalInt> metric) {
        return (float) history.stream().map(sample -> metric.apply(sample.workload()))
                .filter(OptionalInt::isPresent).mapToInt(OptionalInt::getAsInt).average().orElse(0);
    }

    private static long getFailures(Workload workload) {
        return workload.getFailed().orElse(0) + workload.getRejected().orElse(0);
    }

    private static boolean isReset(Workload previous, Workload current) {
        return current.getCompleted().orElse(0) < previous.getCompleted().orElse(0)
                || current.getFailed().orElse(0) < previous.getFailed().orElse(0)
                || current.getRejected().orElse(0) < previous.getRejected().orElse(0);
    }

    private static void add(Batch batch, Workload workload, String name, float value) {
        batch.add(Metric.get("workload." + workload.getId() + "." + name).withGroup("Workload")
                .withDisplayName(workload.getName() + " " + name), value);
    }

    private record Sample(Instant timestamp, Workload workload) {
    }

    private static volatile Thresholds ACTIVE = Thresholds.create("Active", 85f, 95f, Unit.PERCENT).withId("workload.active").withGroup(GROUP);
    private static volatile Thresholds QUEUE_USAGE = Thresholds.create("Queue Usage", 50f, 90f, Unit.PERCENT).withId("workload.queue.usage").withGroup(GROUP);
    private static volatile Thresholds QUEUED = Thresholds.create("Queued", 100f, 1000f, Unit.COUNTER).withId("workload.queued").withGroup(GROUP);
    private static volatile Thresholds FAILURES = Thresholds.create("Failures", 5f, 20f, Unit.PERCENT).withId("workload.failures").withGroup(GROUP);
}
