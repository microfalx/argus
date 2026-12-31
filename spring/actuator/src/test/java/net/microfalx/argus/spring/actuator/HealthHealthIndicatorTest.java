package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.HealthSettings;
import net.microfalx.metrics.statistics.Trend;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HealthHealthIndicatorTest {

    @Test
    void healthIsMappedToUp() {
        Health health = new Health("service");
        health.update("General", "cpu", 8f);
        HealthService healthService = mock(HealthService.class);
        when(healthService.getHealth(Health.Type.INSTANCE)).thenReturn(health);

        HealthHealthIndicator indicator = new HealthHealthIndicator(() -> healthService);

        org.springframework.boot.health.contributor.Health result = indicator.health();

        assertThat(result.getStatus()).isEqualTo(Status.UP);
        assertThat(result.getDetails()).containsEntry("severity", "OK");
        assertThat(result.getDetails()).containsEntry("type", Health.Type.INSTANCE.name());
    }

    @Test
    void trendIsExposed() {
        TrendStatisticalSummary trend = mock(TrendStatisticalSummary.class);
        when(trend.getTrend()).thenReturn(Trend.WORSENING);
        Health health = new Health("service");
        health.update("General", "cpu", 8f);
        assertThat(HealthMetadata.of(health).getTrend()).isEqualTo(Trend.UNKNOWN);

        health.setTrend(trend);
        HealthService healthService = mock(HealthService.class);
        when(healthService.getHealth(Health.Type.INSTANCE)).thenReturn(health);
        when(healthService.getSettings()).thenReturn(new HealthSettings());
        assertThat(HealthMetadata.of(health).getTrend()).isEqualTo(Trend.WORSENING);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        try {
            assertThat(new HealthHealthIndicator(() -> healthService).health().getDetails())
                    .containsEntry("trend", "WORSENING");
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    void healthIsMappedToDownForCriticalIssues() {
        Health health = new Health("service");
        health.update("General", "cpu", 2f);
        HealthService healthService = mock(HealthService.class);
        when(healthService.getHealth(Health.Type.INSTANCE)).thenReturn(health);

        HealthHealthIndicator indicator = new HealthHealthIndicator(() -> healthService);

        org.springframework.boot.health.contributor.Health result = indicator.health();

        assertThat(result.getStatus()).isEqualTo(Status.DOWN);
        assertThat(result.getDetails()).containsEntry("severity", "HIGH");
    }

    @Test
    void healthDefaultsToUnknownWhenServiceUnavailable() {
        HealthHealthIndicator indicator = new HealthHealthIndicator(() -> null);

        org.springframework.boot.health.contributor.Health result = indicator.health();

        assertThat(result.getStatus()).isEqualTo(Status.UNKNOWN);
        assertThat(result.getDetails()).containsEntry("reason", "Argus HealthService is unavailable");
    }
}

