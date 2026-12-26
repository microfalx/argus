package net.microfalx.argus.spring.workload;

import net.microfalx.argus.api.Workload;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.threads.ThreadPoolExecutor;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executor;

/**
 * Extracts the usage of the thread pools used by Tomcat connectors (which can share the same pool).
 */
class TomcatThreadUsage implements ThreadUsage {

    private final Tomcat tomcat;

    TomcatThreadUsage(Tomcat tomcat) {
        this.tomcat = tomcat;
    }

    @Override
    public Workload update(Workload workload) {
        Set<Executor> executors = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Connector connector : tomcat.getService().findConnectors()) {
            Executor executor = connector.getProtocolHandler().getExecutor();
            if (executor != null) executors.add(executor);
        }
        int active = 0, maxActive = 0, queued = 0;
        long capacity = 0;
        for (Executor executor : executors) {
            BlockingQueue<Runnable> queue;
            if (executor instanceof ThreadPoolExecutor pool) {
                active += pool.getActiveCount();
                maxActive += pool.getMaximumPoolSize();
                queue = pool.getQueue();
            } else if (executor instanceof java.util.concurrent.ThreadPoolExecutor pool) {
                active += pool.getActiveCount();
                maxActive += pool.getMaximumPoolSize();
                queue = pool.getQueue();
            } else {
                // virtual threads or a custom executor
                return workload;
            }
            int size = queue.size();
            queued += size;
            capacity += (long) size + queue.remainingCapacity();
        }
        if (maxActive == 0) return workload;
        workload = workload.withActive(active).withMaxActive(maxActive).withQueued(queued);
        // the queue is unbounded by default; the size and the remaining capacity are not read atomically
        return capacity < Integer.MAX_VALUE / 2 ? workload.withQueueCapacity((int) capacity) : workload;
    }
}
