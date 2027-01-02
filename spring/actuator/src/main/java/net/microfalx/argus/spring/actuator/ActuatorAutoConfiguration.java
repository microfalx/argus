package net.microfalx.argus.spring.actuator;

import org.springframework.boot.actuate.autoconfigure.endpoint.condition.ConditionalOnAvailableEndpoint;
import org.springframework.boot.actuate.autoconfigure.info.ConditionalOnEnabledInfoContributor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.handler.MappedInterceptor;

/**
 * Auto-configures Argus actuator integrations.
 */
@AutoConfiguration
public class ActuatorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(HealthHealthIndicator.class)
    @ConditionalOnEnabledHealthIndicator("health")
    public HealthHealthIndicator healthHealthIndicator() {
        return new HealthHealthIndicator();
    }

    @Bean
    @ConditionalOnMissingBean(LoggerHealthIndicator.class)
    @ConditionalOnEnabledHealthIndicator("logger")
    public LoggerHealthIndicator loggerHealthIndicator() {
        return new LoggerHealthIndicator();
    }

    @Bean
    @ConditionalOnMissingBean(UptimeInfoContributor.class)
    @ConditionalOnEnabledInfoContributor("uptime")
    public UptimeInfoContributor uptimeInfoContributor() {
        return new UptimeInfoContributor();
    }

    @Bean
    @ConditionalOnMissingBean(IssuesEndpoint.class)
    @ConditionalOnAvailableEndpoint(endpoint = IssuesEndpoint.class)
    public IssuesEndpoint issuesEndpoint() {
        return new IssuesEndpoint();
    }

    @Bean
    @ConditionalOnMissingBean(AlertsEndpoint.class)
    @ConditionalOnAvailableEndpoint(endpoint = AlertsEndpoint.class)
    public AlertsEndpoint alertsEndpoint() {
        return new AlertsEndpoint();
    }

    @Bean
    @ConditionalOnMissingBean(DiagnosticsEndpoint.class)
    @ConditionalOnAvailableEndpoint(endpoint = DiagnosticsEndpoint.class)
    public DiagnosticsEndpoint diagnosticsEndpoint() {
        return new DiagnosticsEndpoint();
    }

    @Bean
    @ConditionalOnMissingBean(ResourceEndpoint.class)
    @ConditionalOnAvailableEndpoint(endpoint = ResourceEndpoint.class)
    public ResourceEndpoint resourceEndpoint() {
        return new ResourceEndpoint();
    }

    @Bean
    @ConditionalOnMissingBean(HealthEventsEndpoint.class)
    @ConditionalOnAvailableEndpoint(endpoint = HealthEventsEndpoint.class)
    public HealthEventsEndpoint healthEventsEndpoint() {
        return new HealthEventsEndpoint();
    }

    @Bean
    @ConditionalOnMissingBean(WorkloadsEndpoint.class)
    @ConditionalOnAvailableEndpoint(endpoint = WorkloadsEndpoint.class)
    public WorkloadsEndpoint workloadsEndpoint() {
        return new WorkloadsEndpoint();
    }

    @Bean
    public MappedInterceptor actuatorRequestInterceptor() {
        return new MappedInterceptor(new String[]{"/actuator/**"}, new ActuatorRequestInterceptor());
    }

    /**
     * Separate from the endpoints, so the application can also use another JSON library.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(JsonMapperBuilderCustomizer.class)
    static class JsonConfiguration {

        @Bean
        JsonMapperBuilderCustomizer argusEnumNameCustomizer() {
            return builder -> builder.addModule(new EnumNameModule());
        }
    }
}

