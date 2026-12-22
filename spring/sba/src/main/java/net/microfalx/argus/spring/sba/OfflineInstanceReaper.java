package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.domain.entities.Instance;
import de.codecentric.boot.admin.server.services.InstanceRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Instant;

@Component
@Slf4j
public class OfflineInstanceReaper {

    private final HealthEventsProperties properties;
    private final InstanceRegistry instanceRegistry;

    public OfflineInstanceReaper(HealthEventsProperties properties, InstanceRegistry instanceRegistry) {
        this.properties = properties;
        this.instanceRegistry = instanceRegistry;
    }

    @Scheduled(fixedDelay = 60_000)
    public void purgeOfflineInstances() {
        Instant cutoff = Instant.now().minus(properties.getOfflineThreshold());
        instanceRegistry.getInstances()
                .filter(Instance::isRegistered)
                .filter(instance -> instance.getStatusInfo().isOffline())
                .filter(instance -> instance.getStatusTimestamp().isBefore(cutoff))
                .flatMap(this::unregister)
                .subscribe();
    }

    private Mono<Instance> unregister(Instance instance) {
        LOGGER.info("Unregistering instance {} which has been offline since {}", instance.getId(), instance.getStatusTimestamp());
        instanceRegistry.deregister(instance.getId());
        return Mono.just(instance);
    }
}