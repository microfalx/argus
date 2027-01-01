package net.microfalx.argus.report.fragment;

import lombok.Getter;
import lombok.ToString;
import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Workload;
import net.microfalx.argus.report.AbstractFragmentProvider;
import net.microfalx.argus.report.Fragment;
import net.microfalx.argus.report.Template;
import net.microfalx.lang.annotation.Provider;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;

import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static net.microfalx.lang.StringUtils.isNotEmpty;

@SuppressWarnings("unused")
@Provider
public class WorkloadProvider extends AbstractFragmentProvider {

    @Override
    public Fragment create() {
        return Fragment.builder("Workloads").template("workload")
                .icon("fa-solid fa-layer-group")
                .order(820)
                .build();
    }

    @Override
    public void update(Template template) {
        template.addVariable("workloads", getWorkloads(HealthService.getInstance()));
        template.addVariable("workloadWindow", Health.METRICS_WINDOW);
    }

    static List<WorkloadStatistics> getWorkloads(HealthService healthService) {
        return healthService.getWorkloads().stream()
                .map(workload -> new WorkloadStatistics(healthService, workload))
                .sorted(Comparator.comparing(WorkloadStatistics::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /**
     * The metrics of a {@link Workload}: now, over {@link Health#METRICS_WINDOW} (the average for the work in flight and
     * the number of units of work finished during the window) and since startup.
     * <p>
     * A metric which is not supported by the workload, or it was not sampled yet, is NULL.
     */
    @Getter
    @ToString
    public static class WorkloadStatistics {

        private final String id;
        private final String name;
        private final String description;
        private final Workload.Type type;
        private final boolean informational;

        private final Integer active;
        private final Integer maxActive;
        private final Integer waiting;
        private final Integer queued;
        private final Integer queueCapacity;

        private final Double averageActive;
        private final Double averageWaiting;
        private final Double averageQueued;
        private final Long recentCompleted;
        private final Long recentFailed;
        private final Long recentRejected;

        private final Long completed;
        private final Long failed;
        private final Long rejected;

        WorkloadStatistics(HealthService healthService, Workload workload) {
            this.id = workload.getId();
            this.name = workload.getName();
            this.description = workload.getDescription();
            this.type = workload.getType();
            this.informational = workload.isInformational();
            this.active = toValue(workload.getActive());
            this.maxActive = toValue(workload.getMaxActive());
            this.waiting = toValue(workload.getWaiting());
            this.queued = toValue(workload.getQueued());
            this.queueCapacity = toValue(workload.getQueueCapacity());
            this.averageActive = getAverage(healthService.getTrend(workload, Workload.Metric.ACTIVE));
            this.averageWaiting = getAverage(healthService.getTrend(workload, Workload.Metric.WAITING));
            this.averageQueued = getAverage(healthService.getTrend(workload, Workload.Metric.QUEUED));
            this.recentCompleted = getCount(healthService.getTrend(workload, Workload.Metric.COMPLETED));
            this.recentFailed = getCount(healthService.getTrend(workload, Workload.Metric.FAILED));
            this.recentRejected = getCount(healthService.getTrend(workload, Workload.Metric.REJECTED));
            this.completed = toValue(workload.getCompleted());
            this.failed = toValue(workload.getFailed());
            this.rejected = toValue(workload.getRejected());
        }

        public String getTooltip() {
            StringBuilder builder = new StringBuilder("Id: ").append(id);
            if (isNotEmpty(description)) builder.append("\nDescription: ").append(description);
            builder.append("\nChanges the health score: ").append(informational ? "No" : "Yes");
            return builder.toString();
        }

        private static Integer toValue(OptionalInt value) {
            return value.isPresent() ? value.getAsInt() : null;
        }

        private static Long toValue(OptionalLong value) {
            return value.isPresent() ? value.getAsLong() : null;
        }

        private static Double getAverage(TrendStatisticalSummary trend) {
            return trend.getN() > 0 ? trend.getMean() : null;
        }

        private static Long getCount(TrendStatisticalSummary trend) {
            return trend.getN() > 0 ? Math.round(trend.getSum()) : null;
        }
    }
}
