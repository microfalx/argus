package net.microfalx.argus.report.fragment;

import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Workload;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkloadProviderTest {

    @Mock private HealthService healthService;

    @Test
    void placedAfterTasks() {
        assertThat(new WorkloadProvider().create().getOrder())
                .isGreaterThan(new TaskProvider().create().getOrder())
                .isLessThan(new DiagnosticsProvider().create().getOrder());
    }

    @Test
    void statistics() {
        Workload jobs = Workload.create("jobs", "Jobs", Workload.Type.JOB).withActive(3).withMaxActive(10)
                .withCompleted(100).withInformational(true);
        Workload web = Workload.create("web", "a web", Workload.Type.WEB);
        when(healthService.getWorkloads()).thenReturn(List.of(jobs, web));
        when(healthService.getTrend(any(Workload.class), any(Workload.Metric.class)))
                .thenAnswer(invocation -> {
                    Workload workload = invocation.getArgument(0);
                    Workload.Metric metric = invocation.getArgument(1);
                    return workload == jobs && workload.getValue(metric).isPresent() ? trend(2, 5) : trend();
                });

        List<WorkloadProvider.WorkloadStatistics> workloads = WorkloadProvider.getWorkloads(healthService);

        assertThat(workloads).extracting(WorkloadProvider.WorkloadStatistics::getName).containsExactly("a web", "Jobs");
        assertThat(workloads.get(0)).hasAllNullFieldsOrPropertiesExcept("id", "name", "type", "informational", "tooltip");
        WorkloadProvider.WorkloadStatistics statistics = workloads.get(1);
        assertThat(statistics.getActive()).isEqualTo(3);
        assertThat(statistics.getMaxActive()).isEqualTo(10);
        assertThat(statistics.getQueued()).isNull();
        assertThat(statistics.getAverageActive()).isEqualTo(3.5);
        assertThat(statistics.getAverageQueued()).isNull();
        assertThat(statistics.getRecentCompleted()).isEqualTo(7);
        assertThat(statistics.getCompleted()).isEqualTo(100);
        assertThat(statistics.getTooltip()).contains("Changes the health score: No");
    }

    private static TimeWindowStatisticalSummary trend(double... values) {
        TimeWindowStatisticalSummary trend = new TimeWindowStatisticalSummary(Health.METRICS_WINDOW);
        for (double value : values) trend.add(value);
        return trend;
    }
}
