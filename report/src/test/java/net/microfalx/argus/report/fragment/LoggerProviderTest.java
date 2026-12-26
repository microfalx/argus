package net.microfalx.argus.report.fragment;

import net.microfalx.metrics.Series;
import net.microfalx.metrics.Value;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LoggerProviderTest {

    private static final long MINUTE = Duration.ofMinutes(1).toMillis();

    @Test
    void countsAreAggregated() {
        // one event per minute, starting in the middle of a window
        List<Value> minutes = new ArrayList<>();
        for (int minute = 3; minute < 12; minute++) {
            minutes.add(Value.create(minute * MINUTE, 1f));
        }
        List<Value> values = new ArrayList<>();
        LoggerProvider.aggregate(Series.create("Test", minutes)).getValues().forEach(values::add);
        assertEquals(List.of(0L, 5 * MINUTE, 10 * MINUTE), values.stream().map(Value::getTimestamp).toList());
        assertEquals(List.of(2f, 5f, 2f), values.stream().map(Value::asFloat).toList());
    }
}
