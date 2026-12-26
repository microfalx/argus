package net.microfalx.argus.core;

import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.Workload;
import org.junit.jupiter.api.Test;

import java.util.List;

import static net.microfalx.argus.api.Workload.Metric.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkloadTrackerTest {

    private static final Workload WORKLOAD = Workload.create("test", "Test", Workload.Type.WEB);

    private final WorkloadTracker tracker = new WorkloadTracker(Health.METRICS_WINDOW);

    @Test
    void gaugesAreAveraged() {
        update(WORKLOAD.withActive(1));
        update(WORKLOAD.withActive(4));
        assertEquals(2.5, tracker.getTrend(WORKLOAD, ACTIVE).getMean());
    }

    @Test
    void countersTrackTheChange() {
        // too large to be tracked as they are, with float precision
        long start = 5_000_000_000L;
        update(WORKLOAD.withCompleted(start));
        assertEquals(0, tracker.getTrend(WORKLOAD, COMPLETED).getSum());
        update(WORKLOAD.withCompleted(start + 3));
        update(WORKLOAD.withCompleted(start + 10));
        assertEquals(10, tracker.getTrend(WORKLOAD, COMPLETED).getSum());
    }

    @Test
    void oldSamplesAreDiscarded() {
        update(WORKLOAD.withCompleted(0));
        update(WORKLOAD.withCompleted(1000));
        // one sample every 30s, 10 samples in 5 minutes
        for (int i = 1; i <= 10; i++) {
            update(WORKLOAD.withCompleted(1000 + i));
        }
        assertEquals(10, tracker.getTrend(WORKLOAD, COMPLETED).getSum());
    }

    @Test
    void restartedWorkload() {
        update(WORKLOAD.withFailed(100));
        update(WORKLOAD.withFailed(105));
        update(WORKLOAD.withFailed(2));
        assertEquals(7, tracker.getTrend(WORKLOAD, FAILED).getSum());
    }

    @Test
    void withoutData() {
        assertEquals(0, tracker.getTrend(WORKLOAD, ACTIVE).getN());
        update(WORKLOAD.withActive(1));
        assertEquals(0, tracker.getTrend(WORKLOAD, REJECTED).getN());
        tracker.update(List.of());
        assertEquals(0, tracker.getTrend(WORKLOAD, ACTIVE).getN());
    }

    private void update(Workload workload) {
        tracker.update(List.of(workload));
    }
}
