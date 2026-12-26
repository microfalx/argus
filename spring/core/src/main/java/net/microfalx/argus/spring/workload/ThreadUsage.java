package net.microfalx.argus.spring.workload;

import net.microfalx.argus.api.Workload;

/**
 * Updates a workload with the usage of the threads which process the requests of a web container.
 */
@FunctionalInterface
interface ThreadUsage {

    /**
     * Used when the container does not have a (known) thread pool, like when it uses virtual threads: there are
     * no limits and requests are never queued by the container.
     */
    ThreadUsage NONE = workload -> workload;

    /**
     * Updates the active and queued metrics (and their limits).
     *
     * @param workload the workload
     * @return the updated workload
     */
    Workload update(Workload workload);
}
