package net.microfalx.argus.spring.workload;

import net.microfalx.argus.api.Workload;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.util.thread.QueuedThreadPool;

/**
 * Extracts the usage of the thread pool used by Jetty.
 */
class JettyThreadUsage implements ThreadUsage {

    private final Server server;

    JettyThreadUsage(Server server) {
        this.server = server;
    }

    @Override
    public Workload update(Workload workload) {
        // with virtual threads, the requests are not executed by the threads of the pool
        if (!(server.getThreadPool() instanceof QueuedThreadPool pool) || pool.getVirtualThreadsExecutor() != null) {
            return workload;
        }
        // both exclude the threads leased by Jetty (acceptors, selectors); the capacity of the queue is not exposed
        return workload.withActive(Math.max(0, pool.getUtilizedThreads()))
                .withMaxActive(Math.max(0, pool.getMaxAvailableThreads()))
                .withQueued(Math.max(0, pool.getQueueSize()));
    }
}
