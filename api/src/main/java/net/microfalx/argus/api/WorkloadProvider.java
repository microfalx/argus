package net.microfalx.argus.api;

import java.util.Collection;

/**
 * Provides the workloads (web container, job queue, message consumer, etc) of a service.
 * <p>
 * Providers are discovered from class path or registered with {@link HealthService#register(WorkloadProvider)}.
 */
@FunctionalInterface
public interface WorkloadProvider {

    /**
     * Returns a snapshot of the current state of each workload.
     * <p>
     * The method is called periodically, and it should return quickly. A workload must keep the same
     * identifier between calls.
     *
     * @return a non-null collection, empty if there are no workloads
     */
    Collection<Workload> getWorkloads();
}
