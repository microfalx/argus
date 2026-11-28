package net.microfalx.argus.api;

import com.google.common.util.concurrent.AbstractService;
import net.microfalx.lang.annotation.Provider;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Provider
public class IssueServiceImpl extends AbstractService implements IssueService {

    @Override
    public Collection<IssueListener> getListeners() {
        return List.of();
    }

    @Override
    public void register(IssueListener listener) {

    }

    @Override
    public void unregister(IssueListener listener) {

    }

    @Override
    protected void doStart() {

    }

    @Override
    protected void doStop() {

    }

    @Override
    public Collection<Issue> getPendingIssues() {
        return List.of();
    }

    @Override
    public Collection<Alert> getPendingAlerts() {
        return List.of();
    }

    @Override
    public Collection<Issue> getActiveIssues() {
        return List.of();
    }

    @Override
    public Issue getIssue(String id) {
        return null;
    }

    @Override
    public Collection<Issue> getIssues(LocalDateTime start, LocalDateTime end) {
        return List.of();
    }

    @Override
    public long acknowledgeIssues() {
        return 0;
    }

    @Override
    public boolean acknowledgeIssue(String id) {
        return false;
    }

    @Override
    public long clearIssues() {
        return 0;
    }

    @Override
    public void register(LoggerEvent event) {

    }

    @Override
    public Collection<Alert> getActiveAlerts() {
        return List.of();
    }

    @Override
    public Collection<Alert> getAlerts(LocalDateTime start, LocalDateTime end) {
        return List.of();
    }

    @Override
    public Alert getAlert(String id) {
        return null;
    }

    @Override
    public long acknowledgeAlerts() {
        return 0;
    }

    @Override
    public boolean acknowledgeAlert(String id) {
        return false;
    }

    @Override
    public long clearAlerts() {
        return 0;
    }

    @Override
    public TrendStatisticalSummary getTrend(Failure.Severity severity, Failure.Type type) {
        return new TimeWindowStatisticalSummary();
    }

    @Override
    public TrendStatisticalSummary getTrend(Alert.Severity severity) {
        return new TimeWindowStatisticalSummary();
    }

    @Override
    public TrendStatisticalSummary getTrend(Issue.Type type) {
        return new TimeWindowStatisticalSummary();
    }

    @Override
    public void register(Issue issue) {

    }

    @Override
    public void register(Alert alert) {

    }
}
