package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.HealthService;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;

import java.util.Collection;
import java.util.function.Supplier;

/**
 * Exposes the workloads (web requests, jobs, messages), now and over the last 5 minutes, through Spring Boot Actuator.
 * <ul>
 *     <li>{@code GET /actuator/workloads} - lists all workloads</li>
 *     <li>{@code GET /actuator/workloads/{id}} - returns one workload</li>
 * </ul>
 */
@Endpoint(id = "workloads")
public class WorkloadsEndpoint {

    private final Supplier<HealthService> healthServiceSupplier;

    public WorkloadsEndpoint() {
        this(HealthService::getInstance);
    }

    WorkloadsEndpoint(Supplier<HealthService> healthServiceSupplier) {
        this.healthServiceSupplier = healthServiceSupplier;
    }

    @ReadOperation
    public Collection<WorkloadMetadata> getWorkloads() {
        HealthService healthService = getHealthService();
        return healthService.getWorkloads().stream()
                .map(workload -> WorkloadMetadata.of(healthService, workload)).toList();
    }

    @ReadOperation
    public WorkloadMetadata getWorkload(@Selector String id) {
        HealthService healthService = getHealthService();
        return healthService.getWorkloads().stream().filter(workload -> workload.getId().equals(id))
                .findFirst().map(workload -> WorkloadMetadata.of(healthService, workload)).orElse(null);
    }

    private HealthService getHealthService() {
        HealthService healthService;
        try {
            healthService = healthServiceSupplier.get();
        } catch (Exception e) {
            throw new IllegalStateException("Argus HealthService is unavailable", e);
        }
        if (healthService == null) throw new IllegalStateException("Argus HealthService is unavailable");
        return healthService;
    }
}
