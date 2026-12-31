package net.microfalx.argus.spring.actuator;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointAutoConfiguration;
import org.springframework.boot.actuate.endpoint.web.ExposableWebEndpoint;
import org.springframework.boot.actuate.endpoint.web.WebEndpointsSupplier;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ActuatorAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EndpointAutoConfiguration.class,
                    WebEndpointAutoConfiguration.class, ActuatorAutoConfiguration.class))
            .withPropertyValues("management.endpoints.web.exposure.include=*");

    /**
     * Runs actuator's endpoint discovery, which fails (like at application startup) when the operation
     * parameter names are not available - the module must be compiled with {@code -parameters}.
     */
    @Test
    void endpointsAreDiscovered() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            Map<String, ExposableWebEndpoint> endpoints = context.getBean(WebEndpointsSupplier.class).getEndpoints()
                    .stream().collect(Collectors.toMap(endpoint -> endpoint.getEndpointId().toString(), e -> e));
            assertThat(endpoints).containsKeys("issues", "alerts", "resource", "diagnostics", "healthevents", "workloads");
            assertThat(endpoints.get("issues").getOperations()).hasSize(4);
            assertThat(endpoints.get("alerts").getOperations()).hasSize(4);
            assertThat(endpoints.get("diagnostics").getOperations()).hasSize(2);
            assertThat(endpoints.get("healthevents").getOperations()).hasSize(1);
            assertThat(endpoints.get("workloads").getOperations()).hasSize(2);
            // issues and alerts have their own endpoints, they are not part of the health
            assertThat(context.getBeansOfType(HealthIndicator.class))
                    .containsOnlyKeys("healthHealthIndicator", "loggerHealthIndicator");
        });
    }

    @Test
    void uptimeInfoCanBeDisabled() {
        contextRunner.run(context -> assertThat(context).hasSingleBean(UptimeInfoContributor.class));
        contextRunner.withPropertyValues("management.info.uptime.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(UptimeInfoContributor.class));
    }
}
