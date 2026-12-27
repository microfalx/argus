package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.config.AdminServerAutoConfiguration;
import de.codecentric.boot.admin.server.config.AdminServerMarkerConfiguration;
import de.codecentric.boot.admin.server.config.AdminServerProperties;
import de.codecentric.boot.admin.server.config.SpringBootAdminServerEnabledCondition;
import de.codecentric.boot.admin.server.services.InstanceRegistry;
import de.codecentric.boot.admin.server.web.client.InstanceWebClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Map;

/**
 * Auto-configures the access to the health reports of the monitored instances, see {@link InstanceReportProxy}.
 */
@AutoConfiguration(before = AdminServerAutoConfiguration.class)
@Conditional(SpringBootAdminServerEnabledCondition.class)
@ConditionalOnBean(AdminServerMarkerConfiguration.Marker.class)
public class ReportAutoConfiguration {

    /**
     * A report is rendered before the instance starts to answer, which takes longer than an actuator endpoint.
     */
    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    @Bean
    @ConditionalOnMissingBean
    public InstanceReportProxy argusInstanceReportProxy(InstanceRegistry registry,
                                                        InstanceWebClient.Builder instanceWebClientBuilder,
                                                        AdminServerProperties properties) {
        // the timeouts are applied by SBA's own client, which reads them from this map
        Map<String, Duration> timeouts = properties.getMonitor().getTimeout();
        timeouts.putIfAbsent(InstanceReportProxy.TIMEOUT_ID, DEFAULT_TIMEOUT);
        return new InstanceReportProxy(registry, instanceWebClientBuilder.build(),
                timeouts.get(InstanceReportProxy.TIMEOUT_ID));
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class ServletConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public ServletReportController argusServletReportController(InstanceReportProxy proxy) {
            return new ServletReportController(proxy);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
    static class ReactiveConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public ReactiveReportController argusReactiveReportController(InstanceReportProxy proxy) {
            return new ReactiveReportController(proxy);
        }
    }
}
