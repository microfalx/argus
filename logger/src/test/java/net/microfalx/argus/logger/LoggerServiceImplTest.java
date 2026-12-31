package net.microfalx.argus.logger;

import net.microfalx.argus.api.*;
import net.microfalx.lang.Initializable;
import net.microfalx.metrics.statistics.Trend;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class LoggerServiceImplTest {

    private LoggerServiceImpl loggerService;

    @BeforeEach
    void setup() {
        loggerService = new LoggerServiceImpl();
        loggerService.initialize();
        loggerService.clear();
    }

    @Test
    void serviceLocator() {
        assertNotNull(LoggerService.getInstance());
    }

    @Test
    void initialize() {
        assertNotNull(IssueService.getInstance().getActiveAlerts());
        assertNotNull(loggerService.getListeners());
    }

    @Test
    void register() {
        loggerService.register();
        assertNotNull(IssueService.getInstance().getActiveAlerts());
        assertNotNull(loggerService.getListeners());
    }

    @Test
    void getAppenders() {
        loggerService.register();
        assertEquals(2, loggerService.getAppenders().size());
    }

    @Test
    void registerAndUnregisterListener() {
        CountingListener listener = new CountingListener();
        loggerService.register(listener);
        assertTrue(loggerService.getListeners().contains(listener));

        loggerService.unregister(listener);
        assertFalse(loggerService.getListeners().contains(listener));
    }

    @Test
    void registerInitializableListener() {
        InitializableListener listener = new InitializableListener();
        loggerService.register(listener);

        assertTrue(listener.initialized.get());
    }

    @Test
    void infoEventDoesNotCreateAlert() {
        String id = "info-" + System.nanoTime();
        loggerService.onEvent(createEvent(id, LoggerEvent.Level.INFO));

        assertNull(IssueService.getInstance().getAlert(id));
    }

    @Test
    void warnEventCreatesAlert() {
        String id = "warn-" + System.nanoTime();
        loggerService.onEvent(createEvent(id, LoggerEvent.Level.WARN));

        Alert alert = IssueService.getInstance().getAlert(id);
        assertNotNull(alert);
        assertEquals(id, alert.getId());
        assertFalse(alert.isAcknowledged());
        assertEquals(1, alert.getPendingOccurrences());
    }

    @Test
    void acknowledgeUpdatesAlertAndIncludesListenerCount() {
        String id = "ack-" + System.nanoTime();
        loggerService.onEvent(createEvent(id, LoggerEvent.Level.ERROR));
        CountingListener listener = new CountingListener();
        listener.acknowledgeCount = 3;
        loggerService.register(listener);

        long count = loggerService.acknowledge();

        assertTrue(count >= 4);
        Alert alert = IssueService.getInstance().getAlert(id);
        assertNotNull(alert);
        assertTrue(alert.isAcknowledged());
        assertEquals(0, alert.getPendingOccurrences());
    }

    @Test
    void clearIncludesListenerCountAndRemovesCachedAlerts() {
        String id = "clear-" + System.nanoTime();
        loggerService.onEvent(createEvent(id, LoggerEvent.Level.ERROR));
        CountingListener listener = new CountingListener();
        listener.clearCount = 5;
        loggerService.register(listener);

        long count = loggerService.clear();

        assertTrue(count >= 6);
        assertTrue(IssueService.getInstance().getActiveAlerts().isEmpty());
    }

    @Test
    void warningsAndErrorsAreCountedSeparately() {
        int warnings = loggerService.getWarningCounts()[3];
        int errors = loggerService.getErrorCounts()[3];
        loggerService.onEvent(createEvent("count-1-" + System.nanoTime(), LoggerEvent.Level.WARN));
        loggerService.onEvent(createEvent("count-2-" + System.nanoTime(), LoggerEvent.Level.WARN));
        loggerService.onEvent(createEvent("count-3-" + System.nanoTime(), LoggerEvent.Level.ERROR));
        loggerService.onEvent(createEvent("count-4-" + System.nanoTime(), LoggerEvent.Level.INFO));

        assertEquals(warnings + 2, loggerService.getWarningCounts()[3]);
        assertEquals(errors + 1, loggerService.getErrorCounts()[3]);
    }

    @Test
    void trendsAreUnknownAfterStart() {
        Trend[] unknown = {Trend.UNKNOWN, Trend.UNKNOWN, Trend.UNKNOWN};
        assertArrayEquals(unknown, loggerService.getWarningTrends());
        assertArrayEquals(unknown, loggerService.getErrorTrends());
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

    private static class CountingListener implements LoggerListener {

        private long acknowledgeCount;
        private long clearCount;

        @Override
        public void onEvent(LoggerEvent event) {
            // no-op in this test listener
        }

        @Override
        public long acknowledge() {
            return acknowledgeCount;
        }

        @Override
        public long clear() {
            return clearCount;
        }
    }

    private static class InitializableListener extends CountingListener implements Initializable {

        private final AtomicBoolean initialized = new AtomicBoolean();

        @Override
        public void initialize(Object... context) {
            initialized.set(true);
        }

    }

}