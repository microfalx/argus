package net.microfalx.argus.api;

import net.microfalx.lang.Nameable;
import net.microfalx.lang.RichText;
import net.microfalx.lang.Serde;
import net.microfalx.lang.convert.Types;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;

class HealthTest {

    @Test
    void normalizeClampsToBounds() {
        assertThat(Health.normalize(0f)).isEqualTo(Health.MIN);
        assertThat(Health.normalize(3f)).isEqualTo(3f);
        assertThat(Health.normalize(10f)).isEqualTo(Health.MAX);
    }

    @Test
    void emptyScoreReturnsHealthyDefaults() {
        Health health = new Health();
        assertThat(health.getScore()).isEqualTo(Health.MAX);
        assertThat(health.getLowest()).isEmpty();
        assertThat(health.getGroups()).isEmpty();
    }

    @Test
    void addAggregatesLowestItemAcrossGroups() {
        Health health = new Health();
        health.update("Database", "Connections", 4.5f);
        health.update("Messaging", "Broker", 1.75f);
        health.update("Database", "Latency", 3f);

        Health.Group database = health.getGroup("Database");
        Health.Group messaging = health.getGroup("Messaging");

        assertThat(database.getScore()).isEqualTo(3f);
        assertThat(database.getLowest()).map(Health.Item::getName).contains("Latency");
        assertThat(messaging.getScore()).isEqualTo(1.75f);
        assertThat(health.getScore()).isEqualTo(1.75f);
        assertThat(health.getLowest()).map(Health.Item::getName).contains("Broker");
        assertThat(health.getGroups()).extracting(Health.Group::getName)
                .containsExactlyInAnyOrder("Database", "Messaging");
    }

    @Test
    void groupWithoutItemsReturnsHealthyDefaults() {
        Health.Group group = Health.Group.create("database");
        assertThat(group.getScore()).isEqualTo(Health.MAX);
        assertThat(group.getLowest()).isEmpty();
    }

    @Test
    void itemNormalizesValueAndHasDefaultPolicy() {
        Health.Item item = Health.Item.create("Queue Depth", 100f);
        assertThat(item.getScore()).isEqualTo(Health.MAX);
        assertThat(item.getPolicies()).isEmpty();
    }

    @Test
    void withPolicyReturnsCopyWithAdditionalPolicyAndKeepsOriginalUnchanged() {
        Health.Item item = Health.Item.create("Queue Depth", 3f);
        Health.Item updated = item.withPolicy(Health.Policy.REPORT_IF_ERROR);

        assertThat(updated).isNotSameAs(item);
        assertThat(updated.getName()).isEqualTo(item.getName());
        assertThat(updated.getScore()).isEqualTo(item.getScore());
        assertThat(updated.getPolicies()).containsExactlyInAnyOrder(Health.Policy.REPORT_IF_ERROR);
        assertThat(updated.has(Health.Policy.REPORT_IF_ERROR)).isTrue();
    }

    @Test
    void itemCreatedFromThresholdsUsesThresholdName() {
        Thresholds thresholds = Thresholds.create("CPU Usage", 50f, 80f);
        Health.Item item = Health.Item.create(thresholds, 50f);
        assertThat(item.getName()).isEqualTo("CPU Usage");
        assertThat(item.getScore()).isEqualTo(Health.WARNING);
    }

    @Test
    void itemCreatedFromThresholdsNullThrowsException() {
        assertThatThrownBy(() -> Health.Item.create((Thresholds) null, 50f))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void itemCreatedFromThresholdsWithPercentageComputesScoreAndDescription() {
        Thresholds thresholds = Thresholds.create("Memory", 50f, 80f, Unit.PERCENT);
        Health.Item item = Health.Item.create(thresholds, 500f, 1000f, Unit.BYTE);

        assertThat(item.getName()).isEqualTo("Memory");
        assertThat(item.getScore()).isEqualTo(Health.WARNING);
        assertThat(item.getDescription()).isNotBlank();
    }

    @Test
    void itemCreatedFromThresholdsWithPercentageRequiresPercentUnit() {
        Thresholds thresholds = Thresholds.create("CPU", 50f, 80f);
        assertThatThrownBy(() -> Health.Item.create(thresholds, 50f, 100f, Unit.BYTE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PERCENT");
    }

    @Test
    void withNameReturnsCopyWithDifferentName() {
        Health.Item item = Health.Item.create("Original", 3f);
        Health.Item renamed = item.withName("Renamed");

        assertThat(renamed).isNotSameAs(item);
        assertThat(renamed.getName()).isEqualTo("Renamed");
        assertThat(renamed.getScore()).isEqualTo(item.getScore());
        assertThat(item.getName()).isEqualTo("Original");
    }

    @Test
    void withDescriptionReturnsCopyWithDescription() {
        Health.Item item = Health.Item.create("CPU", 3f);
        Health.Item withDesc = item.withDescription("High CPU usage detected");

        assertThat(withDesc).isNotSameAs(item);
        assertThat(withDesc.getDescription()).isEqualTo("High CPU usage detected");
        assertThat(withDesc.getName()).isEqualTo(item.getName());
        assertThat(item.getDescription()).isNull();
    }

    @Test
    void updateWithItemAddsItemToGroup() {
        Health health = new Health();
        Health.Item item = Health.Item.create("Broker", 1.5f);
        health.update("Messaging", item);

        assertThat(health.getGroup("Messaging").getItems()).contains(item);
        assertThat(health.getScore()).isEqualTo(1.5f);
    }

    @Test
    void groupUpdateWithItemAddsItemToGroup() {
        Health.Group group = Health.Group.create("Database");
        Health.Item item = Health.Item.create("Connections", 3.5f);
        group.update(item);

        assertThat(group.getItems()).contains(item);
        assertThat(group.getScore()).isEqualTo(3.5f);
    }

    @Test
    void groupUpdateWithNA() {
        Health.Group group = Health.Group.create("Database");
        group.update(Health.Item.create("Connections1", 3.5f));
        group.update(Health.Item.create("Connections2", Health.NA));
        assertThat(group.getScore()).isEqualTo(3.5f);

        Health.Group subgroup = group.getGroup("Subgroup");
        subgroup.update(Health.Item.create("Connections3", 2.5f));
        subgroup.update(Health.Item.create("Connections4", 0f));
        assertThat(group.getScore()).isEqualTo(2.5f);
    }

    @Test
    void exposedCollectionsAreImmutable() {
        Health health = new Health();
        Health.Group group = health.getGroup("Database");
        group.update("Connections", 3f);
        group.update(Health.Item.create("Threads", 1.75f));

        Collection<Health.Group> groups = health.getGroups();
        Collection<Health.Item> items = group.getItems();
        Set<Health.Policy> policies = Health.Item.create("Queue Depth", 3f).getPolicies();

        assertThatThrownBy(() -> groups.add(Health.Group.create("Messaging")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> items.add(Health.Item.create("Latency", 2f)))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> policies.add(Health.Policy.REPORT_IF_ERROR))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void getReportIsEmptyWhenNoGroups() {
        Health health = new Health();
        assertThat(health.getReport()).isEmpty();
    }

    @Test
    void getReportSkipsGroupsWithoutItems() {
        Health health = new Health();
        health.getGroup("Empty");
        health.getGroup("Nested").getGroup("Child");
        health.update("Hidden", Health.Item.create("Failures", 10f).withPolicy(Health.Policy.REPORT_IF_ERROR));
        assertThat(health.getReport()).isEmpty();

        health.getGroup("JVM").getGroup("Threads");
        health.getGroup("JVM").getGroup("Memory").update("Heap", 2.5f);
        assertThat(health.getReport()).contains("JVM").contains("Memory").contains("Heap")
                .doesNotContain("Empty").doesNotContain("Nested").doesNotContain("Child")
                .doesNotContain("Hidden").doesNotContain("Threads");
    }

    @Test
    void getReportHighlightsLowestGroupAndItem() {
        Health health = new Health();
        health.update("Database", "Connections", 4.5f);
        health.update("Database", "Latency", 3.0f);
        health.update("Messaging", "Broker", 1.75f);

        String report = health.getReport();

        // The Messaging group has the lowest score, so it should be marked with ⚑
        assertThat(report).contains("Messaging ⚑");
        // The Broker item has the lowest score overall, so it should be marked with ⚑
        assertThat(report).doesNotContain("Broker ⚑");
        // Database group is not the lowest, so it should NOT be marked with ⚑
        assertThat(report).doesNotContain("Database ⚑");
        // Connections and Latency items are not the globally lowest
        assertThat(report).doesNotContain("Connections ⚑");
        assertThat(report).doesNotContain("Latency ⚑");
        // Groups are sorted by order; Database was added first (order 0), Messaging second (order 10)
        assertThat(report.indexOf("Database")).isLessThan(report.indexOf("Messaging"));
    }

    @Test
    void getReportWithSubgroups() {
        Health health = new Health();
        health.update("Database", "Connections", 4.5f);
        health.update("Database", "Latency", 3.0f);
        health.update("Messaging", "Broker", 1.75f);
        health.getGroup("JVM").getGroup("Memory").update("Heap", 2.5f);

        String report = health.getReport();
        assertThat(report).contains("Broker: 1.8 ⚑").contains("Heap: 2.5");
    }


    @Test
    void getReportShowsTrendAfterScore() {
        Health health = new Health();
        health.update("Database", "Connections", 4.5f).setTrend(createTrend(9, 8, 7, 6, 4.5f));
        health.update("Database", "Latency", 8f).setTrend(createTrend(4, 5, 6, 7, 8));
        health.update("Database", "Pool", 9f).setTrend(createTrend(9, 9));

        String report = health.getReport();
        assertThat(report).contains("Connections: 4.5 ⇊").contains("Latency: 8.0 ⇈").containsPattern("Pool: 9\\.0(\\n|$)");
        assertThat(health.getReport(RichText.Format.HTML)).contains("⇊").contains("⇈");
        assertThat(health.getWorstItemsReport(RichText.Format.TEXT)).contains("Database/Connections: 4.5 ⇊")
                .doesNotContain("Legend");
    }

    @Test
    void getReportHighlightsLowestItemInSubgroup() {
        Health health = new Health();
        health.update("Database", "Connections", 4.5f);
        health.getGroup("JVM").getGroup("CPU").update("Total", 8f);
        health.getGroup("JVM").getGroup("Memory").update("Heap", 2.5f);
        health.getGroup("JVM").getGroup("Memory").update("Eden", 6f);

        String report = health.getReport();
        assertThat(report).contains("JVM ⚑\n").contains("Memory ⚑\n").contains("Heap: 2.5 ⚑\n")
                .endsWith("Legend: ⚑ lowest score");
        // the path to the item, the item and the legend
        assertThat(report.chars().filter(c -> c == '⚑').count()).isEqualTo(4);
    }

    @Test
    void getReportShowsMissingScores() {
        Health health = new Health();
        health.update("JVM", "Metaspace", Health.NA).setTrend(createTrend(0, 0, 0, 0, 0));
        health.update("JVM", "Heap", 6f);

        assertThat(health.getReport()).contains("Metaspace: N/A\n").contains("Heap: 6.0 ⚑")
                .endsWith("Legend: ⚑ lowest score");
    }

    @Test
    void getReportEndsWithLegend() {
        Health health = new Health();
        health.update("Database", "Connections", 4.5f).setTrend(createTrend(9, 8, 7, 6, 4.5f));
        health.update("Database", "Latency", 8f).setTrend(createTrend(8, 8, 8, 8, 8));
        health.update("Database", "Pool", 9f).setTrend(createTrend(9, 9));

        String legend = "Legend: ⇊ sharply falling (worsening), → stable, ⚑ lowest score";
        assertThat(health.getReport()).endsWith("\n\n" + legend);
        assertThat(health.getReport(RichText.Format.HTML)).contains("<br><br>").contains(legend);
    }

    private TrendStatisticalSummary createTrend(float... scores) {
        TimeWindowStatisticalSummary trend = new TimeWindowStatisticalSummary();
        for (float score : scores) {
            trend.add(score);
        }
        return trend;
    }

    @Test
    void getReportIncludesDescriptionWhenPresent() {
        Health health = new Health();
        Thresholds thresholds = Thresholds.create("Memory", 50f, 80f, Unit.PERCENT);
        Health.Item item = Health.Item.create(thresholds, 500f, 1000f, Unit.BYTE);
        health.update("System", item);

        String report = health.getReport();

        // Item has a description, so it should appear in parentheses
        assertThat(report).contains("Memory:");
        assertThat(report).containsPattern(".*Memory: \\d+\\.\\d+% \\(.*\\).*");
    }

    @Test
    void getReportItemsAreIndentedUnderGroup() {
        Health health = new Health();
        health.update("Database", "Connections", 3.5f);

        String report = health.getReport();
        String[] lines = report.split("\n");

        // The group line should be less indented than the item line
        String groupLine = java.util.Arrays.stream(lines)
                .filter(l -> l.contains("Database")).findFirst().orElseThrow();
        String itemLine = java.util.Arrays.stream(lines)
                .filter(l -> l.contains("Connections")).findFirst().orElseThrow();

        int groupLeadingSpaces = groupLine.length() - groupLine.stripLeading().length();
        int itemLeadingSpaces = itemLine.length() - itemLine.stripLeading().length();
        assertThat(itemLeadingSpaces).isGreaterThan(groupLeadingSpaces);
    }

    @Test
    void getScored() {
        Health health = new Health("test");
        Health.Group group1 = health.getGroup("Database");
        Health.Group group2 = group1.getGroup("Node");
        group2.update("Connections", 2.5f);

        health.update("Messaging", "Broker", 1.75f);
        health.update("Database", "Latency", 3f);
        assertThat(health.getScored().stream().map(Nameable::getName).toList())
                .containsExactly("Database", "Node", "Connections",
                        "Latency", "Messaging", "Broker");
    }

    @Test
    void ids() {
        Health health = new Health("test");
        Health.Group group1 = health.getGroup("Database");
        Health.Group group2 = group1.getGroup("Node");

        Health.Item item1 = health.update("Messaging", "Broker", 1.75f);
        health.update("Database", "Latency", 3f);
        assertEquals("test", health.getId());
        assertEquals("test.database", group1.getId());
        assertEquals("test.database.node", group2.getId());
        assertEquals("test.messaging.broker", item1.getId());
    }

    @Test
    void serialization() {
        Health health = new Health("test");
        Health.Group group1 = health.getGroup("Database");
        Health.Group group2 = group1.getGroup("Node");

        health.update("Messaging", "Broker", 1.75f);
        health.update("Database", "Latency", 3f);

        group1.update("Broker", 1.75f);
        group2.update("Latency", 3f);

        String json = Types.asString(health);
        Assertions.assertThat(json).isNotBlank();

        Health deserializedHealth = Types.asObject(json, Health.class);
        Assertions.assertThat(deserializedHealth).isNotNull();
        Assertions.assertThat(deserializedHealth.getId()).isEqualTo(health.getId());
        Assertions.assertThat(deserializedHealth.getGroups().size()).isEqualTo(health.getGroups().size());
        Assertions.assertThat(deserializedHealth.getReport()).isEqualTo(health.getReport());
    }

    @Test
    void serializationEvent() {
        Health health = new Health("server");
        health.update("CPU", "Usage", 2);
        health.update("Memory", "Heap", 5);
        health.update(Health.Item.create(Thresholds.create("Disk Usage", 70, 90), 95).withGroup("Disk"));
        Health.Event event = health.toEvent(Health.Area.HEALTHY, null);
        Health.Event copy = Serde.deserialize(Serde.serialize(event));
        assertEquals(event.getId(), copy.getId());
        assertEquals(event.getEpisodeId(), copy.getEpisodeId());
        assertEquals(event.getKind(), copy.getKind());
        assertEquals(event.getFrom(), copy.getFrom());
        assertEquals(event.getTo(), copy.getTo());
        assertEquals(event.getGroups(), copy.getGroups());
        assertEquals(event.getItems().size(), copy.getItems().size());
        assertEquals(event.getItems().get(0).getScore(), copy.getItems().get(0).getScore());
    }

    @Test
    void area() {
        assertEquals(java.util.Optional.empty(), Health.Area.of(Health.NA));
        assertEquals(Health.Area.HEALTHY, Health.Area.of(Health.WARNING).orElseThrow());
        assertEquals(Health.Area.IMPACTED, Health.Area.of(5).orElseThrow());
        assertEquals(Health.Area.IMPACTED, Health.Area.of(Health.ERROR).orElseThrow());
        assertEquals(Health.Area.FAULTY, Health.Area.of(3.9f).orElseThrow());
    }

    @Test
    void eventEpisode() {
        Health impacted = new Health("server");
        impacted.update("Memory", "Heap", 5);
        Health.Event start = impacted.toEvent(Health.Area.HEALTHY, null);
        assertEquals(Health.Event.Kind.DEGRADATION, start.getKind());
        assertEquals(Health.Area.IMPACTED, start.getTo());
        assertEquals(start.getId(), start.getEpisodeId());
        assertTrue(start.isEpisodeStart());
        assertFalse(start.isEpisodeEnd());

        Health faulty = new Health("server");
        faulty.update("CPU", "Usage", 2);
        Health.Event escalation = faulty.toEvent(Health.Area.IMPACTED, start.getEpisodeId());
        assertEquals(Health.Event.Kind.DEGRADATION, escalation.getKind());
        assertEquals(start.getEpisodeId(), escalation.getEpisodeId());
        assertFalse(escalation.isEpisodeStart());

        Health healthy = new Health("server");
        healthy.update("CPU", "Usage", 9);
        Health.Event recovery = healthy.toEvent(Health.Area.FAULTY, start.getEpisodeId());
        assertEquals(Health.Event.Kind.RECOVERY, recovery.getKind());
        assertEquals(start.getEpisodeId(), recovery.getEpisodeId());
        assertTrue(recovery.isEpisodeEnd());
        assertTrue(recovery.getItems().isEmpty());

        assertThrows(IllegalArgumentException.class, () -> healthy.toEvent(Health.Area.HEALTHY, null));
    }

}

