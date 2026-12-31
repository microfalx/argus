package net.microfalx.argus.logger;

import net.microfalx.argus.api.Health;
import net.microfalx.metrics.statistics.CounterStatisticalSummary;
import net.microfalx.metrics.statistics.Direction;
import net.microfalx.metrics.statistics.Trend;

import java.time.Duration;

/**
 * Tracks the trends of the logger events with a given severity, over the 5m, 1h and 24h intervals.
 * <p>
 * Each interval has its own buckets (1m, 5m and 1h), since the trend is based on the change between two buckets, which
 * is too small to be noticed when a long interval is split in many small buckets.
 */
class LoggerTrends {

    private final CounterStatisticalSummary[] counters = {
            create(Duration.ofMinutes(1), Health.METRICS_WINDOW),
            create(Duration.ofMinutes(5), Duration.ofHours(1)),
            create(Duration.ofHours(1), Duration.ofHours(24))
    };

    void increment() {
        synchronized (CounterStatisticalSummary.LOCK) {
            for (CounterStatisticalSummary counter : counters) {
                counter.increment();
            }
        }
    }

    Trend[] getTrends() {
        synchronized (CounterStatisticalSummary.LOCK) {
            Trend[] trends = new Trend[counters.length];
            for (int i = 0; i < counters.length; i++) {
                trends[i] = counters[i].getTrend();
            }
            return trends;
        }
    }

    private static CounterStatisticalSummary create(Duration bucket, Duration interval) {
        // one more bucket, since the one in progress is not part of the trend
        CounterStatisticalSummary counter = new CounterStatisticalSummary(bucket, interval.plus(bucket))
                .setDirection(Direction.LOWER_IS_BETTER);
        // starts the first bucket now, otherwise the quiet time before the first event is not part of the trend
        counter.add(0f);
        return counter;
    }
}
