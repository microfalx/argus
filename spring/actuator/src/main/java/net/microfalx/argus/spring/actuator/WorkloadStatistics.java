package net.microfalx.argus.spring.actuator;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.ToString;
import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Workload;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;

/**
 * The statistics of a {@link Workload} over {@link Health#METRICS_WINDOW}: the average for the work in flight
 * and the number of units of work which finished during the window; the metrics without data are left out.
 */
@Getter
@ToString
@JsonInclude(JsonInclude.Include.NON_NULL)
public class WorkloadStatistics {

    private Double active;
    private Double waiting;
    private Double queued;
    private Long completed;
    private Long failed;
    private Long rejected;

    static WorkloadStatistics of(HealthService healthService, Workload workload) {
        WorkloadStatistics statistics = new WorkloadStatistics();
        statistics.active = getAverage(healthService.getTrend(workload, Workload.Metric.ACTIVE));
        statistics.waiting = getAverage(healthService.getTrend(workload, Workload.Metric.WAITING));
        statistics.queued = getAverage(healthService.getTrend(workload, Workload.Metric.QUEUED));
        statistics.completed = getCount(healthService.getTrend(workload, Workload.Metric.COMPLETED));
        statistics.failed = getCount(healthService.getTrend(workload, Workload.Metric.FAILED));
        statistics.rejected = getCount(healthService.getTrend(workload, Workload.Metric.REJECTED));
        return statistics;
    }

    private static Double getAverage(TrendStatisticalSummary trend) {
        return trend.getN() > 0 ? trend.getMean() : null;
    }

    private static Long getCount(TrendStatisticalSummary trend) {
        return trend.getN() > 0 ? Math.round(trend.getSum()) : null;
    }
}
