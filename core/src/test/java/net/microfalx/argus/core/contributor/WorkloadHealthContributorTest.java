package net.microfalx.argus.core.contributor;

import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.Workload;
import net.microfalx.metrics.Batch;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkloadHealthContributorTest {

    private static final Duration INTERVAL = Health.METRICS_WINDOW;
    private static final Workload WORKLOAD = Workload.create("test", "Test", Workload.Type.WEB);

    private final WorkloadHealthContributor contributor = new WorkloadHealthContributor();
    private Instant now = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void withoutWorkloads() {
        Health health = new Health();
        contributor.update(health, List.of(), now, INTERVAL);
        assertEquals(Health.MAX, health.getScore());
        assertTrue(health.getGroups().isEmpty());
    }

    @Test
    void fullPoolIsOnlyAWarning() {
        assertEquals(Health.WITH_ISSUES, update(WORKLOAD.withActive(200).withMaxActive(200).withQueued(0)).getScore());
    }

    @Test
    void unboundedQueue() {
        assertEquals(Health.MAX, update(WORKLOAD.withQueued(10)).getScore());
        now = now.plus(INTERVAL.multipliedBy(2));
        assertTrue(update(WORKLOAD.withQueued(1500)).getScore() < Health.ERROR);
    }

    @Test
    void boundedQueue() {
        assertTrue(update(WORKLOAD.withQueued(95).withQueueCapacity(100)).getScore() < Health.ERROR);
    }

    @Test
    void gaugesAreAveraged() {
        update(WORKLOAD.withQueued(0).withQueueCapacity(100));
        now = now.plusSeconds(30);
        // the average is 50%, the warning threshold
        assertEquals(Health.WARNING, update(WORKLOAD.withQueued(100).withQueueCapacity(100)).getScore());
    }

    @Test
    void failureRateUsesOnlyTheInterval() {
        update(WORKLOAD.withCompleted(1000).withFailed(1000));
        now = now.plusSeconds(30);
        assertEquals(Health.MAX, update(WORKLOAD.withCompleted(1100).withFailed(1000)).getScore());
        now = now.plusSeconds(30);
        assertTrue(update(WORKLOAD.withCompleted(1100).withFailed(1100)).getScore() < Health.ERROR);
    }

    @Test
    void failureRateNeedsEnoughWork() {
        update(WORKLOAD.withCompleted(0).withFailed(0));
        now = now.plusSeconds(30);
        assertEquals(Health.MAX, update(WORKLOAD.withCompleted(0).withFailed(5)).getScore());
    }

    @Test
    void restartedWorkload() {
        update(WORKLOAD.withCompleted(1000).withFailed(500));
        now = now.plusSeconds(30);
        assertEquals(Health.MAX, update(WORKLOAD.withCompleted(10).withFailed(0)).getScore());
    }

    @Test
    void informationalWorkloadDoesNotChangeTheScore() {
        Health health = update(WORKLOAD.withQueued(100).withQueueCapacity(100).withInformational(true));
        assertEquals(Health.MAX, health.getScore());
        assertEquals(1, health.getGroup("Workloads").getGroup("Test").getItems().size());
        assertTrue(health.getReport().contains("Queue Usage"));
    }

    @Test
    void metrics() {
        Batch batch = Batch.create(0);
        contributor.update(batch, List.of(WORKLOAD.withActive(1).withFailed(2)));
        assertEquals(2, batch.size());
    }

    private Health update(Workload workload) {
        Health health = new Health();
        contributor.update(health, List.of(workload), now, INTERVAL);
        return health;
    }
}
