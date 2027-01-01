package net.microfalx.argus.core;

import net.microfalx.argus.api.*;
import net.microfalx.jvm.ServerMetrics;
import net.microfalx.jvm.VirtualMachineMetrics;
import net.microfalx.jvm.model.Server;
import net.microfalx.jvm.model.VirtualMachine;
import net.microfalx.metrics.Metric;
import net.microfalx.metrics.statistics.Direction;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.Trend;
import net.microfalx.threadpool.ThreadPool;
import net.microfalx.threadpool.Trigger;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class HealthServiceImplTest {

    @Mock
    private ThreadPool threadPool;

    private HealthServiceImpl healthService;

    @BeforeEach
    void setup() {
        healthService = new HealthServiceImpl();
        healthService.setThreadPool(threadPool);
        healthService.initialize();
        healthService.setMemory(true);
        healthService.start();

        scrape();
    }

    @Test
    void getInstance() {
        HealthService instance = HealthService.getInstance();
        assertNotNull(instance);
    }

    @Test
    void getStore() {
        HealthService instance = HealthService.getInstance();
        assertNotNull(instance.getStore());
    }

    @Test
    void checkRegisteredTasks() {
        verify(threadPool, times(7)).schedule(any(Runnable.class), any(Trigger.class));
    }

    @Test
    void startSchedulesMaintenanceAndScrapeTasksOnThreadPool() {
        RecordingContributor contributor = new RecordingContributor();
        healthService.register(contributor);

        healthService.maintenance();
        healthService.updateHealth();

        assertEquals(1, contributor.updateStatsCount.get());
        assertEquals(1, contributor.updateCount.get());
    }

    @Test
    void maintenanceInvokesUpdateStatsForAllContributors() {
        RecordingContributor first = new RecordingContributor();
        RecordingContributor second = new RecordingContributor();
        healthService.register(first);
        healthService.register(second);

        healthService.maintenance();

        assertEquals(1, first.updateStatsCount.get());
        assertEquals(1, second.updateStatsCount.get());
        assertEquals(0, first.updateCount.get());
        assertEquals(0, second.updateCount.get());
    }

    @Test
    void scrapeInvokesContributorsAndUpdatesHealth() {
        RecordingContributor contributor = new RecordingContributor();
        healthService.register(contributor);

        healthService.updateHealth();

        assertEquals(1, contributor.updateCount.get());
        assertTrue(healthService.getHealth(Resource.Type.SERVICE)
                .getGroup("Test Group").getItems().stream()
                .anyMatch(item -> "Test Item".equals(item.getName())));
    }

    @Test
    void scrapeInvokesContributorsAndUpdatesMetrics() {
        RecordingContributor contributor = new RecordingContributor();
        healthService.register(contributor);

        healthService.updateMetrics();

        assertEquals(2, healthService.getStore().getMetrics().size());
        assertEquals(1, healthService.getStore().get(Metric.get("jvm.score")).getCount());
        assertEquals(1, healthService.getStore().get(Metric.get("server.score")).getCount());
    }

    @Test
    void recordEventsOnAreaChanges() {
        Resource.Type type = Resource.Type.OTHER;
        // the state might be restored from a previous run, start from a known (healthy) state
        recordEvent(type, 9);
        recordEvent(type, 9);
        int initial = healthService.getEvents(type).size();

        recordEvent(type, 5);
        assertEquals(initial, healthService.getEvents(type).size(), "a single calculation is not confirmed");
        recordEvent(type, 9);
        recordEvent(type, 5);
        assertEquals(initial, healthService.getEvents(type).size(), "flapping is not recorded");
        recordEvent(type, 5);
        recordEvent(type, 5);
        recordEvent(type, 2);
        recordEvent(type, 2);
        recordEvent(type, 9);
        recordEvent(type, 9);

        assertEquals(initial + 3, healthService.getEvents(type).size());
        Health.Event impacted = findEvent(type, Health.Area.HEALTHY, Health.Area.IMPACTED);
        Health.Event faulty = findEvent(type, Health.Area.IMPACTED, Health.Area.FAULTY);
        Health.Event healthy = findEvent(type, Health.Area.FAULTY, Health.Area.HEALTHY);
        assertEquals(Health.Event.Kind.DEGRADATION, impacted.getKind());
        assertTrue(impacted.isEpisodeStart());
        assertEquals(Health.Event.Kind.DEGRADATION, faulty.getKind());
        assertEquals(impacted.getEpisodeId(), faulty.getEpisodeId());
        assertEquals(Health.Event.Kind.RECOVERY, healthy.getKind());
        assertEquals(impacted.getEpisodeId(), healthy.getEpisodeId());
        assertTrue(healthy.isEpisodeEnd());
    }

    private Health.Event findEvent(Resource.Type type, Health.Area from, Health.Area to) {
        // the most recent one, a previous run might have left similar events
        return healthService.getEvents(type).stream()
                .filter(event -> event.getFrom() == from && event.getTo() == to)
                .max(java.util.Comparator.comparing(Health.Event::getCreatedAt)).orElseThrow();
    }

    private void recordEvent(Resource.Type type, float score) {
        Health health = new Health(type.name().toLowerCase());
        health.update("Test Group", "Test Item", score);
        healthService.recordEvent(type, health);
    }

    @Test
    void scrapeAndReport() {
        update();
        String report = healthService.getHealth(Resource.Type.SERVICE).getReport();
        Assertions.assertThat(report).contains("Total:")
                .contains("JVM").contains("Memory")
                .contains("Eden:").contains("Metaspace:")
                .contains("GC")
                .contains("Other");
    }

    @Test
    void cleanupResourcesKeepsFreshResources() {
        update();
        assertEquals(0, healthService.cleanupResources(LocalDateTime.now()));
        assertEquals(2, healthService.getResources().size());
    }

    @Test
    void cleanupResourcesRemovesStaleResources() {
        update();
        LocalDateTime later = LocalDateTime.now().plus(HealthServiceImpl.RESOURCE_RETENTION).plusMinutes(1);
        assertEquals(2, healthService.cleanupResources(later));
        assertEquals(0, healthService.getResources().size());
        // the next collection stores the resources of this process again
        update();
        assertEquals(2, healthService.getResources().size());
    }

    @Test
    void scrapeAndGetResources() {
        update();
        assertEquals(2, healthService.getResources().size());
        Collection<Resource> resources = healthService.getResources(Resource.Type.SERVICE);
        assertEquals(1, resources.size());
        Resource resource = resources.iterator().next();
        assertNotNull(resource.getId());
        assertNotNull(resource.getName());
        assertEquals(Resource.Type.SERVICE, resource.getType());

        resources = healthService.getResources(Resource.Type.SERVER);
        assertEquals(1, resources.size());
        resource = resources.iterator().next();
        assertNotNull(resource.getId());
        assertEquals(Resource.Type.SERVER, resource.getType());
    }

    @Test
    void notifyListenersOnRedZoneTransitions() {
        ScoreContributor contributor = new ScoreContributor();
        RecordingListener listener = new RecordingListener();
        healthService.register(contributor);
        healthService.register(listener);
        assertTrue(healthService.getListeners().contains(listener));

        // enters the red zone, reported once
        contributor.score = 2f;
        updateAndNotify();
        updateAndNotify();
        assertEquals(1, listener.unhealthy.size());
        assertEquals(Resource.Type.SERVICE, listener.unhealthy.get(0).getType());
        assertEquals(0, listener.healthy.size());

        // between thresholds, still in the red zone
        contributor.score = 5f;
        updateAndNotify();
        assertEquals(1, listener.unhealthy.size());
        assertEquals(0, listener.healthy.size());

        // back to normal, reported once
        contributor.score = 9f;
        updateAndNotify();
        updateAndNotify();
        assertEquals(1, listener.unhealthy.size());
        assertEquals(1, listener.healthy.size());
        assertEquals(Resource.Type.SERVICE, listener.healthy.get(0).getType());

        healthService.unregister(listener);
        assertFalse(healthService.getListeners().contains(listener));
    }

    @Test
    void collectWorkloads() {
        Workload workload = Workload.create("first", "First", Workload.Type.JOB).withActive(1);
        WorkloadProvider provider = () -> List.of(workload);
        WorkloadProvider duplicate = () -> List.of(workload.withActive(2));
        WorkloadProvider failing = () -> {
            throw new IllegalStateException("Expected");
        };
        healthService.register(failing);
        healthService.register(provider);
        healthService.register(duplicate);
        assertEquals(1, healthService.getWorkloads().size());
        assertEquals(1, healthService.getWorkloads().iterator().next().getActive().orElseThrow());

        healthService.unregister(provider);
        healthService.unregister(duplicate);
        assertTrue(healthService.getWorkloads().isEmpty());
    }

    @Test
    void workloadTrends() {
        Workload workload = Workload.create("trend", "Trend", Workload.Type.JOB);
        AtomicInteger completed = new AtomicInteger(100);
        healthService.register((WorkloadProvider) () -> List.of(workload.withActive(2).withCompleted(completed.get())));
        healthService.updateWorkloads();
        completed.set(105);
        healthService.updateWorkloads();

        assertEquals(105, healthService.getWorkloads().iterator().next().getCompleted().orElseThrow());
        assertEquals(5, healthService.getTrend(workload, Workload.Metric.COMPLETED).getSum());
        assertEquals(2, healthService.getTrend(workload, Workload.Metric.ACTIVE).getMean());
    }

    @Test
    void serviceTrends() {
        TimeWindowStatisticalSummary memory = (TimeWindowStatisticalSummary) healthService.getTrend(healthService,
                net.microfalx.service.api.Service.Metric.MEMORY_USAGE);
        for (int i = 1; i <= 5; i++) {
            memory.add(i * 1000);
        }
        assertTrue(memory.getTrend().isWorsening());
        assertEquals(Direction.LOWER_IS_BETTER, healthService.getTrend(healthService,
                net.microfalx.service.api.Service.Metric.FAILURE).getDirection());
        assertEquals(Direction.HIGHER_IS_BETTER, healthService.getTrend(healthService,
                net.microfalx.service.api.Service.Metric.SUCCESS).getDirection());
    }

    @Test
    void serviceResourceHasMemoryTrends() {
        update();
        VirtualMachine virtualMachine = (VirtualMachine) healthService.getResource(Resource.Type.SERVICE).getData();
        assertNotEquals(Trend.UNKNOWN, virtualMachine.getEdenMemoryPool().getUsedTrend());
        assertNotEquals(Trend.UNKNOWN, virtualMachine.getTenuredMemoryPool().getUsedTrend());
        assertNotEquals(Trend.UNKNOWN, virtualMachine.getProcess().getMemoryResidentTrend());
        assertTrue(virtualMachine.getProcess().getMemoryResident() > 0);
        assertTrue(virtualMachine.getProcess().getMemoryMaximum() > 0);
        assertNull(virtualMachine.getThreadDump());
    }

    @Test
    void serverResourceHasTrends() {
        update();
        Server server = (Server) healthService.getResource(Resource.Type.SERVER).getData();
        assertNotEquals(Trend.UNKNOWN, server.getCpuTotalTrend());
        assertNotEquals(Trend.UNKNOWN, server.getMemoryActuallyUsedTrend());
        assertNotEquals(Trend.UNKNOWN, server.getLoad1Trend());
        assertNotEquals(Trend.UNKNOWN, server.getDiskUsedTrend());
    }

    private void updateAndNotify() {
        healthService.updateHealth();
        healthService.notifyListeners();
    }

    private void update() {
        for (int i = 0; i < 5; i++) {
            scrape();
            healthService.update();
        }
    }

    private void scrape() {
        VirtualMachineMetrics.get().scrape();
        ServerMetrics.get().scrape();
    }

    private static final class ScoreContributor implements HealthContributor {

        private volatile float score = Health.MAX;

        @Override
        public String getName() {
            return "Score";
        }

        @Override
        public boolean supports(Resource.Type type) {
            return type == Resource.Type.SERVICE;
        }

        @Override
        public void update(Health health) {
            health.update("Score Group", "Score Item", score);
        }

        @Override
        public Collection<Thresholds> getThresholds() {
            return List.of();
        }
    }

    private static final class RecordingListener implements HealthListener {

        private final List<Resource> unhealthy = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final List<Resource> healthy = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public void onUnhealthy(Resource resource) {
            unhealthy.add(resource);
        }

        @Override
        public void onHealthy(Resource resource) {
            healthy.add(resource);
        }
    }

    private static final class RecordingContributor implements HealthContributor {

        private final AtomicInteger updateCount = new AtomicInteger();
        private final AtomicInteger updateStatsCount = new AtomicInteger();

        @Override
        public String getName() {
            return "Test";
        }

        @Override
        public boolean supports(Resource.Type type) {
            return true;
        }

        @Override
        public void update(Health health) {
            updateCount.incrementAndGet();
            health.update("Test Group", "Test Item", 4f);
        }

        @Override
        public void updateStats() {
            updateStatsCount.incrementAndGet();
        }

        @Override
        public Collection<Thresholds> getThresholds() {
            return List.of();
        }
    }

}