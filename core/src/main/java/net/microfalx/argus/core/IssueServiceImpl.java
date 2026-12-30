package net.microfalx.argus.core;

import net.microfalx.argus.api.*;
import net.microfalx.lang.ClassUtils;
import net.microfalx.lang.Initializable;
import net.microfalx.lang.TimeUtils;
import net.microfalx.lang.Timestampable;
import net.microfalx.metrics.statistics.Direction;
import net.microfalx.metrics.statistics.MutableStatisticalSummary;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;
import net.microfalx.service.api.Logger;
import net.microfalx.service.api.Service;
import net.microfalx.store.api.Query;
import net.microfalx.store.api.Store;
import net.microfalx.store.api.StoreService;
import net.microfalx.threadpool.Trigger;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.Collections.unmodifiableCollection;
import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.ClassUtils.resolveProviderInstances;
import static net.microfalx.lang.CollectionUtils.immutableCollection;

public class IssueServiceImpl extends AbstractService implements IssueService, Initializable {

    private static final Logger LOGGER = Logger.get(IssueServiceImpl.class);

    // pending issues & alerts, waiting to be forwarded to listeners
    private final Queue<Issue> issues = new ConcurrentLinkedQueue<>();
    private final Queue<Alert> alerts = new ConcurrentLinkedQueue<>();

    // active (not acknowledged) issues & alerts
    private final Map<String, Issue> activeIssues = new ConcurrentHashMap<>();
    private final Map<String, Alert> activeAlerts = new ConcurrentHashMap<>();

    private volatile Store<Issue, String> issueStore;
    private volatile Store<Alert, String> alertStore;
    private volatile boolean storesInitialized;
    private volatile boolean ready;
    private boolean storesInitializing;
    private final Object lock = new Object();

    private volatile Collection<IssueListener> listeners = Collections.emptyList();
    private final Collection<IssueListener> registeredListeners = new CopyOnWriteArraySet<>();
    private final Collection<IssueListener> classPathListeners = new CopyOnWriteArraySet<>();

    private final Map<Alert.Severity, TrendStatisticalSummary> alertSummaries = new ConcurrentHashMap<>();
    private final Map<Issue.Type, TrendStatisticalSummary> issueSummaries = new ConcurrentHashMap<>();

    public static IssueService getInstance() {
        return Service.lookup(IssueService.class);
    }

    @Override
    public Collection<IssueListener> getListeners() {
        return immutableCollection(listeners);
    }

    @Override
    public void register(IssueListener listener) {
        requireNonNull(listener);
        initializeListener(listener);
        registeredListeners.add(listener);
        LOGGER.debug("Register notification listener - {}", ClassUtils.getName(listener));
        updateListeners();
    }

    @Override
    public void unregister(IssueListener listener) {
        requireNonNull(listener);
        registeredListeners.remove(listener);
        LOGGER.debug("Unregister notification listener - {}", ClassUtils.getName(listener));
        updateListeners();
    }

    @Override
    public Collection<Issue> getPendingIssues() {
        return unmodifiableCollection(issues);
    }

    @Override
    public void register(Issue issue) {
        requireNonNull(issue);
        issues.offer(issue);
    }

    @Override
    public Collection<Issue> getActiveIssues() {
        return immutableCollection(activeIssues.values());
    }

    @Override
    public Collection<Issue> getIssues(LocalDateTime start, LocalDateTime end) {
        requireNonNull(start);
        requireNonNull(end);
        Store<Issue, String> store = getIssueStore();
        if (store == null) return filterByTime(activeIssues.values(), start, end);
        return store.list(Query.<Issue>builder().start(start).end(end).build());
    }

    @Override
    public Issue getIssue(String id) {
        requireNonNull(id);
        Issue issue = activeIssues.get(id);
        return issue != null ? issue : findStoredIssue(id);
    }

    @Override
    public long acknowledgeIssues() {
        long count;
        Store<Issue, String> store = getIssueStore();
        if (store != null) {
            // issues are immutable, so collect the acknowledged copies and store them after the walk
            Collection<Issue> acknowledged = new ArrayList<>();
            store.walk(createAcknowledgeQuery(), issue -> {
                if (!issue.isAcknowledged()) acknowledged.add(issue.withAcknowledged(true));
                return true;
            });
            acknowledged.forEach(this::storeIssue);
            count = acknowledged.size();
        } else {
            count = activeIssues.size();
        }
        activeIssues.clear();
        LOGGER.debug("Acknowledged {} issues", count);
        return count;
    }

    @Override
    public boolean acknowledgeIssue(String id) {
        requireNonNull(id);
        Issue issue = activeIssues.remove(id);
        if (issue == null) issue = findStoredIssue(id);
        if (issue == null || issue.isAcknowledged()) return false;
        storeIssue(issue.withAcknowledged(true));
        return true;
    }

    @Override
    public long clearIssues() {
        Store<Issue, String> store = getIssueStore();
        long count = store != null ? store.clear() : activeIssues.size();
        activeIssues.clear();
        return count;
    }

    @Override
    public Collection<Alert> getPendingAlerts() {
        return unmodifiableCollection(alerts);
    }

    @Override
    public void register(Alert alert) {
        requireNonNull(alert);
        alerts.offer(alert);
    }

    @Override
    public void register(LoggerEvent event) {
        requireNonNull(event);
        if (event.isLowerThanWarnSeverity()) return;
        Alert alert = getOrCreateAlert(event);
        alert.update(event);
        storeAlert(alert);
    }

    @Override
    public Collection<Alert> getActiveAlerts() {
        return immutableCollection(activeAlerts.values());
    }

    @Override
    public Collection<Alert> getAlerts(LocalDateTime start, LocalDateTime end) {
        requireNonNull(start);
        requireNonNull(end);
        Store<Alert, String> store = getAlertStore();
        if (store == null) return filterByTime(activeAlerts.values(), start, end);
        return store.list(Query.<Alert>builder().start(start).end(end).build());
    }

    @Override
    public Alert getAlert(String id) {
        requireNonNull(id);
        Alert alert = activeAlerts.get(id);
        return alert != null ? alert : findStoredAlert(id);
    }

    @Override
    public long acknowledgeAlerts() {
        AtomicLong count = new AtomicLong();
        Store<Alert, String> store = getAlertStore();
        if (store != null) {
            store.update(createAcknowledgeQuery(), alert -> {
                if (alert.isAcknowledged()) return null;
                alert.acknowledge();
                count.incrementAndGet();
                return true;
            });
        } else {
            count.set(activeAlerts.size());
        }
        activeAlerts.clear();
        LOGGER.debug("Acknowledged {} alerts", count);
        return count.get();
    }

    @Override
    public boolean acknowledgeAlert(String id) {
        requireNonNull(id);
        Alert alert = activeAlerts.remove(id);
        if (alert == null) alert = findStoredAlert(id);
        if (alert == null || alert.isAcknowledged()) return false;
        alert.acknowledge();
        storeAlert(alert);
        return true;
    }

    @Override
    public long clearAlerts() {
        Store<Alert, String> store = getAlertStore();
        long count = store != null ? store.clear() : activeAlerts.size();
        activeAlerts.clear();
        return count;
    }

    @Override
    public TrendStatisticalSummary getTrend(Failure.Severity severity, Failure.Type type) {
        requireNonNull(severity);
        requireNonNull(type);
        Map<Failure.Type, TrendStatisticalSummary> trends = severity == Failure.Severity.ERROR
                ? Failure.getTypeErrorsTrend() : Failure.getTypeWarningsTrend();
        return trends.getOrDefault(type, EMPTY_TREND);
    }

    @Override
    public TrendStatisticalSummary getTrend(Alert.Severity severity) {
        requireNonNull(severity);
        return doGetTrend(severity);
    }

    @Override
    public TrendStatisticalSummary getTrend(Issue.Type type) {
        requireNonNull(type);
        return doGetTrend(type);
    }

    @Override
    public void initialize(Object... context) {
        discoverListeners();
        updateListeners();
    }

    @Override
    public void start() {
        // nothing to start
    }

    @Override
    public void ready() {
        registerTasks();
    }

    private void fireIssue(Issue issue) {
        report(Metric.EVENT_OUT);
        for (IssueListener listener : listeners) {
            listener.onIssue(issue);
        }
    }

    private void fireAlert(Alert alert) {
        report(Metric.EVENT_OUT);
        for (IssueListener listener : listeners) {
            listener.onAlert(alert);
        }
    }

    private void discoverListeners() {
        LOGGER.debug("Discover listeners");
        for (IssueListener listener : resolveProviderInstances(IssueListener.class)) {
            LOGGER.debug(" - {}", ClassUtils.getName(listener));
            initializeListener(listener);
            classPathListeners.add(listener);
        }
        LOGGER.debug("Discovered {} listeners", classPathListeners.size());
    }

    private void updateListeners() {
        Collection<IssueListener> updatedListeners = new ArrayList<>(classPathListeners);
        updatedListeners.addAll(registeredListeners);
        this.listeners = updatedListeners;
    }

    private void initializeListener(IssueListener listener) {
        if (listener instanceof Initializable) {
            ((Initializable) listener).initialize();
        }
    }

    private void registerTasks() {
        getThreadPool().submit(new AcknowledgeTask());
        getThreadPool().schedule(new IssueProcessorWorker(), Trigger.fixedDelay(Duration.ofSeconds(5)));
        getThreadPool().schedule(new AlertProcessorWorker(), Trigger.fixedDelay(Duration.ofSeconds(5)));
    }

    private Store<Issue, String> getIssueStore() {
        if (issueStore == null) initializeStores();
        return issueStore;
    }

    private Store<Alert, String> getAlertStore() {
        if (alertStore == null) initializeStores();
        return alertStore;
    }

    /**
     * Registers the stores on first use.
     * <p>
     * Registering a store might log events, which come back as alerts (through the logger service), so a
     * re-entrant call (same thread) returns without stores and the caller falls back to the in-memory state.
     */
    private void initializeStores() {
        if (storesInitialized) return;
        synchronized (lock) {
            if (storesInitialized || storesInitializing) return;
            storesInitializing = true;
            try {
                StoreService storeService = StoreService.getInstance();
                issueStore = storeService.register(Store.Options.create(ISSUE_STORE, "Issue"));
                alertStore = storeService.register(Store.Options.create(ALERT_STORE, "Alert"));
            } catch (Throwable e) {
                LOGGER.atError().setCause(e).log("Failed to register issue & alert stores, use in-memory state");
            } finally {
                storesInitializing = false;
                storesInitialized = true;
            }
        }
    }

    private void trackIssue(Issue issue) {
        Issue tracked;
        if (activeIssues.size() >= MAX_ACTIVE_ISSUES && !activeIssues.containsKey(issue.getId())) {
            tracked = mergeIssue(findStoredIssue(issue.getId()), issue);
        } else {
            tracked = activeIssues.compute(issue.getId(), (id, existing) ->
                    mergeIssue(existing != null ? existing : findStoredIssue(id), issue));
        }
        storeIssue(tracked);
    }

    private Issue mergeIssue(Issue existing, Issue issue) {
        return existing != null ? existing.merge(issue) : issue;
    }

    private Alert getOrCreateAlert(LoggerEvent event) {
        return activeAlerts.computeIfAbsent(event.getCorrelationId(), id -> {
            Alert alert = findStoredAlert(id);
            if (alert == null) alert = Alert.builder().id(id).build();
            return alert;
        });
    }

    private void processIssue(Issue issue) {
        trackIssue(issue);
        report(Service.Metric.EVENT_IN);
        TrendStatisticalSummary summary = doGetTrend(issue.getType());
        ((MutableStatisticalSummary) summary).add(1);
    }

    private void processAlert(Alert alert) {
        activeAlerts.put(alert.getId(), alert);
        storeAlert(alert);
        report(Service.Metric.EVENT_IN);
        TrendStatisticalSummary summary = doGetTrend(alert.getSeverity());
        ((MutableStatisticalSummary) summary).add(1);
    }

    private Issue findStoredIssue(String id) {
        Store<Issue, String> store = getIssueStore();
        try {
            return store != null ? store.find(id) : null;
        } catch (Throwable e) {
            LOGGER.debug("Failed to find issue '{}' in internal storage", id);
            return null;
        }
    }

    private Alert findStoredAlert(String id) {
        Store<Alert, String> store = getAlertStore();
        try {
            return store != null ? store.find(id) : null;
        } catch (Throwable e) {
            LOGGER.debug("Failed to find alert '{}' in internal storage", id);
            return null;
        }
    }

    private void storeIssue(Issue issue) {
        Store<Issue, String> store = getIssueStore();
        if (store == null) return;
        try {
            store.add(issue);
        } catch (Throwable e) {
            LOGGER.debug("Failed to store issue '{}' to internal storage", issue);
        }
    }

    private void storeAlert(Alert alert) {
        Store<Alert, String> store = getAlertStore();
        if (store == null) return;
        try {
            store.add(alert);
        } catch (Throwable e) {
            // keep it at debug, a warning would create another alert
            LOGGER.debug("Failed to store alert '{}' to internal storage", alert);
        }
    }

    private <T> Query<T> createAcknowledgeQuery() {
        return Query.<T>builder().start(LocalDateTime.now().minus(ACKNOWLEDGE_WINDOW)).build();
    }

    private <T extends Timestampable<LocalDateTime>> Collection<T> filterByTime(Collection<T> items,
                                                                                LocalDateTime start, LocalDateTime end) {
        return items.stream().filter(item -> TimeUtils.isBetween(item.getModifiedAt(), start, end)).toList();
    }

    private void expireIssues() {
        LocalDateTime threshold = LocalDateTime.now().minus(ISSUE_RETENTION);
        activeIssues.values().removeIf(issue -> issue.getModifiedAt().isBefore(threshold));
    }

    private static TrendStatisticalSummary createTrend() {
        return new TimeWindowStatisticalSummary(Health.METRICS_WINDOW).setDirection(Direction.LOWER_IS_BETTER);
    }

    private TrendStatisticalSummary doGetTrend(Alert.Severity severity) {
        requireNonNull(severity);
        return alertSummaries.computeIfAbsent(severity, key -> createTrend());
    }

    private TrendStatisticalSummary doGetTrend(Issue.Type type) {
        requireNonNull(type);
        return issueSummaries.computeIfAbsent(type, key -> createTrend());
    }

    /**
     * Acknowledges the issues & alerts left from a previous run (the active state is not persisted).
     */
    private class AcknowledgeTask implements Runnable {

        @Override
        public void run() {
            acknowledgeIssues();
            acknowledgeAlerts();
        }
    }

    private class IssueProcessorWorker implements Runnable {

        @Override
        public void run() {
            expireIssues();
            for (; ; ) {
                Issue issue = issues.poll();
                if (issue != null) {
                    processIssue(issue);
                    fireIssue(issue);
                } else {
                    break;
                }
            }
        }
    }

    private class AlertProcessorWorker implements Runnable {

        @Override
        public void run() {
            for (; ; ) {
                Alert alert = alerts.poll();
                if (alert != null) {
                    processAlert(alert);
                    fireAlert(alert);
                } else {
                    break;
                }
            }
        }
    }

    private static final TrendStatisticalSummary EMPTY_TREND = createTrend();
    private static final int MAX_ACTIVE_ISSUES = 1000;
    private static final Duration ISSUE_RETENTION = Duration.ofHours(24);
    private static final Duration ACKNOWLEDGE_WINDOW = Duration.ofDays(7);

    static final String ISSUE_STORE = "issue";
    static final String ALERT_STORE = "alert";
}
