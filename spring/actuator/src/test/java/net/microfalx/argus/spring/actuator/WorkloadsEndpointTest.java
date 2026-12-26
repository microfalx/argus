package net.microfalx.argus.spring.actuator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Workload;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkloadsEndpointTest {

    @Test
    void workloadsAreListed() {
        WorkloadsEndpoint endpoint = createEndpoint();
        JsonNode workloads = new ObjectMapper().valueToTree(endpoint.getWorkloads());
        assertThat(workloads).hasSize(1);
        JsonNode workload = workloads.get(0);
        assertThat(workload.get("id").asText()).isEqualTo("tomcat_8080");
        assertThat(workload.get("name").asText()).isEqualTo("Tomcat 8080");
        assertThat(workload.get("type").asText()).isEqualTo("WEB");
        assertThat(workload.get("active").asInt()).isEqualTo(3);
        assertThat(workload.get("queued").asInt()).isZero();
        assertThat(workload.get("completed").asLong()).isEqualTo(5_000_000_000L);
        JsonNode last5m = workload.get("last5m");
        assertThat(last5m.get("active").asDouble()).isEqualTo(1.5);
        assertThat(last5m.get("completed").asLong()).isEqualTo(30);
        assertThat(last5m.has("rejected")).isFalse();
        // not supported, which is not the same as zero
        assertThat(workload.has("queueCapacity")).isFalse();
        assertThat(workload.has("rejected")).isFalse();
    }

    @Test
    void workloadIsReturnedById() {
        WorkloadsEndpoint endpoint = createEndpoint();
        assertThat(endpoint.getWorkload("tomcat_8080").getActive()).isEqualTo(3);
        assertThat(endpoint.getWorkload("other")).isNull();
    }

    @Test
    void failsWhenServiceIsUnavailable() {
        assertThatThrownBy(() -> new WorkloadsEndpoint(() -> null).getWorkloads()).isInstanceOf(IllegalStateException.class);
    }

    private WorkloadsEndpoint createEndpoint() {
        HealthService healthService = mock(HealthService.class);
        when(healthService.getWorkloads()).thenReturn(List.of(Workload.create("tomcat_8080", "Tomcat 8080", Workload.Type.WEB)
                .withActive(3).withQueued(0).withCompleted(5_000_000_000L)));
        when(healthService.getTrend(any(Workload.class), any(Workload.Metric.class))).thenReturn(createTrend());
        when(healthService.getTrend(any(Workload.class), eq(Workload.Metric.ACTIVE))).thenReturn(createTrend(1, 2));
        when(healthService.getTrend(any(Workload.class), eq(Workload.Metric.COMPLETED))).thenReturn(createTrend(10, 20));
        return new WorkloadsEndpoint(() -> healthService);
    }

    private static TrendStatisticalSummary createTrend(double... values) {
        TimeWindowStatisticalSummary trend = new TimeWindowStatisticalSummary();
        for (double value : values) {
            trend.add(value);
        }
        return trend;
    }
}
