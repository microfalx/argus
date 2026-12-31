package net.microfalx.argus.api;

import net.microfalx.lang.RichText;
import net.microfalx.metrics.statistics.CounterStatisticalSummary;
import net.microfalx.metrics.statistics.Trend;
import net.microfalx.service.api.Service;
import org.slf4j.event.Level;

import java.io.File;
import java.util.Collection;
import java.util.Optional;

/**
 * A service responsible to track log entries and report them.
 */
public interface LoggerService extends Service {

    static LoggerService getInstance() {
        return Service.lookup(LoggerService.class);
    }

    /**
     * Returns the settings.
     *
     * @return a non-null instance
     */
    LoggerSettings getSettings();

    /**
     * Changes the settings.
     *
     * @param settings a new settings
     */
    void setSettings(LoggerSettings settings);

    /**
     * Returns registered notification listeners.
     * <p>
     * The complete list is based on listeners discovered from class path and those registered
     * with {@link #register(LoggerListener)} .
     *
     * @return a non-null collection
     */
    Collection<LoggerListener> getListeners();

    /**
     * Return the logging directory, if enabled.
     * <p>
     * If the logging directory is not enabled, the file appenders are not created.
     *
     * @return a non-null instance
     */
    Optional<File> getDirectory();

    /**
     * Registers a listener.
     *
     * @param listener the listener
     */
    void register(LoggerListener listener);

    /**
     * Unregisters a listener.
     *
     * @param listener the listener
     */
    void unregister(LoggerListener listener);

    /**
     * Returns the last N configured logger events.
     *
     * @return a non-null instance
     */
    Collection<LoggerEvent> getLoggerEvents();

    /**
     * Returns the trend of the warning events.
     *
     * @return a non-null instance
     */
    CounterStatisticalSummary getWarningTrend();

    /**
     * Returns the trend of the error events.
     *
     * @return a non-null instance
     */
    CounterStatisticalSummary getErrorTrend();

    /**
     * Returns a report of the logger events at a given level.
     *
     * @param level  the level
     * @param format the format of the report
     * @return a non-null instance
     */
    String getReport(Level level, RichText.Format format);

    /**
     * Returns a report of the warning events.
     *
     * @param format the format of the report
     * @return a non-null instance
     */
    String getWarningReport(RichText.Format format);

    /**
     * Returns a report of the error events.
     *
     * @param format the format of the report
     * @return a non-null instance
     */
    String getErrorReport(RichText.Format format);

    /**
     * Returns the counts of the warning events at startup, 5m, 1h and 24h intervals.
     * <p>
     * This is similar to the server load average, but for warning events.
     *
     * @return a non-null instance
     */
    int[] getWarningCounts();

    /**
     * Returns the counts of the error events at startup, 5m, 1h and 24h intervals.
     * <p>
     * This is similar to the server load average, but for error events.
     *
     * @return a non-null instance
     */
    int[] getErrorCounts();

    /**
     * Returns the trends of the warning events over the 5m, 1h and 24h intervals.
     * <p>
     * Unlike {@link #getWarningCounts()}, there is no trend for the startup. More events are considered worse.
     * A trend is {@link Trend#UNKNOWN} until enough of the interval has elapsed.
     *
     * @return a non-null instance
     */
    Trend[] getWarningTrends();

    /**
     * Returns the trends of the error events over the 5m, 1h and 24h intervals.
     * <p>
     * Unlike {@link #getErrorCounts()}, there is no trend for the startup. More events are considered worse.
     * A trend is {@link Trend#UNKNOWN} until enough of the interval has elapsed.
     *
     * @return a non-null instance
     */
    Trend[] getErrorTrends();

    /**
     * Registers the loggers.
     */
    void register();

    /**
     * Clears all alerts (through {@link IssueService#clearAlerts()}) and logger events tracked by listeners.
     *
     * @return the number of cleared alerts and logger events
     */
    long clear();

    /**
     * Acknowledges pending alerts (through {@link IssueService#acknowledgeAlerts()}) and logger events tracked
     * by listeners.
     *
     * @return the number of acknowledged alerts and logger events
     */
    long acknowledge();
}
