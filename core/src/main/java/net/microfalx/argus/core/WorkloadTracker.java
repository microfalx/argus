package net.microfalx.argus.core;

import net.microfalx.argus.api.Workload;
import net.microfalx.metrics.statistics.Direction;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static net.microfalx.lang.ArgumentUtils.requireNonNull;

/**
 * Tracks the metrics of the workloads over a time window.
 * <p>
 * The cumulative counters are tracked by how much they changed between two samples, so the sum of the samples is the
 * number of units of work finished during the window.
 */
class WorkloadTracker {

    private final Duration window;
    private final Map<String, Tracked> workloads = new ConcurrentHashMap<>();

    WorkloadTracker(Duration window) {
        requireNonNull(window);
        this.window = window;
    }

    /**
     * Adds a sample for each workload; the workloads which are not present anymore are forgotten.
     *
     * @param current the current state of all the workloads
     */
    synchronized void update(Collection<Workload> current) {
        Set<String> ids = new HashSet<>();
        for (Workload workload : current) {
            ids.add(workload.getId());
            workloads.computeIfAbsent(workload.getId(), id -> new Tracked()).update(workload);
        }
        workloads.keySet().retainAll(ids);
    }

    /**
     * Returns the samples of a metric, empty if the workload is not tracked (yet) or it does not support the metric.
     */
    TrendStatisticalSummary getTrend(Workload workload, Workload.Metric metric) {
        Tracked tracked = workloads.get(workload.getId());
        TrendStatisticalSummary trend = tracked != null ? tracked.trends.get(metric) : null;
        return trend != null ? trend : createTrend(metric);
    }

    private TimeWindowStatisticalSummary createTrend(Workload.Metric metric) {
        return new TimeWindowStatisticalSummary(window).setDirection(metric == Workload.Metric.COMPLETED
                ? Direction.HIGHER_IS_BETTER : Direction.LOWER_IS_BETTER);
    }

    private class Tracked {

        private final Map<Workload.Metric, TimeWindowStatisticalSummary> trends = new ConcurrentHashMap<>();
        private final Map<Workload.Metric, Long> previousValues = new EnumMap<>(Workload.Metric.class);

        private void update(Workload workload) {
            for (Workload.Metric metric : Workload.Metric.values()) {
                OptionalLong value = workload.getValue(metric);
                if (value.isEmpty()) continue;
                long sample = metric.isCumulative() ? getChange(metric, value.getAsLong()) : value.getAsLong();
                trends.computeIfAbsent(metric, WorkloadTracker.this::createTrend).add(sample);
            }
        }

        private long getChange(Workload.Metric metric, long value) {
            Long previous = previousValues.put(metric, value);
            // it is not known when the work counted before the first sample was finished
            if (previous == null) return 0;
            // the counter went back, the source of the workload was restarted
            return value < previous ? value : value - previous;
        }
    }
}
