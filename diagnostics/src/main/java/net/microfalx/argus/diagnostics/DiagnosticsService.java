package net.microfalx.argus.diagnostics;

import lombok.extern.slf4j.Slf4j;
import net.microfalx.argus.api.*;
import net.microfalx.argus.core.AbstractService;
import net.microfalx.lang.ExceptionUtils;
import net.microfalx.lang.JvmUtils;
import net.microfalx.lang.RichText;
import net.microfalx.lang.TimeUtils;
import net.microfalx.lang.annotation.Provider;
import net.microfalx.resource.Resource;
import net.microfalx.service.api.Service;
import net.microfalx.store.api.Query;
import net.microfalx.store.api.Store;
import net.microfalx.store.api.StoreService;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.StringUtils.isNotEmpty;

/**
 * Collects diagnostics information about the system and the application.
 * <p>
 * The service also listens for health changes and collects a {@link FlightRecording flight recording}
 * automatically when the service enters the red zone because of the process CPU or memory (relative to the
 * container / server limits). A flight recording is light enough for automatic collection and captures both
 * CPU samples and memory allocations.
 * When the application is ready, a {@link Histogram heap histogram} and a {@link VmReport VM report} are
 * collected as a startup snapshot (baseline).
 */
@Slf4j
@Provider
public class DiagnosticsService extends AbstractService {

    private static final String PROCESS_MEMORY_THRESHOLDS_PREFIX = "process.memory.";
    private static final String PROCESS_CPU_THRESHOLDS_PREFIX = "process.cpu.";
    private static final long UNHEALTHY_QUIET_TIME = TimeUtils.FIVE_MINUTE;
    /**
     * The exit code used by the JVM when <code>-XX:+ExitOnOutOfMemoryError</code> terminates the process.
     */
    private static final int OUT_OF_MEMORY_EXIT_CODE = 3;
    private static final int OUT_OF_MEMORY_THRESHOLD = 3;

    private volatile Store<Diagnostics, String> store;
    private Resource diagnostics;

    private final AtomicBoolean histogramInProgress = new AtomicBoolean();
    private final AtomicBoolean flightRecordingInProgress = new AtomicBoolean();
    private final AtomicBoolean vmReportInProgress = new AtomicBoolean();
    private final HealthListener healthListener = new HealthListenerImpl();
    private final AtomicInteger outOfMemoryCounter = new AtomicInteger();
    private Thread.UncaughtExceptionHandler uncaughtExceptionHandler;

    public static DiagnosticsService getInstance() {
        return Service.lookup(DiagnosticsService.class);
    }

    /**
     * Returns the resource where diagnostics are stored.
     *
     * @return a non-null instance
     */
    public Resource getResources() {
        if (diagnostics == null) {
            diagnostics = Resource.file(JvmUtils.getVariableDirectory("diagnostics"));
        }
        return diagnostics;
    }

    /**
     * Returns the resource where diagnostics of a given type are stored.
     *
     * @param type the diagnostics type
     * @return a non-null instance
     */
    public Resource getResources(Diagnostics.Type type) {
        requireNonNull(type);
        return getResources().resolve(type.name().toLowerCase(), Resource.Type.DIRECTORY);
    }

    /**
     * Returns all diagnostics collected by the service.
     *
     * @return a non-null instance
     */
    public Collection<Diagnostics> getDiagnostics() {
        return getStore().list(Query.<Diagnostics>builder().build());
    }

    /**
     * Returns all diagnostics collected by the service between the specified start and end date.
     *
     * @param start the start date
     * @param end   the end date
     * @return a non-null instance
     */
    public Collection<Diagnostics> getDiagnostics(LocalDateTime start, LocalDateTime end) {
        return getStore().list(Query.<Diagnostics>builder().start(start).end(end).build());
    }

    /**
     * Returns all diagnostics collected by the service for a given type, between the specified start and end date.
     *
     * @param type  the diagnostics type
     * @param start the start date
     * @param end   the end date
     * @return a non-null instance
     */
    public Collection<Diagnostics> getDiagnostics(Diagnostics.Type type, LocalDateTime start, LocalDateTime end) {
        return getStore().list(Query.<Diagnostics>builder().start(start).end(end).build()).stream()
                .filter(diagnostics -> diagnostics.getType() == type)
                .toList();
    }

    /**
     * Starts a new diagnostics of the specified type, with default options, and adds it to the store.
     *
     * @param type the diagnostics type
     * @param name the name of the diagnostics
     * @return a non-null instance
     */
    public Diagnostics start(Diagnostics.Type type, String name) {
        return start(type, name, null);
    }

    /**
     * Starts a new diagnostics of the specified type and adds it to the store.
     *
     * @param type    the diagnostics type
     * @param name    the name of the diagnostics
     * @param options the options specific to the diagnostics type (like {@link HeapDump.Options}),
     *                null to use the default options
     * @return a non-null instance
     */
    public Diagnostics start(Diagnostics.Type type, String name, Diagnostics.Options options) {
        return start(type, name, null, options);
    }

    /**
     * Starts a new diagnostics of the specified type and adds it to the store.
     *
     * @param type        the diagnostics type
     * @param name        the name of the diagnostics
     * @param description the description of the diagnostics (usually the reason why it was collected), can be null
     * @param options     the options specific to the diagnostics type (like {@link HeapDump.Options}),
     *                    null to use the default options
     * @return a non-null instance
     */
    public Diagnostics start(Diagnostics.Type type, String name, String description, Diagnostics.Options options) {
        Diagnostics diagnostics = create(type, name, options);
        diagnostics.updateDescription(description);
        diagnostics.diagnosticsService = this;
        getStore().add(diagnostics);
        return diagnostics;
    }

    /**
     * Collects (synchronously, in the calling thread) a new diagnostics of the specified type, with default options.
     * <p>
     * The diagnostics is added to the store and returned after the collection completes; a failure is not thrown
     * but recorded in the diagnostics (see {@link Diagnostics#getFailure()}).
     *
     * @param type        the diagnostics type
     * @param name        the name of the diagnostics
     * @param description the description of the diagnostics (usually the reason why it was collected), can be null
     * @return a non-null instance
     */
    public Diagnostics collect(Diagnostics.Type type, String name, String description) {
        Diagnostics diagnostics = start(type, name, description, null);
        diagnostics.collect();
        if (diagnostics.getFailure() != null) {
            LOGGER.warn("Diagnostics '{}' failed: {}", name, diagnostics.getFailure());
        } else {
            LOGGER.info("Diagnostics '{}' collected in {}", name, diagnostics.getDuration());
        }
        return diagnostics;
    }

    @Override
    public void initialize(Object... context) {
        initializeUncaughtExceptionHandler();
    }

    @Override
    public void start() {
        registerHealthListener();
    }

    @Override
    public void ready() {
        super.ready();
        collectStartupSnapshot();
    }

    void update(Diagnostics diagnostics) {
        try {
            getStore().add(diagnostics);
        } catch (Exception e) {
            LOGGER.atError().setCause(e).log("Failed to update diagnostics '{}'", diagnostics.getName());
        }
    }

    /**
     * Collects a snapshot of the JVM (memory histogram and VM report) once the application is ready,
     * to have a baseline to compare with diagnostics collected later.
     */
    private void collectStartupSnapshot() {
        String description = "Snapshot collected after application startup (baseline)";
        collect(Diagnostics.Type.HISTOGRAM, "Startup Memory", description, histogramInProgress);
        collect(Diagnostics.Type.VM_REPORT, "Startup VM", description, vmReportInProgress);
    }

    private void registerHealthListener() {
        try {
            HealthService.getInstance().register(healthListener);
        } catch (Exception e) {
            LOGGER.atWarn().setCause(e).log("Failed to register diagnostics as health listener, " +
                    "diagnostics will not be collected automatically");
        }
    }

    /**
     * Collects (asynchronously) a diagnostics, if one of the same kind is not already in progress.
     *
     * @param type        the diagnostics type
     * @param name        the name of the diagnostics
     * @param description the reason why the diagnostics is collected
     * @param inProgress  the flag which guards against concurrent collections of the same kind
     */
    private void collect(Diagnostics.Type type, String name, String description, AtomicBoolean inProgress) {
        if (!inProgress.compareAndSet(false, true)) {
            LOGGER.info("Skip diagnostics '{}', a {} is already in progress", name, type);
            return;
        }
        LOGGER.info("Collect diagnostics '{}' ({})", name, type);
        try {
            getThreadPool().execute(() -> {
                try {
                    collect(type, name, description);
                } catch (Exception e) {
                    LOGGER.atError().setCause(e).log("Failed to collect diagnostics '{}'", name);
                } finally {
                    inProgress.set(false);
                }
            });
        } catch (Exception e) {
            inProgress.set(false);
            LOGGER.atError().setCause(e).log("Failed to schedule diagnostics '{}'", name);
        }
    }

    private static List<Health.Item> getCriticalItems(Health health, String thresholdsPrefix) {
        return health.getWorstItems().stream()
                .filter(item -> item.getScore() < Health.BAD)
                .filter(item -> {
                    Thresholds thresholds = item.getThresholds();
                    return thresholds != null && isNotEmpty(thresholds.getId())
                            && thresholds.getId().startsWith(thresholdsPrefix);
                }).toList();
    }

    /**
     * Terminates the process when an {@link OutOfMemoryError} is not handled by the thread which raised it.
     * <p>
     * <code>-XX:+ExitOnOutOfMemoryError</code> only covers errors raised by the VM. The ones raised from Java code
     * (direct buffer memory, for example) only kill the current thread, and the process would report a successful exit
     * once the remaining threads complete.
     * <p>
     * The process is halted, like the JVM does, because shutdown hooks are not guaranteed to complete at this point.
     *
     * @param thread    the thread which failed
     * @param throwable the failure
     */
    private void handleUncaughtException(Thread thread, Throwable throwable) {
        outOfMemoryCounter.incrementAndGet();
        boolean outOfMemory = ExceptionUtils.contains(throwable, OutOfMemoryError.class);
        boolean shouldTerminate = outOfMemory && outOfMemoryCounter.get() >= OUT_OF_MEMORY_THRESHOLD;
        try {
            if (outOfMemory) {
                Issue.create(Issue.Type.STABILITY, "OOM in thread '" + thread.getName() + "'")
                        .withDescription(ExceptionUtils.getRootCauseDescription(throwable))
                        .withAttribute("exception", throwable.getClass().getName())
                        .withSeverity(Issue.Severity.CRITICAL)
                        .register();
            } else {
                Issue.create(Issue.Type.STABILITY, "Uncaught exception in thread '" + thread.getName() + "'")
                        .withDescription(ExceptionUtils.getRootCauseDescription(throwable))
                        .withAttribute("exception", throwable.getClass().getName())
                        .withSeverity(Issue.Severity.CRITICAL)
                        .register();
            }
            if (shouldTerminate) {
                LOGGER.atError().setCause(throwable)
                        .log("Terminating due to " + throwable + " in thread '" + thread.getName() + "'");
            } else {
                LOGGER.atError().setCause(throwable)
                        .log("Uncaught exception in thread '" + thread.getName() + "'");
            }
            if (uncaughtExceptionHandler != null) {
                uncaughtExceptionHandler.uncaughtException(thread, throwable);
            }
        } catch (Throwable e) {
            // the exit code must be reported even if there is not enough memory to report the failure
        } finally {
            if (shouldTerminate) Runtime.getRuntime().halt(OUT_OF_MEMORY_EXIT_CODE);
        }
    }

    private void initializeUncaughtExceptionHandler() {
        uncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(this::handleUncaughtException);
    }

    private static String getName(String cause, net.microfalx.argus.api.Resource resource, List<Health.Item> items) {
        String itemNames = items.stream().map(Health.Item::getName).collect(Collectors.joining(", "));
        return cause + " (" + itemNames + ") on " + resource.getName();
    }

    /**
     * Returns the reason why a diagnostics was triggered, based on the health of the resource.
     * <p>
     * The description looks like {@code JVM memory entered the red zone on <resource> (health score 25):
     * Heap: 12 (95% [3.8GB of 4GB]); Tenured: 10 (97% [2.9GB of 3GB])}.
     *
     * @param cause    the cause (resource kind) which triggered the diagnostics
     * @param resource the unhealthy resource
     * @param health   the health of the resource
     * @param items    the health items in the red zone
     * @return a non-null instance
     */
    private static String getDescription(String cause, net.microfalx.argus.api.Resource resource, Health health,
                                         List<Health.Item> items) {
        String itemsReport = items.stream().map(item -> item.toRichText().render(RichText.Format.TEXT))
                .collect(Collectors.joining("; "));
        return cause + " entered the red zone on " + resource.getName() + " (health score "
                + Health.scoreToRichText(health.getScore()).render(RichText.Format.TEXT) + "): " + itemsReport;
    }

    private Store<Diagnostics, String> getStore() {
        if (store != null) return store;
        synchronized (this) {
            if (store == null) {
                LOGGER.info("Initializing diagnostics store");
                Store.Options options = Store.Options.create("Diagnostics");
                store = StoreService.getInstance().register(options);
            }
            return store;
        }
    }

    private Diagnostics create(Diagnostics.Type type, String name, Diagnostics.Options options) {
        requireNonNull(type);
        return switch (type) {
            case HISTOGRAM -> new Histogram(name, getOptions(type, options, Histogram.Options.class,
                    Histogram.Options::create));
            case HEAP_DUMP -> new HeapDump(name, getOptions(type, options, HeapDump.Options.class,
                    HeapDump.Options::create));
            case THREAD_DUMP -> new ThreadDump(name, getOptions(type, options, ThreadDump.Options.class,
                    ThreadDump.Options::create));
            case VM_REPORT -> new VmReport(name, getOptions(type, options, VmReport.Options.class,
                    VmReport.Options::create));
            case FLIGHT_RECORDING -> new FlightRecording(name, getOptions(type, options, FlightRecording.Options.class,
                    FlightRecording.Options::create));
            case PROFILE -> new Profile(name, getOptions(type, options, Profile.Options.class,
                    Profile.Options::create));
        };
    }

    private static <O extends Diagnostics.Options> O getOptions(Diagnostics.Type type, Diagnostics.Options options,
                                                                Class<O> optionsClass, Supplier<O> defaults) {
        if (options == null) return defaults.get();
        if (!optionsClass.isInstance(options)) {
            throw new DiagnosticsException("Diagnostics of type " + type + " requires options of type "
                    + optionsClass.getName() + ", received " + options.getClass().getName());
        }
        return optionsClass.cast(options);
    }

    /**
     * Listens for health changes and collects diagnostics when a resource enters the red zone.
     */
    private class HealthListenerImpl implements HealthListener {

        @Override
        public void onUnhealthy(net.microfalx.argus.api.Resource resource) {
            Health health = resource.getHealth();
            if (health == null || JvmUtils.getUptime().toMillis() < UNHEALTHY_QUIET_TIME) return;
            if (resource.getType() != net.microfalx.argus.api.Resource.Type.SERVICE) return;
            List<Health.Item> cpuItems = getCriticalItems(health, PROCESS_CPU_THRESHOLDS_PREFIX);
            List<Health.Item> memoryItems = getCriticalItems(health, PROCESS_MEMORY_THRESHOLDS_PREFIX);
            // a single flight recording captures both CPU samples and allocations, CPU takes precedence in the name
            if (!cpuItems.isEmpty()) {
                collectFlightRecording("CPU", "Process CPU", resource, health, cpuItems);
                collectJvmState(health, "CPU", "Process CPU", resource, cpuItems);
            } else if (!memoryItems.isEmpty()) {
                collectFlightRecording("Memory", "Process memory", resource, health, memoryItems);
                collectJvmState(health, "Memory", "Process memory", resource, cpuItems);
            }
        }

        private void collectJvmState(Health health, String cause, String description, net.microfalx.argus.api.Resource resource,
                                     List<Health.Item> items) {
            collect(Diagnostics.Type.VM_REPORT, getName(cause, resource, items),
                    getDescription(description, resource, health, items), flightRecordingInProgress);
            collect(Diagnostics.Type.HISTOGRAM, getName(cause, resource, items),
                    getDescription(description, resource, health, items), flightRecordingInProgress);
        }

        private void collectFlightRecording(String cause, String description, net.microfalx.argus.api.Resource resource,
                                            Health health, List<Health.Item> items) {
            collect(Diagnostics.Type.FLIGHT_RECORDING, getName(cause, resource, items),
                    getDescription(description, resource, health, items), flightRecordingInProgress);
        }

        @Override
        public void onHealthy(net.microfalx.argus.api.Resource resource) {
            LOGGER.debug("Resource '{}' is back to normal", resource.getName());
        }
    }
}
