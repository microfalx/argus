package net.microfalx.argus.core.workload;

import net.microfalx.argus.api.Workload;
import net.microfalx.argus.api.WorkloadProvider;
import net.microfalx.threadpool.ThreadPool;

import java.util.Collection;
import java.util.List;

import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.StringUtils.toIdentifier;

/**
 * Exposes the tasks executed by a {@link ThreadPool} as a workload.
 * <p>
 * Thread pools are not tracked by default, each one has to be registered with
 * {@link net.microfalx.argus.api.HealthService#register(WorkloadProvider)}.
 */
public class ThreadPoolWorkloadProvider implements WorkloadProvider {

    private final ThreadPool threadPool;
    private final String id;

    public ThreadPoolWorkloadProvider(ThreadPool threadPool) {
        requireNonNull(threadPool);
        this.threadPool = threadPool;
        this.id = toIdentifier("thread_pool_" + threadPool.getName());
    }

    @Override
    public Collection<Workload> getWorkloads() {
        ThreadPool.Metrics metrics = threadPool.getMetrics();
        ThreadPool.Options options = threadPool.getOptions();
        // the pool counts the failed tasks as executed too
        long failed = metrics.getFailedTaskCount();
        long completed = Math.max(0, metrics.getExecutedTaskCount() - failed);
        Workload workload = Workload.create(id, threadPool.getName(), Workload.Type.JOB)
                .withActive(metrics.getRunningTaskCount()).withQueued(metrics.getPendingTaskCount())
                .withQueueCapacity(options.getQueueSize())
                .withCompleted(completed).withFailed(failed);
        if (!options.isVirtual()) workload = workload.withMaxActive(options.getMaximumSize());
        return List.of(workload);
    }
}
