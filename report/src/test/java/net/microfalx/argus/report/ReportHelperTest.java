package net.microfalx.argus.report;

import net.microfalx.argus.api.Health;
import net.microfalx.metrics.statistics.Direction;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportHelperTest {

    private final ReportHelper helper = new ReportHelper(null);

    @Test
    void formatScore() {
        assertEquals("N/A", helper.formatScore(Health.NA));
        assertEquals("10", helper.formatScore(Health.MAX));
        assertFalse(helper.formatScore(4.5f).isEmpty());
    }

    @Test
    void reportGroupsSkipGroupsWithoutItems() {
        Health health = new Health();
        health.getGroup("Empty").getGroup("Child");
        health.getGroup("JVM").getGroup("Threads");
        health.getGroup("JVM").getGroup("Memory").update("Heap", 6f);
        assertEquals(List.of("JVM"), helper.getReportGroups(health, false).stream().map(Health.Group::getName).toList());
        assertEquals(List.of("JVM", "Memory"), helper.getReportGroups(health, true).stream().map(Health.Group::getName).toList());
    }

    @Test
    void missingScoreHasNoTrendGlyph() {
        assertEquals("", helper.getTrendGlyph(Health.Item.create("Metaspace", Health.NA)));
        assertFalse(helper.getTrendGlyph(Health.Item.create("Heap", 6f)).isEmpty());
    }

    @Test
    void trendGlyphFollowsTheValues() {
        TimeWindowStatisticalSummary score = new TimeWindowStatisticalSummary();
        TimeWindowStatisticalSummary memory = new TimeWindowStatisticalSummary().setDirection(Direction.LOWER_IS_BETTER);
        for (int i = 0; i < 10; i++) {
            score.add(100 + i * 10);
            memory.add(100 + i * 10);
        }
        assertTrue(helper.getTrendGlyph(score).contains("fa-angles-up text-green"));
        assertTrue(helper.getTrendGlyph(memory).contains("fa-angles-up text-red"));
    }
}
