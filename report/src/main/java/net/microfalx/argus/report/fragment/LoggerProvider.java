package net.microfalx.argus.report.fragment;

import net.microfalx.argus.api.Alert;
import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.IssueService;
import net.microfalx.argus.api.LoggerService;
import net.microfalx.argus.report.*;
import net.microfalx.metrics.Series;
import net.microfalx.metrics.Value;
import net.microfalx.metrics.statistics.CounterStatisticalSummary;

import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;

@SuppressWarnings("unused")
@net.microfalx.lang.annotation.Provider
public class LoggerProvider extends AbstractFragmentProvider {

    private final TrendHelper trendHelper = new TrendHelper();
    private final ReportHelper reportHelper = new ReportHelper(null);

    @Override
    public Fragment create() {
        return Fragment.builder("Logger").template("logger")
                .icon("fa-regular fa-file-lines")
                .order(1000)
                .build();
    }

    @Override
    public void update(Template template) {
        super.update(template);
        template.addVariable("loggerHelper", this);
        template.addVariable("alerts", getAlerts());
        template.addVariable("pendingAlerts", getPendingAlerts());
    }

    /**
     * Returns the application alerts for a given time interval.
     *
     * @return a non-null instance
     */
    public Collection<Alert> getAlerts() {
        Report report = Report.current();
        return report.getAttribute("alerts", this::doGetAlerts);
    }

    /**
     * Returns the application alerts for a given time interval.
     *
     * @return a non-null instance
     */
    public Collection<Alert> getPendingAlerts() {
        Report report = Report.current();
        return report.getAttribute("alerts-pending", () -> doGetAlerts().stream().filter(e -> !e.isAcknowledged()).toList());
    }

    public Chart.PieChart<Integer> getAlertLevelPieChart(String id) {
        Chart.PieChart<Integer> chart = new Chart.PieChart<>(id, "Levels");
        chart.getLegend().setShow(false);
        trendHelper.aggregateInt(getPendingAlerts(), e -> reportHelper.toLabel(e.getLevel()),
                Alert::getPendingOccurrences).forEach(chart::add);
        return chart;
    }

    public Chart.PieChart<Integer> getAlertFailureTypePieChart(String id) {
        Chart.PieChart<Integer> chart = new Chart.PieChart<>(id, "Failure Types");
        chart.getLegend().setShow(false);
        trendHelper.aggregateInt(getPendingAlerts(), Alert::getFailureType, Alert::getPendingOccurrences)
                .forEach(chart::add);
        return chart;
    }

    public Chart.ColumnSeriesChart<Long, Float> getWarningTrendBarChart(String id) {
        Chart.ColumnSeriesChart<Long, Float> chart = new Chart.ColumnSeriesChart<>(id, "Warnings");
        chart.getLegend().setShow(false);
        chart.add(Chart.convert("Warnings", getWarningTrend()));
        return chart;
    }

    public Chart.ColumnSeriesChart<Long, Float> getErrorTrendBarChart(String id) {
        Chart.ColumnSeriesChart<Long, Float> chart = new Chart.ColumnSeriesChart<>(id, "Errors");
        chart.getLegend().setShow(false);
        chart.add(Chart.convert("Errors", getErrorTrend()));
        return chart;
    }

    private Collection<Alert> doGetAlerts() {
        Report report = Report.current();
        return IssueService.getInstance().getAlerts(report.getStartTime().toLocalDateTime(),
                report.getEndTime().toLocalDateTime());
    }

    private Series getWarningTrend() {
        synchronized (CounterStatisticalSummary.LOCK) {
            return aggregate(LoggerService.getInstance().getWarningTrend().getSeries("Warnings"));
        }
    }

    private Series getErrorTrend() {
        synchronized (CounterStatisticalSummary.LOCK) {
            return aggregate(LoggerService.getInstance().getErrorTrend().getSeries("Errors"));
        }
    }

    /**
     * Sums the counts over {@link Health#METRICS_WINDOW}, the counters are too detailed for a chart which covers a day.
     */
    static Series aggregate(Series series) {
        long window = Health.METRICS_WINDOW.toMillis();
        Map<Long, Float> counts = new TreeMap<>();
        for (Value value : series.getValues()) {
            long timestamp = value.getTimestamp() - value.getTimestamp() % window;
            counts.merge(timestamp, value.asFloat(), Float::sum);
        }
        return Series.create(series.getName(), counts.entrySet().stream()
                .map(entry -> Value.create(entry.getKey(), entry.getValue())).toList());
    }
}
