package net.microfalx.argus.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorkloadTest {

    private final Workload workload = Workload.create("test", "Test", Workload.Type.JOB);

    @Test
    void metricsAreEmptyByDefault() {
        assertEquals("test", workload.getId());
        assertEquals("Test", workload.getName());
        assertTrue(workload.getActive().isEmpty());
        assertTrue(workload.getQueueCapacity().isEmpty());
        assertTrue(workload.getFailed().isEmpty());
        assertEquals(0, workload.getInFlight());
    }

    @Test
    void changesCreateNewInstances() {
        Workload updated = workload.withActive(3).withWaiting(2).withQueued(1).withCompleted(10);
        assertEquals(6, updated.getInFlight());
        assertEquals(10, updated.getCompleted().orElseThrow());
        assertTrue(workload.getActive().isEmpty());
    }

    @Test
    void negativeValuesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> workload.withActive(-1));
        assertThrows(IllegalArgumentException.class, () -> workload.withFailed(-1));
    }
}
