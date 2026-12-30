package net.microfalx.argus.core;

import net.microfalx.argus.api.Alert;
import net.microfalx.argus.api.Issue;
import net.microfalx.argus.api.IssueService;
import net.microfalx.argus.api.LoggerEvent;
import net.microfalx.metrics.statistics.Direction;
import net.microfalx.service.api.ServiceLocator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class IssueServiceImplTest {

    private IssueService issueService;

    @BeforeEach
    void setup() {
        ServiceLocator.getInstance().shutdown();
        issueService = IssueService.getInstance();
        issueService.clearIssues();
        issueService.clearAlerts();
    }

    @Test
    void getInstance() {
        IssueService instance = IssueService.getInstance();
        assertNotNull(instance);
    }

    @Test
    void issues() {
        Issue.create(Issue.Type.CONNECTIVITY, "Database", "Database is not reachable")
                .register();
        assertEquals(1, issueService.getPendingIssues().size());
    }

    @Test
    void trendDirection() {
        assertEquals(Direction.LOWER_IS_BETTER, issueService.getTrend(Issue.Type.CONNECTIVITY).getDirection());
        assertEquals(Direction.LOWER_IS_BETTER, issueService.getTrend(Alert.Severity.ERROR).getDirection());
    }

    @Test
    void activeIssuesAreMergedAndAcknowledged() {
        Issue database = Issue.create(Issue.Type.CONNECTIVITY, "Database", "Database is not reachable");
        database.register();
        database.register();
        Issue cache = Issue.create(Issue.Type.CAPACITY, "Cache", "Cache is full");
        cache.register();

        assertEquals(2, issueService.getActiveIssues().size());
        assertEquals(2, issueService.getIssue(database.getId()).getTotalOccurrences());
        assertEquals(2, issueService.getIssue(database.getId()).getPendingOccurrences());

        assertTrue(issueService.acknowledgeIssue(database.getId()));
        assertFalse(issueService.acknowledgeIssue(database.getId()));
        assertEquals(1, issueService.getActiveIssues().size());

        // still available from the store, but acknowledged
        Issue stored = issueService.getIssue(database.getId());
        assertNotNull(stored);
        assertTrue(stored.isAcknowledged());
        assertEquals(2, stored.getTotalOccurrences());
        assertEquals(0, stored.getPendingOccurrences());
        assertNotNull(stored.getAcknowledgedAt());

        assertEquals(1, issueService.acknowledgeIssues());
        assertTrue(issueService.getActiveIssues().isEmpty());
        assertTrue(issueService.getIssue(cache.getId()).isAcknowledged());
    }

    @Test
    void acknowledgedIssueIsReopenedByNewOccurrence() {
        Issue database = Issue.create(Issue.Type.CONNECTIVITY, "Database", "Database is not reachable");
        database.register();
        assertTrue(issueService.acknowledgeIssue(database.getId()));

        database.register();

        Issue active = issueService.getIssue(database.getId());
        assertFalse(active.isAcknowledged());
        assertEquals(2, active.getTotalOccurrences());
        assertEquals(1, active.getPendingOccurrences());
        assertEquals(1, issueService.getActiveIssues().size());
    }

    @Test
    void issuesByTimeRange() {
        Issue.create(Issue.Type.CONNECTIVITY, "Database", "Database is not reachable").register();
        Issue.create(Issue.Type.CAPACITY, "Cache", "Cache is full").register();

        LocalDateTime now = LocalDateTime.now();
        assertEquals(2, issueService.getIssues(now.minusMinutes(1), now.plusMinutes(1)).size());
        assertTrue(issueService.getIssues(now.minusDays(2), now.minusDays(1)).isEmpty());
    }

    @Test
    void clearIssues() {
        Issue database = Issue.create(Issue.Type.CONNECTIVITY, "Database", "Database is not reachable");
        database.register();

        assertEquals(1, issueService.clearIssues());
        assertTrue(issueService.getActiveIssues().isEmpty());
    }

    @Test
    void lowSeverityEventsDoNotCreateAlerts() {
        issueService.register(createEvent("info", LoggerEvent.Level.INFO));

        assertNull(issueService.getAlert("info"));
        assertTrue(issueService.getActiveAlerts().isEmpty());
    }

    @Test
    void activeAlertsAreAggregatedAndAcknowledged() {
        issueService.register(createEvent("warn", LoggerEvent.Level.WARN));
        issueService.register(createEvent("warn", LoggerEvent.Level.WARN));
        issueService.register(createEvent("error", LoggerEvent.Level.ERROR));

        assertEquals(2, issueService.getActiveAlerts().size());
        Alert warn = issueService.getAlert("warn");
        assertEquals(2, warn.getTotalOccurrences());
        assertEquals(2, warn.getPendingOccurrences());
        assertFalse(warn.isAcknowledged());
        assertNull(warn.getAcknowledgedAt());

        assertTrue(issueService.acknowledgeAlert("warn"));
        assertFalse(issueService.acknowledgeAlert("warn"));
        assertEquals(1, issueService.getActiveAlerts().size());

        // still available from the store, but acknowledged
        Alert stored = issueService.getAlert("warn");
        assertNotNull(stored);
        assertTrue(stored.isAcknowledged());
        assertEquals(0, stored.getPendingOccurrences());
        assertNotNull(stored.getAcknowledgedAt());

        assertEquals(1, issueService.acknowledgeAlerts());
        assertTrue(issueService.getActiveAlerts().isEmpty());
        assertTrue(issueService.getAlert("error").isAcknowledged());
    }

    @Test
    void acknowledgedAlertIsReopenedByNewEvent() {
        issueService.register(createEvent("warn", LoggerEvent.Level.WARN));
        assertTrue(issueService.acknowledgeAlert("warn"));

        issueService.register(createEvent("warn", LoggerEvent.Level.WARN));

        Alert active = issueService.getAlert("warn");
        assertFalse(active.isAcknowledged());
        assertNotNull(active.getAcknowledgedAt());
        assertEquals(2, active.getTotalOccurrences());
        assertEquals(1, active.getPendingOccurrences());
        assertEquals(1, issueService.getActiveAlerts().size());
    }

    @Test
    void alertsByTimeRange() {
        issueService.register(createEvent("warn", LoggerEvent.Level.WARN));
        issueService.register(createEvent("error", LoggerEvent.Level.ERROR));

        LocalDateTime now = LocalDateTime.now();
        assertEquals(2, issueService.getAlerts(now.minusMinutes(1), now.plusMinutes(1)).size());
        assertTrue(issueService.getAlerts(now.minusDays(2), now.minusDays(1)).isEmpty());
    }

    @Test
    void clearAlerts() {
        issueService.register(createEvent("error", LoggerEvent.Level.ERROR));

        assertEquals(1, issueService.clearAlerts());
        assertTrue(issueService.getActiveAlerts().isEmpty());
    }

    private LoggerEvent createEvent(String correlationId, LoggerEvent.Level level) {
        return LoggerEvent.builder()
                .name(getClass().getName())
                .timestamp(System.currentTimeMillis())
                .sequenceNumber(System.nanoTime())
                .threadName(Thread.currentThread().getName())
                .level(level)
                .message("Event for " + correlationId)
                .correlationId(correlationId)
                .build();
    }

}
