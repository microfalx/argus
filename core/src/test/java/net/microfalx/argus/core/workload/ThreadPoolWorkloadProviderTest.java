package net.microfalx.argus.core.workload;

import net.microfalx.argus.api.Workload;
import net.microfalx.threadpool.ThreadPool;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class ThreadPoolWorkloadProviderTest {

    @Test
    void getWorkloads() {
        ThreadPool threadPool = mock(ThreadPool.class);
        ThreadPool.Metrics metrics = mock(ThreadPool.Metrics.class);
        ThreadPool.Options options = mock(ThreadPool.Options.class);
        when(threadPool.getName()).thenReturn("Jobs");
        when(threadPool.getMetrics()).thenReturn(metrics);
        when(threadPool.getOptions()).thenReturn(options);
        when(metrics.getRunningTaskCount()).thenReturn(2);
        when(metrics.getPendingTaskCount()).thenReturn(3);
        when(metrics.getExecutedTaskCount()).thenReturn(10L);
        when(metrics.getFailedTaskCount()).thenReturn(4);
        when(options.getMaximumSize()).thenReturn(5);
        when(options.getQueueSize()).thenReturn(50);

        Workload workload = new ThreadPoolWorkloadProvider(threadPool).getWorkloads().iterator().next();
        assertEquals(Workload.Type.JOB, workload.getType());
        assertEquals(2, workload.getActive().orElseThrow());
        assertEquals(5, workload.getMaxActive().orElseThrow());
        assertEquals(3, workload.getQueued().orElseThrow());
        assertEquals(50, workload.getQueueCapacity().orElseThrow());
        assertEquals(6, workload.getCompleted().orElseThrow());
        assertEquals(4, workload.getFailed().orElseThrow());
    }
}
