package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.config.AdminServerAutoConfiguration;
import de.codecentric.boot.admin.server.config.AdminServerMarkerConfiguration;
import de.codecentric.boot.admin.server.config.SpringBootAdminServerEnabledCondition;
import de.codecentric.boot.admin.server.domain.entities.InstanceRepository;
import de.codecentric.boot.admin.server.services.InfoUpdater;
import de.codecentric.boot.admin.server.web.client.InstanceWebClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * Auto-configures how the info of the monitored instances is collected, see {@link ArgusInfoUpdater}.
 * <p>
 * Runs before SBA's own auto-configuration, which registers its {@link InfoUpdater} only when missing.
 */
@AutoConfiguration(before = AdminServerAutoConfiguration.class)
@Conditional(SpringBootAdminServerEnabledCondition.class)
@ConditionalOnBean(AdminServerMarkerConfiguration.Marker.class)
public class InfoAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public InfoUpdater argusInfoUpdater(InstanceRepository repository, InstanceWebClient.Builder instanceWebClientBuilder) {
        return new ArgusInfoUpdater(repository, instanceWebClientBuilder.build());
    }
}
