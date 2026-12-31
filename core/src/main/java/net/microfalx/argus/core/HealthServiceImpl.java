package net.microfalx.argus.core;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.microfalx.argus.api.*;
import net.microfalx.configuration.Configuration;
import net.microfalx.jvm.ServerMetrics;
import net.microfalx.jvm.VirtualMachineMetrics;
import net.microfalx.jvm.VirtualMachineUtils;
import net.microfalx.jvm.model.Server;
import net.microfalx.jvm.model.VirtualMachine;
import net.microfalx.lang.ClassUtils;
import net.microfalx.lang.IdGenerator;
import net.microfalx.lang.Initializable;
import net.microfalx.lang.JvmUtils;
import net.microfalx.lang.annotation.SizeOf;
import net.microfalx.metrics.Batch;
import net.microfalx.metrics.Metrics;
import net.microfalx.metrics.SeriesStore;
import net.microfalx.metrics.statistics.Direction;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;
import net.microfalx.registry.Data;
import net.microfalx.registry.Node;
import net.microfalx.registry.Registry;
import net.microfalx.service.api.Service;
import net.microfalx.store.api.Query;
import net.microfalx.store.api.Store;
import net.microfalx.store.api.StoreService;
import net.microfalx.threadpool.Trigger;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

import static java.lang.Integer.MAX_VALUE;
import static java.lang.System.currentTimeMillis;
import static java.time.Duration.ofMinutes;
import static java.time.Duration.ofSeconds;
import static net.microfalx.jvm.VirtualMachineUtils.METRICS_METRICS;
import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.ClassUtils.resolveProviderInstances;
import static net.microfalx.lang.CollectionUtils.immutableCollection;
import static net.microfalx.lang.CollectionUtils.immutableSet;
import static net.microfalx.lang.FormatterUtils.formatBytes;
import static net.microfalx.lang.StringUtils.*;

@Slf4j
public class HealthServiceImpl extends AbstractService implements Service.Lifecycle, HealthService {

    private static final String REGISTRY_PATH = "/health";
    final static Metrics METRICS = Metrics.of("Support").withGroup("Health");
    static final String EVENT_STORE = "health_event";
    private static final Duration EVENT_RETENTION = Duration.ofDays(30);
    /**
     * How many consecutive health calculations must place a resource in a new area before an event is recorded.
     */
    static final int EVENT_CONFIRMATIONS = 2;
    /**
     * How often the health is collected (and the resources of this process are stored in the registry).
     */
    static final Duration COLLECTION_INTERVAL = ofSeconds(30);
    /**
     * Resources not updated for this long are removed from the registry: the process which stored them is gone.
     */
    static final Duration RESOURCE_RETENTION = COLLECTION_INTERVAL.multipliedBy(10);

    @SizeOf private volatile Collection<HealthContributor> contributors = Collections.emptyList();
    @SizeOf private final Collection<HealthContributor> registeredContributors = new CopyOnWriteArraySet<>();
    @SizeOf private final Collection<HealthContributor> classPathContributors = new CopyOnWriteArraySet<>();

    @SizeOf private volatile Collection<HealthListener> listeners = Collections.emptyList();
    @SizeOf private final Collection<HealthListener> registeredListeners = new CopyOnWriteArraySet<>();
    @SizeOf private final Collection<HealthListener> classPathListeners = new CopyOnWriteArraySet<>();

    @SizeOf private final Collection<WorkloadProvider> registeredWorkloadProviders = new CopyOnWriteArraySet<>();
    @SizeOf private final Collection<WorkloadProvider> classPathWorkloadProviders = new CopyOnWriteArraySet<>();
    private final WorkloadTracker workloadTracker = new WorkloadTracker(Health.METRICS_WINDOW);

    private final Set<Resource.Type> unhealthyResources = ConcurrentHashMap.newKeySet();

    private final Map<String, Thresholds> thresholds = new ConcurrentHashMap<>();
    private final HealthConfiguration configuration = new HealthConfiguration();
    private volatile boolean memory = true;
    @SizeOf private volatile SeriesStore seriesStore;
    private volatile String hostId;
    private volatile net.microfalx.argus.api.Service service;

    @SizeOf private volatile HealthSettings settings = new HealthSettings();
    private final Map<Resource.Type, TimeWindowStatisticalSummary> resourceTrends = new ConcurrentHashMap<>();
    private final Map<String, TimeWindowStatisticalSummary> groupTrends = new ConcurrentHashMap<>();
    private final Map<String, TimeWindowStatisticalSummary> itemTrends = new ConcurrentHashMap<>();
    private final Map<String, TimeWindowStatisticalSummary> serviceTrends = new ConcurrentHashMap<>();

    @Getter private final Map<Resource.Type, Health> resourceHealths = new ConcurrentHashMap<>();

    private final Map<Resource.Type, Optional<Store<Health.Event, String>>> eventStores = new ConcurrentHashMap<>();
    private final Map<Resource.Type, EventState> eventStates = new ConcurrentHashMap<>();

    @Override
    public HealthSettings getSettings() {
        return settings;
    }

    @Override
    public void setSettings(HealthSettings settings) {
        requireNonNull(settings);
        LOGGER.info("Change health settings: {}", settings);
        this.settings = settings;
        startScraping();
    }

    @Override
    public net.microfalx.argus.api.Service getService() {
        if (service == null) {
            service = net.microfalx.argus.api.Service.create(getInstanceId(), getSlotId())
                    .withSlotId(getSlotId()).withInstanceId(getInstanceId());
        }
        return service;
    }

    @Override
    public void setService(net.microfalx.argus.api.Service service) {
        requireNonNull(service);
        this.service = service;
    }

    @Override
    public SeriesStore getStore() {
        return seriesStore;
    }

    @Override
    public Health getHealth(Resource.Type type) {
        requireNonNull(type);
        return resourceHealths.computeIfAbsent(type, t -> new Health());
    }

    @Override
    public Resource getResource(Resource.Type type) {
        return switch (type) {
            case SERVICE -> createServiceResource();
            case SERVER -> createServerResource();
            case DATABASE -> createDatabaseResource();
            case CACHE -> createCacheResource();
            case BROKER -> createBrokerResource();
            default -> throw new IllegalArgumentException("Unknown resource type: " + type);
        };
    }

    @Override
    public Health getHealth(Health.Type type) {
        requireNonNull(type);
        return switch (type) {
            case INSTANCE -> getHealth(Resource.Type.SERVICE);
            case RESOURCE -> getServiceHealth();
            case SITE -> getSiteHealth();
        };
    }

    @Override
    public TrendStatisticalSummary getTrend(Service service, net.microfalx.service.api.Service.Metric metric) {
        requireNonNull(service);
        requireNonNull(metric);
        String key = service.getClass().getName() + "." + metric.name();
        return serviceTrends.computeIfAbsent(key, k -> new TimeWindowStatisticalSummary(Health.METRICS_WINDOW)
                .setDirection(getDirection(metric)));
    }

    @Override
    public Collection<Health.Event> getEvents(Resource.Type type) {
        return getEvents(type, null, null);
    }

    @Override
    public Collection<Health.Event> getEvents(Resource.Type type, LocalDateTime start, LocalDateTime end) {
        requireNonNull(type);
        return getEventStore(type)
                .map(store -> store.list(Query.<Health.Event>builder().start(start).end(end).build()))
                .orElse(Collections.emptyList());
    }

    @Override
    public Collection<Resource> getResources() {
        Collection<Resource> resources = new ArrayList<>();
        for (Resource.Type type : Resource.Type.values()) {
            resources.addAll(getResources(type));
        }
        return resources;
    }

    @Override
    public Collection<Resource> getResources(Resource.Type type) {
        requireNonNull(type);
        Collection<Resource> resources = new ArrayList<>();
        Iterable<Data> datas = Registry.get().list(getRegistryPath(type));
        datas.forEach(d -> resources.add(d.get()));
        return resources;
    }

    /**
     * Changes the location of the store metrics.
     *
     * @param memory {@code true} to store in memory, {@code false} to store on disk
     */
    public void setMemory(boolean memory) {
        this.memory = memory;
        initializeStore();
    }

    @Override
    public void start() {
        printProcessSettings();
        startScraping();
        registerTasks();
    }

    @Override
    public Collection<HealthContributor> getContributors() {
        return immutableCollection(contributors);
    }

    @Override
    public Set<Thresholds> getThresholds() {
        Set<Thresholds> thresholds = new HashSet<>();
        for (HealthContributor contributor : contributors) {
            thresholds.addAll(contributor.getThresholds());
        }
        return immutableSet(thresholds);
    }

    @Override
    public void register(Thresholds threshold) {
        requireNonNull(threshold);
        thresholds.put(threshold.getName(), threshold);
        LOGGER.debug("Register health threshold - {}", threshold.getName());
    }

    @Override
    public void register(HealthContributor contributor) {
        requireNonNull(contributor);
        initializeContributor(contributor);
        registeredContributors.add(contributor);
        LOGGER.debug("Register health contributor - {}", ClassUtils.getName(contributor));
        updateContributors();
    }

    @Override
    public void unregister(HealthContributor contributor) {
        requireNonNull(contributor);
        registeredContributors.remove(contributor);
        LOGGER.debug("Unregister health contributor - {}", ClassUtils.getName(contributor));
        updateContributors();
    }

    @Override
    public Collection<HealthListener> getListeners() {
        return immutableCollection(listeners);
    }

    @Override
    public void register(HealthListener listener) {
        requireNonNull(listener);
        initializeListener(listener);
        registeredListeners.add(listener);
        LOGGER.debug("Register health listener - {}", ClassUtils.getName(listener));
        updateListeners();
    }

    @Override
    public void unregister(HealthListener listener) {
        requireNonNull(listener);
        registeredListeners.remove(listener);
        LOGGER.debug("Unregister health listener - {}", ClassUtils.getName(listener));
        updateListeners();
    }

    @Override
    public Collection<Workload> getWorkloads() {
        Map<String, Workload> workloads = new LinkedHashMap<>();
        collectWorkloads(classPathWorkloadProviders, workloads);
        collectWorkloads(registeredWorkloadProviders, workloads);
        return immutableCollection(workloads.values());
    }

    @Override
    public TrendStatisticalSummary getTrend(Workload workload, Workload.Metric metric) {
        requireNonNull(workload);
        requireNonNull(metric);
        return workloadTracker.getTrend(workload, metric);
    }

    @Override
    public void register(WorkloadProvider provider) {
        requireNonNull(provider);
        initializeWorkloadProvider(provider);
        registeredWorkloadProviders.add(provider);
        LOGGER.debug("Register workload provider - {}", ClassUtils.getName(provider));
    }

    @Override
    public void unregister(WorkloadProvider provider) {
        requireNonNull(provider);
        registeredWorkloadProviders.remove(provider);
        LOGGER.debug("Unregister workload provider - {}", ClassUtils.getName(provider));
    }

    @Override
    public void update() {
        METRICS.time("Update Health", t -> updateHealth());
        METRICS.time("Update Metrics", t -> updateMetrics());
        METRICS.time("Store Resources", t -> storeResources());
        METRICS.time("Notify Listeners", t -> notifyListeners());
        report(Metric.SUCCESS);
    }

    @Override
    public void initialize(Object... context) {
        discoverHealthContributors();
        updateContributors();
        discoverListeners();
        updateListeners();
        discoverWorkloadProviders();
        initializeStore();
        initializeMetrics();
    }

    private void initializeConfiguration() {
        try {
            configuration.register();
            configuration.update();
            Configuration.get().addListener(configuration);
        } catch (Exception e) {
            LOGGER.atError().setCause(e).log("Failed to initialize health thresholds configuration");
        }
    }

    private void discoverHealthContributors() {
        LOGGER.info("Discover health contributors");
        for (HealthContributor contributor : resolveProviderInstances(HealthContributor.class)) {
            LOGGER.debug(" - {}", ClassUtils.getName(contributor));
            initializeContributor(contributor);
            classPathContributors.add(contributor);
        }
        LOGGER.info("Discovered {} health contributors", classPathContributors.size());
    }

    private void updateContributors() {
        Collection<HealthContributor> updatedContributors = new ArrayList<>(classPathContributors);
        updatedContributors.addAll(registeredContributors);
        this.contributors = updatedContributors;
    }

    private void discoverListeners() {
        LOGGER.info("Discover health listeners");
        for (HealthListener listener : resolveProviderInstances(HealthListener.class)) {
            LOGGER.debug(" - {}", ClassUtils.getName(listener));
            initializeListener(listener);
            classPathListeners.add(listener);
        }
        LOGGER.info("Discovered {} health listeners", classPathListeners.size());
    }

    private void updateListeners() {
        Collection<HealthListener> updatedListeners = new ArrayList<>(classPathListeners);
        updatedListeners.addAll(registeredListeners);
        this.listeners = updatedListeners;
    }

    private void discoverWorkloadProviders() {
        LOGGER.info("Discover workload providers");
        for (WorkloadProvider provider : resolveProviderInstances(WorkloadProvider.class)) {
            LOGGER.debug(" - {}", ClassUtils.getName(provider));
            initializeWorkloadProvider(provider);
            classPathWorkloadProviders.add(provider);
        }
        LOGGER.info("Discovered {} workload providers", classPathWorkloadProviders.size());
    }

    private void initializeWorkloadProvider(WorkloadProvider provider) {
        if (provider instanceof Initializable) {
            ((Initializable) provider).initialize();
        }
    }

    private void collectWorkloads(Collection<WorkloadProvider> providers, Map<String, Workload> workloads) {
        for (WorkloadProvider provider : providers) {
            try {
                for (Workload workload : provider.getWorkloads()) {
                    workloads.putIfAbsent(workload.getId(), workload);
                }
            } catch (Exception e) {
                LOGGER.atWarn().setCause(e).log("Failed to collect workloads from {}", ClassUtils.getName(provider));
            }
        }
    }

    private void initializeListener(HealthListener listener) {
        if (listener instanceof Initializable) {
            ((Initializable) listener).initialize();
        }
    }

    /**
     * Detects resources which entered or left the red zone since the last update and notifies the listeners.
     * <p>
     * A resource enters the red zone when the score drops below {@link Health#ERROR} and leaves it when the
     * score recovers to {@link Health#WARNING} or above.
     */
    void notifyListeners() {
        for (Map.Entry<Resource.Type, Health> entry : resourceHealths.entrySet()) {
            Resource.Type type = entry.getKey();
            float score = entry.getValue().getScore();
            if (score == Health.NA) continue;
            if (score < Health.ERROR) {
                if (unhealthyResources.add(type)) notifyListeners(type, false);
            } else if (score >= Health.WARNING) {
                if (unhealthyResources.remove(type)) notifyListeners(type, true);
            }
        }
    }

    private void notifyListeners(Resource.Type type, boolean healthy) {
        Resource resource = createResource(type);
        if (resource == null) return;
        float score = resource.getHealth().getScore();
        if (healthy) {
            LOGGER.info("Resource '{}' is back to normal, score {}", resource.getName(), score);
        } else {
            LOGGER.warn("Resource '{}' entered the red zone, score {}", resource.getName(), score);
        }
        for (HealthListener listener : listeners) {
            try {
                if (healthy) {
                    listener.onHealthy(resource);
                } else {
                    listener.onUnhealthy(resource);
                }
            } catch (Exception e) {
                LOGGER.atError().setCause(e).log("Failed to notify health listener - {}", ClassUtils.getName(listener));
            }
        }
    }

    private Resource createResource(Resource.Type type) {
        return switch (type) {
            case SERVICE, SERVER, DATABASE, CACHE, BROKER -> getResource(type);
            default -> null;
        };
    }

    private void registerTasks() {
        getThreadPool().schedule(new MaintenanceTask(), Trigger.fixedDelay(ofMinutes(15)));
        getThreadPool().schedule(new ScrapeTask(), Trigger.fixedDelay(COLLECTION_INTERVAL));
        getThreadPool().schedule(this::updateWorkloads, Trigger.fixedDelay(COLLECTION_INTERVAL));
        getThreadPool().schedule(new ResourceCleanupTask(), Trigger.fixedDelay(COLLECTION_INTERVAL.multipliedBy(2)));
        getThreadPool().schedule(new ServiceStatisticsWorker(), Trigger.fixedDelay(ofSeconds(60)));
        getThreadPool().schedule(new IssuesTask(), Trigger.fixedDelay(ofMinutes(5)));
        getThreadPool().schedule(this::updateMetrics, Trigger.fixedDelay(ofSeconds(10)));
        getThreadPool().execute(this::initializeConfiguration);
    }

    void maintenance() {
        METRICS.time("Update Contributors Stats", t -> updateContributorsStats());
    }

    void updateIssuesFromHealth() {
        for (Health health : resourceHealths.values()) {
            Collection<Health.Item> items = health.getWorstItems(MAX_VALUE);
            for (Health.Item item : items) {
                Issue issue = Issue.create(Issue.Type.OBSERVABILITY, item.getName())
                        .withModule(item.getGroup().orElse(NA_STRING))
                        .withSeverity(getSeverity(item.getSeverity()));
                issue = issue.withDescription(item.getDescription());
                Thresholds thresholds = item.getThresholds();
                if (thresholds != null) {
                    issue = issue.withAttribute("Warning Threshold", thresholds.getWarn().toDescription())
                            .withAttribute("Error Threshold", thresholds.getError().toDescription());
                }
                issue.register();
            }
        }
    }

    void updateHealth() {
        for (Resource.Type type : Resource.Type.values()) {
            Health nextHealth = new Health(type.name().toLowerCase());
            for (HealthContributor contributor : contributors) {
                if (!contributor.supports(type)) continue;
                METRICS_METRICS.time("Scrape Health " + contributor.getName(),
                        (t) -> contributor.update(nextHealth));
            }
            updateTrend(nextHealth, type);
            this.resourceHealths.put(type, nextHealth);
            recordEvent(type, nextHealth);
        }
    }

    /**
     * Persists a health event when the resource moved to another {@link Health.Area area}.
     * <p>
     * To avoid recording events for a score which hovers around a threshold, the new area must be confirmed by
     * {@link #EVENT_CONFIRMATIONS} consecutive health calculations; the event describes the health at the time
     * of the confirmation. A score which is not available ({@link Health#NA}) is ignored.
     */
    void recordEvent(Resource.Type type, Health health) {
        Health.Area area = health.getArea().orElse(null);
        if (area == null) return;
        EventState state = getEventState(type);
        Health.Event event;
        synchronized (state) {
            if (area == state.area) {
                state.confirmations = 0;
                return;
            }
            if (++state.confirmations < EVENT_CONFIRMATIONS) return;
            event = health.toEvent(state.area, state.episodeId);
            state.area = area;
            state.episodeId = event.isEpisodeEnd() ? null : event.getEpisodeId();
            state.confirmations = 0;
        }
        getEventStore(type).ifPresent(store -> {
            try {
                store.add(event);
            } catch (Throwable e) {
                LOGGER.debug("Failed to store health event '{}' ({}) to internal storage", event, type);
            }
        });
    }

    /**
     * Returns the last recorded area (and open episode) of a resource type.
     * <p>
     * The state is restored from the last persisted event, so a restart does not start a new episode (or lose
     * the recovery) of a resource which was unhealthy before the restart. Without events, the resource is
     * assumed to be healthy.
     *
     * @param type the resource type
     * @return a non-null instance
     */
    private EventState getEventState(Resource.Type type) {
        return eventStates.computeIfAbsent(type, t -> {
            EventState state = new EventState();
            try {
                getEvents(t, LocalDateTime.now().minus(EVENT_RETENTION), null).stream()
                        .max(Comparator.comparing(Health.Event::getCreatedAt))
                        .ifPresent(last -> {
                            state.area = last.getTo();
                            state.episodeId = last.isEpisodeEnd() ? null : last.getEpisodeId();
                        });
            } catch (Throwable e) {
                LOGGER.atWarn().setCause(e).log("Failed to restore the last health event for {}", t);
            }
            return state;
        });
    }

    /**
     * Returns the store holding the events of a resource type, registered on first use.
     *
     * @param type the resource type
     * @return the store, empty if the store could not be registered
     */
    private Optional<Store<Health.Event, String>> getEventStore(Resource.Type type) {
        return eventStores.computeIfAbsent(type, t -> {
            String id = EVENT_STORE + "_" + t.name().toLowerCase();
            try {
                return Optional.of(StoreService.getInstance().register(Store.Options.create(id,
                                "Health Event (" + t.name().toLowerCase() + ")")
                        .withRetention(EVENT_RETENTION)));
            } catch (Throwable e) {
                LOGGER.atError().setCause(e).log("Failed to register health event store for {}", t);
                return Optional.empty();
            }
        });
    }

    /**
     * Samples the workloads.
     * <p>
     * It has its own schedule, since the statistics hold a number of samples calculated from the time between them.
     */
    void updateWorkloads() {
        METRICS.time("Update Workloads", t -> workloadTracker.update(getWorkloads()));
    }

    void updateMetrics() {
        Batch batch = Batch.create(currentTimeMillis());
        METRICS_METRICS.time("Scrape Health", t -> updateMetrics(batch));
        METRICS_METRICS.time("Store Health", t -> seriesStore.add(batch));
    }

    private void printProcessSettings() {
        VirtualMachine vm = VirtualMachine.get(false);
        LOGGER.info("JVM Settings: heap max memory {}, non-heap max memory {}",
                formatBytes(vm.getHeapTotalMemory()), formatBytes(vm.getNonHeapTotalMemory()));
        LOGGER.info("Process Settings: max memory {}, max cpu {}",
                formatBytes(VirtualMachineUtils.getMaximumMemory()), formatBytes(vm.getNonHeapTotalMemory()));
    }

    private synchronized void updateTrend(Health nextHealth, Resource.Type type) {
        float score = nextHealth.getScore();
        TimeWindowStatisticalSummary resourceTrend = getTrend(type);
        resourceTrend.add(score);
        nextHealth.setTrend(resourceTrend);
        for (Health.Group group : nextHealth.getGroups()) {
            updateTrendForGroup(group);
        }
    }

    private void updateTrendForGroup(Health.Group group) {
        TimeWindowStatisticalSummary trend = getTrend(group);
        trend.add(group.getScore());
        group.setTrend(trend);
        for (Health.Group childGroup : group.getGroups()) {
            updateTrendForGroup(childGroup);
        }
        for (Health.Item item : group.getItems()) {
            updateTrendForItem(item);
        }
    }

    private void updateTrendForItem(Health.Item item) {
        TimeWindowStatisticalSummary trend = getTrend(item);
        trend.add(item.getScore());
        item.setTrend(trend);
    }

    private void updateMetrics(Batch batch) {
        for (Health health : resourceHealths.values()) {
            batch.add(net.microfalx.metrics.Metric.get("health." + health.getId()), health.getScore());
            for (Health.Scored scored : health.getScored()) {
                batch.add(net.microfalx.metrics.Metric.get("health." + scored.getId()), scored.getScore());
            }
        }
        for (HealthContributor contributor : contributors) {
            contributor.update(batch);
        }
    }

    private void updateContributorsStats() {
        for (HealthContributor contributor : contributors) {
            contributor.updateStats();
        }
    }

    private void initializeContributor(HealthContributor contributor) {
        if (contributor instanceof Initializable) {
            ((Initializable) contributor).initialize();
        }
    }

    private void initializeStore() {
        seriesStore = memory ? SeriesStore.memory() : SeriesStore.disk("health");
    }

    private void initializeMetrics() {
        VirtualMachineMetrics.get().setExecutor(getThreadPool());
        ServerMetrics.get().setExecutor(getThreadPool());
    }

    private Health getServiceHealth() {
        return new Health();
    }

    private Health getSiteHealth() {
        return new Health();
    }

    private synchronized void storeResources() {
        Registry registry = Registry.get();
        // first, store the service info
        Resource serviceResource = createServiceResource();
        registry.set(getRegistryPath(serviceResource), serviceResource);
        // second, store the server info
        Resource serverResource = createServerResource();
        registry.set(getRegistryPath(serverResource), serverResource);
    }

    /**
     * Removes the resources (of any process) which were not updated in the registry for {@link #RESOURCE_RETENTION}.
     * <p>
     * Every process stores its own resources on each health collection and nothing removes them when a process
     * goes away, so without this the registry (and the "resource" endpoint) would keep reporting dead processes.
     * Several processes may run this at the same time against a shared registry; a resource already removed by
     * another one is ignored.
     *
     * @param now the current time
     * @return the number of resources removed
     */
    int cleanupResources(LocalDateTime now) {
        requireNonNull(now);
        Registry registry = Registry.get();
        LocalDateTime threshold = now.minus(RESOURCE_RETENTION);
        int removed = 0;
        for (Resource.Type type : Resource.Type.values()) {
            Collection<String> stalePaths = new ArrayList<>();
            try {
                for (Data data : registry.list(getRegistryPath(type))) {
                    Node node = data.getNode();
                    LocalDateTime updatedAt = node.getUpdatedAt();
                    if (updatedAt != null && updatedAt.isBefore(threshold)) stalePaths.add(node.getPath());
                }
            } catch (Exception e) {
                LOGGER.atWarn().setCause(e).log("Failed to list resources of type {}", type);
                continue;
            }
            for (String path : stalePaths) {
                try {
                    registry.getStorage().remove(path);
                    removed++;
                    LOGGER.info("Removed stale resource '{}', not updated for more than {}", path, RESOURCE_RETENTION);
                } catch (Exception e) {
                    LOGGER.atDebug().setCause(e).log("Failed to remove stale resource '{}'", path);
                }
            }
        }
        return removed;
    }

    private void startScraping() {
        VirtualMachineMetrics virtualMachineMetrics = VirtualMachineMetrics.get();
        if (virtualMachineMetrics.isStarted()) virtualMachineMetrics.stop();
        virtualMachineMetrics.setExecutor(getThreadPool());
        virtualMachineMetrics.setScrapeInterval(settings.getScrapeInterval());
        virtualMachineMetrics.setAverageInterval(settings.getHealthInterval());
        virtualMachineMetrics.useDisk("jvm");
        try {
            virtualMachineMetrics.start();
        } catch (Exception e) {
            LOGGER.atError().setCause(e).log("Failed to start JVM collector");
        }
        ServerMetrics serverMetrics = ServerMetrics.get();
        if (serverMetrics.isStarted()) serverMetrics.stop();
        serverMetrics.setExecutor(getThreadPool());
        serverMetrics.setScrapeInterval(settings.getScrapeInterval());
        serverMetrics.setAverageInterval(settings.getHealthInterval());
        serverMetrics.useDisk("server");
        try {
            serverMetrics.start();
        } catch (Exception e) {
            LOGGER.atError().setCause(e).log("Failed to start server collector");
        }
    }

    private String getRegistryPath(Resource.Type type) {
        requireNonNull(type);
        return REGISTRY_PATH + "/" + type.name().toLowerCase();
    }

    private String getRegistryPath(Resource resource) {
        requireNonNull(resource);
        return getRegistryPath(resource.getType()) + "/" + resource.getId();
    }

    private String getSlotId() {
        return defaultIfNull(System.getenv().get("ARGUS_SERVICE_SLOT_ID"), "1");
    }

    private String getInstanceName() {
        return defaultIfNull(System.getenv().get("ARGUS_SERVICE_INSTANCE_NAME"), "Default");
    }

    private String getInstanceId() {
        return defaultIfNull(System.getenv().get("ARGUS_SERVICE_INSTANCE_ID"), IdGenerator.get().nextAsString());
    }

    private String getClusterName() {
        return defaultIfNull(System.getenv().get("ARGUS_CLUSTER"), "Default");
    }

    private String getHostname() {
        return defaultIfNull(System.getenv().get("ARGUS_HOSTNAME"), JvmUtils.getLocalHost().getHostName());
    }

    private String getHostHostname() {
        return Server.get().getHostHostname();
    }

    private String getHostId() {
        if (hostId == null) {
            hostId = toIdentifier(getHostHostname());
        }
        return hostId;
    }

    private synchronized Resource createServiceResource() {
        Health health = getHealth(Resource.Type.SERVICE);
        Resource resource = (Resource) Resource.create(Resource.Type.SERVICE, getSlotId())
                .withGroup(getService().getName()).withHealth(health)
                .withData(getVirtualMachine())
                .withName(getService().getName() + " " + service.getSlotId());
        return resource.withHealth(health);
    }

    /**
     * Returns the last JVM metrics scraped, with their trends.
     */
    private VirtualMachine getVirtualMachine() {
        VirtualMachine virtualMachine = VirtualMachineMetrics.get().getTrend();
        // nothing scraped yet, there are no trends either
        if (virtualMachine.getMemoryPools().isEmpty()) return VirtualMachine.get(true);
        // too large to be stored in the registry and published with the resource
        virtualMachine.setThreadDump(null);
        return virtualMachine;
    }

    private synchronized Resource createServerResource() {
        Health health = getHealth(Resource.Type.SERVER);
        Resource resource = (Resource) Resource.create(Resource.Type.SERVER, getHostId())
                .withGroup(getClusterName()).withHealth(health)
                // the last metrics scraped, with their trends
                .withData(ServerMetrics.get().getTrend())
                .withName(getHostname());
        return resource.withHealth(health);
    }

    private synchronized Resource createDatabaseResource() {
        Health health = getHealth(Resource.Type.DATABASE);
        Resource resource = (Resource) Resource.create(Resource.Type.DATABASE, getHostId())
                .withHealth(health);
        return resource.withHealth(health);
    }

    private synchronized Resource createCacheResource() {
        Health health = getHealth(Resource.Type.CACHE);
        Resource resource = (Resource) Resource.create(Resource.Type.CACHE, getHostId())
                .withHealth(health);
        return resource.withHealth(health);
    }

    private synchronized Resource createBrokerResource() {
        Health health = getHealth(Resource.Type.BROKER);
        Resource resource = (Resource) Resource.create(Resource.Type.BROKER, getHostId())
                .withHealth(health);
        return resource.withHealth(health);
    }

    private static Direction getDirection(net.microfalx.service.api.Service.Metric metric) {
        return switch (metric) {
            case SUCCESS, TASK_SCHEDULED, TASK_STARTED, TASK_SUCCEEDED, EVENT_IN, EVENT_OUT ->
                    Direction.HIGHER_IS_BETTER;
            default -> Direction.LOWER_IS_BETTER;
        };
    }

    private TimeWindowStatisticalSummary getTrend(Resource.Type type) {
        return resourceTrends.computeIfAbsent(type, t -> new TimeWindowStatisticalSummary(settings.getHealthInterval()));
    }

    private TimeWindowStatisticalSummary getTrend(Health.Group group) {
        return groupTrends.computeIfAbsent(group.getId(), t -> new TimeWindowStatisticalSummary(settings.getHealthInterval()));
    }

    private TimeWindowStatisticalSummary getTrend(Health.Item item) {
        return itemTrends.computeIfAbsent(item.getId(), t -> new TimeWindowStatisticalSummary(settings.getHealthInterval()));
    }

    private static Issue.Severity getSeverity(Health.Severity severity) {
        return switch (severity) {
            case MEDIUM -> Issue.Severity.MEDIUM;
            case HIGH -> Issue.Severity.HIGH;
            case CRITICAL -> Issue.Severity.CRITICAL;
            default -> Issue.Severity.LOW;
        };
    }

    private class MaintenanceTask implements Runnable {

        @Override
        public void run() {
            maintenance();
        }
    }

    private class ScrapeTask implements Runnable {

        @Override
        public void run() {
            update();
        }
    }

    private class ResourceCleanupTask implements Runnable {

        @Override
        public void run() {
            METRICS.time("Cleanup Resources", t -> cleanupResources(LocalDateTime.now()));
        }
    }

    private class IssuesTask implements Runnable {

        @Override
        public void run() {
            updateIssuesFromHealth();
        }
    }

    /**
     * Tracks the last recorded area of a resource type and the area changes waiting for confirmation.
     */
    private static final class EventState {

        private Health.Area area = Health.Area.HEALTHY;
        private String episodeId;
        private int confirmations;
    }
}
