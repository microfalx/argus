package net.microfalx.argus.api;

import net.microfalx.metrics.SeriesStore;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Set;

/**
 * A service responsible to calculate the health of the service.
 */
public interface HealthService extends net.microfalx.service.api.Service, HealthProvider {

    static HealthService getInstance() {
        return net.microfalx.service.api.Service.lookup(HealthService.class);
    }

    /**
     * Returns the health settings.
     *
     * @return a non-null instance
     */
    HealthSettings getSettings();

    /**
     * Changes the health settings.
     *
     * @param settings the new settings
     */
    void setSettings(HealthSettings settings);

    /**
     * Returns the service metadata.
     *
     * @return a non-null instance
     */
    Service getService();

    /**
     * Changes the service metadata.
     *
     * @param service the service metadata
     */
    void setService(Service service);

    /**
     * Returns the metrics store for health related metrics.
     *
     * @return a non-null instance
     */
    SeriesStore getStore();

    /**
     * Returns the last calculated score for a given resource type.
     * <p>
     * The health is calculated based on the registered contributors and thresholds.
     *
     * @return a non-null instance
     */
    Health getHealth(Resource.Type type);

    /**
     * Returns the resource for a given type.
     * <p>
     * The resource has the health and health trend calculated based on the registered
     * contributors and thresholds.
     *
     * @param type the type
     * @return a non-null instance
     */
    Resource getResource(Resource.Type type);

    /**
     * Returns the last calculated health for a given health type.
     *
     * @return a non-null instance
     */
    Health getHealth(Health.Type type);

    /**
     * Returns the summary tracking a given last calculated metric for a given service.
     *
     * @return a non-null instance
     */
    TrendStatisticalSummary getTrend(net.microfalx.service.api.Service service, net.microfalx.service.api.Service.Metric metric);

    /**
     * Returns the persisted health events (degradations and recoveries) of a given resource type.
     *
     * @param type the resource type
     * @return a non-null collection
     * @see Health.Event
     */
    Collection<Health.Event> getEvents(Resource.Type type);

    /**
     * Returns the persisted health events (degradations and recoveries) of a given resource type within a
     * time interval.
     *
     * @param type  the resource type
     * @param start the start of the interval, inclusive
     * @param end   the end of the interval, inclusive
     * @return a non-null collection
     * @see Health.Event
     */
    Collection<Health.Event> getEvents(Resource.Type type, LocalDateTime start, LocalDateTime end);

    /**
     * Returns the resources of all types.
     * @return a non-null instance
     */
    Collection<Resource> getResources();

    /**
     * Returns the resources of a given type.
     *
     * @return a non-null instance
     */
    Collection<Resource> getResources(Resource.Type type);

    /**
     * Returns registered health contributors.
     * <p>
     * The complete list is based on contributors discovered from class path and those registered
     * with {@link #register(HealthContributor)}.
     *
     * @return a non-null collection
     */
    Collection<HealthContributor> getContributors();

    /**
     * Returns registered thresholds.
     *
     * @return a non-null collection
     */
    Set<Thresholds> getThresholds();

    /**
     * Registers a  threshold.
     *
     * @param threshold the threshold
     */
    void register(Thresholds threshold);

    /**
     * Registers a new contributor.
     *
     * @param contributor the contributor
     */
    void register(HealthContributor contributor);

    /**
     * Unregisters a new contributor.
     *
     * @param contributor the contributor
     */
    void unregister(HealthContributor contributor);

    /**
     * Returns registered health listeners.
     * <p>
     * The complete list is based on listeners discovered from class path and those registered
     * with {@link #register(HealthListener)}.
     *
     * @return a non-null collection
     */
    Collection<HealthListener> getListeners();

    /**
     * Registers a new listener.
     *
     * @param listener the listener
     */
    void register(HealthListener listener);

    /**
     * Unregisters a listener.
     *
     * @param listener the listener
     */
    void unregister(HealthListener listener);

    /**
     * Returns the current state of the workloads: the work in flight now, and the work finished since the workload
     * was created (usually, since the process started).
     * <p>
     * The complete list is based on providers discovered from class path and those registered
     * with {@link #register(WorkloadProvider)}. If several workloads have the same identifier, only the first
     * one is returned.
     *
     * @return a non-null collection
     * @see #getTrend(Workload, Workload.Metric)
     */
    Collection<Workload> getWorkloads();

    /**
     * Returns the summary tracking a metric of a workload over the last {@link Health#METRICS_WINDOW}.
     * <p>
     * The metrics are sampled periodically. For the work in flight (active, waiting, queued) a sample is the value at
     * that time, so the mean is the average over the window. For the {@link Workload.Metric#isCumulative() cumulative}
     * metrics a sample is the number of units of work finished since the previous sample, so the sum is the number of
     * units of work finished during the window; the work finished before the first sample is not included.
     *
     * @param workload the workload
     * @param metric   the metric
     * @return a non-null instance, without values if there are no samples
     */
    TrendStatisticalSummary getTrend(Workload workload, Workload.Metric metric);

    /**
     * Registers a new workload provider.
     *
     * @param provider the provider
     */
    void register(WorkloadProvider provider);

    /**
     * Unregisters a workload provider.
     *
     * @param provider the provider
     */
    void unregister(WorkloadProvider provider);

    /**
     * Updates the health status of all resources.
     */
    void update();
}
