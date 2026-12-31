package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.config.AdminServerAutoConfiguration;
import de.codecentric.boot.admin.server.config.AdminServerMarkerConfiguration;
import de.codecentric.boot.admin.server.config.SpringBootAdminServerEnabledCondition;
import de.codecentric.boot.admin.server.eventstore.InstanceEventStore;
import de.codecentric.boot.admin.server.services.HealthGroupsCache;
import de.codecentric.boot.admin.server.services.InstanceRegistry;
import de.codecentric.boot.admin.server.web.InstancesController;
import de.codecentric.boot.admin.server.web.client.InstanceWebClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Auto-configures the server side of the Argus Spring Boot Admin extension: the Argus health events of the
 * monitored instances are collected and shown in the Journal, next to the instance events.
 * <p>
 * Runs before SBA's own auto-configuration, so {@link ArgusInstancesController} takes the place of SBA's
 * {@link InstancesController} (which SBA registers only when missing).
 */
@AutoConfiguration(before = AdminServerAutoConfiguration.class)
@Conditional(SpringBootAdminServerEnabledCondition.class)
@ConditionalOnBean(AdminServerMarkerConfiguration.Marker.class)
@ConditionalOnProperty(prefix = HealthEventsProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(HealthEventsProperties.class)
public class SbaAutoConfiguration {

    @Bean(initMethod = "start", destroyMethod = "stop")
    @ConditionalOnMissingBean
    public HealthEventCollector argusHealthEventCollector(InstanceRegistry registry, InstanceEventStore eventStore,
                                                          InstanceWebClient.Builder instanceWebClientBuilder,
                                                          HealthEventsProperties properties) {
        return new HealthEventCollector(registry, eventStore, instanceWebClientBuilder.build(), properties);
    }

    @Bean
    @ConditionalOnMissingBean(InstancesController.class)
    public ArgusInstancesController argusInstancesController(InstanceRegistry registry, InstanceEventStore eventStore,
                                                             HealthGroupsCache healthGroupsCache, HealthEventCollector collector) {
        return new ArgusInstancesController(registry, eventStore, healthGroupsCache, collector);
    }
}
