package net.microfalx.argus.api;

import net.microfalx.metrics.statistics.TrendStatisticalSummary;
import net.microfalx.service.api.Service;

import java.time.LocalDateTime;
import java.util.Collection;

/**
 * A service tracking the issues and alerts of the current process.
 * <p>
 * Issues and alerts are handled the same way: they are aggregated by their identifier, stored in a local
 * store and stay active until they are acknowledged.
 */
public interface IssueService extends Service {

    static IssueService getInstance() {
        return Service.lookup(IssueService.class);
    }

    /**
     * Returns registered notification listeners.
     * <p>
     * The complete list is based on listeners discovered from class path and those registered
     * with {@link #register(IssueListener)} .
     *
     * @return a non-null collection
     */
    Collection<IssueListener> getListeners();

    /**
     * Registers a listener.
     *
     * @param listener the listener
     */
    void register(IssueListener listener);

    /**
     * Unregisters a listener.
     *
     * @param listener the listener
     */
    void unregister(IssueListener listener);

    /**
     * Returns pending issues (registered, but not yet forwarded to listeners).
     *
     * @return a non-null instance
     */
    Collection<Issue> getPendingIssues();

    /**
     * Registers a new issue.
     * <p>
     * The issue is merged with the active (or stored) issue with the same identifier, stored and forwarded
     * to listeners.
     *
     * @param issue the issue
     */
    void register(Issue issue);

    /**
     * Returns active issues, aggregated by their identifier.
     * <p>
     * An issue stays active until it is acknowledged (or it is not detected again for a while), so this
     * collection reflects the current problems of the process. Unlike {@link #getPendingIssues()}, an issue
     * registered multiple times is merged into a single instance.
     *
     * @return a non-null instance
     */
    Collection<Issue> getActiveIssues();

    /**
     * Returns the stored issues modified in a given time interval.
     *
     * @param start the start time
     * @param end   the end time
     * @return a non-null instance
     */
    Collection<Issue> getIssues(LocalDateTime start, LocalDateTime end);

    /**
     * Returns an issue (active or stored) by its identifier.
     *
     * @param id the issue identifier
     * @return the issue, null if it does not exist
     */
    Issue getIssue(String id);

    /**
     * Acknowledges all active issues.
     *
     * @return the number of acknowledged issues
     */
    long acknowledgeIssues();

    /**
     * Acknowledges an issue.
     *
     * @param id the issue identifier
     * @return {@code true} if the issue was not acknowledged and it was acknowledged, {@code false} otherwise
     */
    boolean acknowledgeIssue(String id);

    /**
     * Removes all issues (active and stored).
     *
     * @return the number of removed issues
     */
    long clearIssues();

    /**
     * Returns pending alerts (registered, but not yet forwarded to listeners).
     *
     * @return a non-null instance
     */
    Collection<Alert> getPendingAlerts();

    /**
     * Registers a new alert.
     * <p>
     * The alert replaces the active alert with the same identifier, it is stored and forwarded to listeners.
     *
     * @param alert the alert
     */
    void register(Alert alert);

    /**
     * Registers a logger event.
     * <p>
     * Events with a severity of {@link LoggerEvent.Level#WARN} or higher are aggregated (by correlation
     * identifier) into an alert, which is stored. Events with a lower severity are ignored.
     *
     * @param event the logger event
     */
    void register(LoggerEvent event);

    /**
     * Returns active alerts, aggregated by their identifier.
     *
     * @return a non-null instance
     */
    Collection<Alert> getActiveAlerts();

    /**
     * Returns the stored alerts modified in a given time interval.
     *
     * @param start the start time
     * @param end   the end time
     * @return a non-null instance
     */
    Collection<Alert> getAlerts(LocalDateTime start, LocalDateTime end);

    /**
     * Returns an alert (active or stored) by its identifier.
     *
     * @param id the alert identifier
     * @return the alert, null if it does not exist
     */
    Alert getAlert(String id);

    /**
     * Acknowledges all active alerts.
     *
     * @return the number of acknowledged alerts
     */
    long acknowledgeAlerts();

    /**
     * Acknowledges an alert.
     *
     * @param id the alert identifier
     * @return {@code true} if the alert was not acknowledged and it was acknowledged, {@code false} otherwise
     */
    boolean acknowledgeAlert(String id);

    /**
     * Removes all alerts (active and stored).
     *
     * @return the number of removed alerts
     */
    long clearAlerts();

    /**
     * Returns a statistical summary of the trend of the failures with the given severity.
     *
     * @param severity the severity
     * @return a non-null instance
     */
    TrendStatisticalSummary getTrend(Failure.Severity severity, Failure.Type type);

    /**
     * Returns a statistical summary of the trend of the alerts with the given severity.
     *
     * @param severity the severity
     * @return a non-null instance
     */
    TrendStatisticalSummary getTrend(Alert.Severity severity);

    /**
     * Returns a statistical summary of the trend of the issues with the given type.
     *
     * @param type the issue type
     * @return a non-null instance
     */
    TrendStatisticalSummary getTrend(Issue.Type type);
}
