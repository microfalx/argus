package net.microfalx.argus.api;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.ToString;
import net.microfalx.lang.*;
import net.microfalx.metrics.statistics.Direction;
import net.microfalx.metrics.statistics.MutableStatisticalSummary;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.Trend;
import net.microfalx.metrics.statistics.TrendIndicator;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;

import java.io.Serial;
import java.io.Serializable;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Collections.unmodifiableMap;
import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.ArgumentUtils.requireNotEmpty;
import static net.microfalx.lang.CollectionUtils.*;
import static net.microfalx.lang.FormatterUtils.formatNumber;
import static net.microfalx.lang.StringUtils.EMPTY_STRING;
import static net.microfalx.lang.StringUtils.NA_STRING;
import static net.microfalx.lang.StringUtils.toIdentifier;

/**
 * A rating assigned to a resource to indicate the health of that resource.
 * <p>
 * The outcome of the assessment is represented by a score between {@link #MIN} (1, completely "faulty") and
 * {@link #MAX} (10, completely "healthy"). The score is calculated based on the thresholds defined for various
 * internal services/metrics.
 * <p>
 * The score is linearly extrapolated by applying the following algorithm:
 * <ul>
 * <li>metrics below warning move the score towards {@link #MAX}</li>
 * <li>metrics above error move the score towards {@link #MIN}</li>
 * <li>metrics between warning and error map to a value between {@link #ERROR} and {@link #WARNING}</li>
 * </ul>
 * <p>
 * The score falls in one of three {@link Area areas}:
 * <ul>
 * <li><b>healthy</b> - at or above {@link #WARNING}: the resource works as expected, no action is needed</li>
 * <li><b>impacted</b> - between {@link #ERROR} and {@link #WARNING}: the resource still works, but it is not in
 * an optimal state (degraded performance, warnings, resources running low); it should be looked at, but it is not
 * an emergency</li>
 * <li><b>faulty</b> - below {@link #ERROR}: the resource has major problems (errors, exhausted resources, failing
 * dependencies) and it is likely not doing its job; it needs attention right away</li>
 * </ul>
 * <pre>
 * Score:       10 -------- 7 -------- 4 -------- 1
 * Thresholds:           warning     error
 * Areas:         healthy    impacted    faulty
 * </pre>
 * The {@link Severity severity} refines these areas: {@link Severity#OK} is healthy, {@link Severity#LOW} and
 * {@link Severity#MEDIUM} are impacted, {@link Severity#HIGH} and {@link Severity#CRITICAL} are faulty.
 */
@Getter
@ToString(callSuper = true)
@net.microfalx.lang.annotation.Version
public final class Health extends IdentityAware<String> implements Timestampable<ZonedDateTime> {

    @Serial private static final long serialVersionUID = 8458921058638887336L;

    public static final float NA = 0;
    public static final float MIN = 1;
    public static final float MAX = 10;
    public static final float WARNING = 7;
    public static final float ERROR = 4;
    public static final float BAD = 2f;
    public static final float WITH_ISSUES = 6.5f;

    /**
     * The time window over which the metrics are summarized.
     */
    public static final Duration METRICS_WINDOW = Duration.ofMinutes(5);

    private static final int DEFAULT_WORSE_ITEMS = 3;

    /**
     * Holds the timestamp when this health score was created. The timestamp is set when the instance
     * is created and cannot be modified.
     */
    private final ZonedDateTime createdAt = ZonedDateTime.now();

    /**
     * Holds the timestamp when this health score was last modified. The timestamp is updated whenever
     * the score is modified.
     */
    private ZonedDateTime modifiedAt = createdAt;

    /**
     * Indicates whether this health score is read-only. If {@code true}, the score cannot be modified.
     */
    private boolean readOnly;

    /**
     * Holds the trend of the scores for this health score and its groups.
     */
    @JsonIgnore
    private TrendStatisticalSummary trend;

    /**
     * The type of the health score, which indicates whether the score is calculated for the entire site,
     * a specific resource, or a specific instance of a resource.
     */
    private Type type = Type.INSTANCE;

    private final Map<String, Group> groups = new LinkedHashMap<>();

    public Health() {
        setId(IdGenerator.get().nextAsString());
    }

    public Health(String id) {
        setId(id);
    }

    /**
     * Creates an event for this health, which moved from a given area to its {@link #getArea() current area}.
     *
     * @param from      the area before the crossing
     * @param episodeId the episode to which the event belongs, {@code null} to start a new episode
     * @return a non-null instance
     * @see Event#create(Health, Area, String)
     */
    public Event toEvent(Area from, String episodeId) {
        return Event.create(this, from, episodeId);
    }

    /**
     * Returns the area in which the score falls.
     *
     * @return the area, empty if the health is not scored ({@link #NA})
     */
    @JsonIgnore
    public Optional<Area> getArea() {
        return Area.of(getScore());
    }

    /**
     * Returns the summary of the scores for this group and its subgroups.
     *
     * @return a non-null instance
     */
    public TrendStatisticalSummary getTrend() {
        if (trend == null) {
            trend = new TimeWindowStatisticalSummary(METRICS_WINDOW);
            ((MutableStatisticalSummary) trend).add(getScore());
        }
        return trend;
    }

    /**
     * Attaches a new summary to this group.
     *
     * @param trend the summary to attach
     */
    public void setTrend(TrendStatisticalSummary trend) {
        requireNonNull(trend);
        this.trend = trend;
    }

    /**
     * Returns all scored objects, which includes all groups and items.
     *
     * @return a non-null instance
     */
    public Collection<Scored> getScored() {
        Collection<Scored> scored = new ArrayList<>();
        for (Group value : groups.values()) {
            updateScored(scored, value);
        }
        return scored;
    }

    /**
     * Returns the groups part of this score.
     *
     * @return a non-null instance
     */
    public Collection<Group> getGroups() {
        return immutableCollection(groups.values());
    }

    /**
     * Returns the groups part of this score.
     *
     * @param all if {@code true}, returns all groups from this score and its subgroups,
     *            otherwise returns only the groups of this score
     * @return a non-null instance
     */
    public Collection<Group> getGroups(boolean all) {
        if (all) {
            Collection<Group> allGroups = new ArrayList<>();
            for (Group group : groups.values()) {
                group.addGroups(allGroups);
            }
            return allGroups;
        } else {
            return getGroups();
        }
    }

    /**
     * Returns a group by its name.
     *
     * @param name the name of the group
     * @return a non-null instance
     */
    public Group getGroup(String name) {
        requireNotEmpty(name);
        return groups.computeIfAbsent(toIdentifier(name), s -> {
            checkReadOnly();
            Group group = new Group(name);
            group.setParent(this);
            group.order = groups.size() * 10;
            group.readOnly = readOnly;
            return group;
        });
    }

    /**
     * Returns the final score, which is the score of the item with the lowest score.
     *
     * @return a value between {@link Health#MIN} and {@link Health#MAX}
     */
    public float getScore() {
        return getLowest().map(Item::getScore).orElse(MAX);
    }

    /**
     * Returns the severity of the score.
     *
     * @return a non-null instance
     */
    public Severity getSeverity() {
        return toSeverity(getScore());
    }

    /**
     * Returns the item with the lowest score across all groups.
     *
     * @return an optional item
     */
    public Optional<Item> getLowest() {
        return groups.values().stream()
                .flatMap(group -> group.getItems(true).stream().filter(item -> item.getScore() != NA))
                .min(Comparator.comparing(Item::getScore));
    }

    /**
     * Returns the items with the lowest scores across all groups, limited to a default maximum number of items.
     *
     * @return a non-null instance
     */
    public Collection<Health.Item> getWorstItems() {
        return getWorstItems(DEFAULT_WORSE_ITEMS);
    }

    /**
     * Returns the items with the lowest scores across all groups, limited to a maximum number of items.
     * <p>
     * Items with {@link Policy#IGNORE_FROM_OBSERVABILITY} are excluded, since they are only reported (they are
     * usually duplicated by other items) and should not be alerted on.
     *
     * @param maxItems the maximum number of items to return
     * @return a non-null instance
     * @see Item#hasIssues()
     */
    public Collection<Health.Item> getWorstItems(int maxItems) {
        return groups.values().stream().flatMap(group -> group.getItems(true).stream())
                .filter(Health.Item::hasIssues)
                .filter(item -> !item.has(Policy.IGNORE_FROM_OBSERVABILITY))
                .sorted(Comparator.comparing(Health.Item::getScore))
                .limit(maxItems)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Registers an item with its score.
     *
     * @param group the name of the group which owns the item
     * @param item  the name of the item
     * @param score the score of the item
     */
    public Item update(String group, String item, float score) {
        requireNotEmpty(group);
        requireNotEmpty(item);
        checkReadOnly();
        modifiedAt = ZonedDateTime.now();
        return getGroup(group).update(item, score);
    }

    /**
     * Registers an item with its score.
     * <p>
     * The registration ignores the possible group of the item and uses the provided group instead.
     *
     * @param group the name of the group which owns the item
     * @param item  the item
     */
    public Item update(String group, Item item) {
        requireNotEmpty(group);
        requireNotEmpty(item);
        checkReadOnly();
        modifiedAt = ZonedDateTime.now();
        return getGroup(group).update(item);
    }

    /**
     * Registers an item with its score.
     * <p>
     * The group is picked from
     *
     * @param item the item
     */
    public Item update(Item item) {
        requireNotEmpty(item);
        checkReadOnly();
        modifiedAt = ZonedDateTime.now();
        String group = item.getGroup().orElse("General");
        return getGroup(group).update(item);
    }

    /**
     * Generates the health report, highlighting the group with the lowest score and the item  which gives the group
     * the lowest score out of all groups.
     * <p>
     * The report is rendered as plain text.
     *
     * @return a non-null instance
     * @see #getReport(RichText.Format)
     */
    public String getReport() {
        return getReport(RichText.Format.TEXT);
    }

    /**
     * Generates the health report, highlighting the group with the lowest score and the item  which gives the group
     * the lowest score out of all groups.
     * <p>
     * With {@link RichText.Format#ANSI} or {@link RichText.Format#HTML}, the score of each item  is colored
     * based on its {@link Severity severity}; with {@link RichText.Format#TEXT}, the report  is plain text.
     * <p>
     * The report ends with a legend, which explains the trends and the markers used by the report.
     *
     * @param format the format of the report
     * @return a non-null instance
     */
    public String getReport(RichText.Format format) {
        requireNonNull(format);
        Report report = new Report(format);
        // only items which are part of the report can be highlighted
        Item lowestItem = groups.values().stream()
                .flatMap(group -> group.getItems(true).stream())
                .filter(item -> item.getScore() != NA && item.shouldReport())
                .min(Comparator.comparing(Item::getScore)).orElse(null);
        groups.values().stream()
                .sorted(Comparator.comparingInt(g -> g.order))
                .filter(Group::hasReportItems)
                .forEach(group -> group.report(report, lowestItem, 1));
        report.legend();
        return report.render();
    }

    /**
     * Generates a summary report with the worst items, limited to a default maximum number of items.
     *
     * @param format the format of the report
     * @return a non-null instance
     * @see #getWorstItemsReport(int, RichText.Format)
     */
    public String getWorstItemsReport(RichText.Format format) {
        return getWorstItemsReport(DEFAULT_WORSE_ITEMS, format);
    }

    /**
     * Generates a summary report with the worst items, intended for tooltips or as a summary at the bottom of
     * the {@link #getReport(RichText.Format) full report}.
     * <p>
     * Each item is rendered on its own line, prefixed with a status circle colored based on its
     * {@link Severity severity}, followed by the item rendered as in the full report, with its name prefixed
     * by the group hierarchy ({@code Group/Subgroup/Item: score trend (description)}).
     *
     * @param maxItems the maximum number of items to include
     * @param format   the format of the report
     * @return a non-null instance, empty if there are no items with issues
     * @see #getWorstItems(int)
     */
    public String getWorstItemsReport(int maxItems, RichText.Format format) {
        requireNonNull(format);
        Collection<Item> worstItems = getWorstItems(maxItems);
        Map<Item, String> paths = new IdentityHashMap<>();
        for (Group group : groups.values()) {
            collectPaths(paths, group, group.getName());
        }
        Report report = new Report(format);
        for (Item item : worstItems) {
            report.line(RichText.create().glyph(item.getSeverity().getGlyph())
                    .a(item.toRichText(paths.get(item))));
        }
        return report.render();
    }

    private static void collectPaths(Map<Item, String> paths, Group group, String path) {
        for (Item item : group.getItems()) {
            paths.put(item, path);
        }
        for (Group childGroup : group.getGroups()) {
            collectPaths(paths, childGroup, path + "/" + childGroup.getName());
        }
    }

    /**
     * Changes the type of this health score.
     *
     * @param type a non-null instance
     */
    public void setType(Type type) {
        requireNonNull(type);
        checkReadOnly();
        this.type = type;
    }

    /**
     * Creates a read-only copy of this health instance.
     *
     * @return a non-null instance
     */
    public Health readOnly() {
        Health copy = (Health) copy();
        copy.readOnly = true;
        for (Group group : copy.groups.values()) {
            group.readOnly();
        }
        return copy;
    }

    /**
     * Normalizes the score value to be within its bounds.
     *
     * @param value the value
     * @return the normalized value
     */
    public static float normalize(float value) {
        if (value == NA) return NA;
        return Math.max(Health.MIN, Math.min(Health.MAX, value));
    }

    /**
     * Converts a score to a severity level.
     *
     * @param score the score
     * @return a non-null instance
     */
    public static Severity toSeverity(float score) {
        if (score == NA) return Severity.NA;
        if (score >= WARNING) {
            return Severity.OK;
        } else if (score >= WITH_ISSUES) {
            return Severity.LOW;
        } else if (score >= ERROR) {
            return Severity.MEDIUM;
        } else if (score >= BAD) {
            return Severity.HIGH;
        } else {
            return Severity.CRITICAL;
        }
    }

    /**
     * Converts a score to a rich text, with the score colored based on its severity.
     * <p>
     * A score which is not available ({@link #NA}) is rendered as {@code N/A}.
     *
     * @param score the score
     * @return a non-null instance
     */
    public static RichText scoreToRichText(float score) {
        Severity severity = toSeverity(score);
        RichText text = RichText.create().fg(toColor(severity));
        if (severity == Severity.CRITICAL) text.bold();
        return text.a(score == NA ? NA_STRING : formatNumber(score, 1));
    }

    /**
     * Converts a severity to a color.
     *
     * @param severity the severity
     * @return a non-null instance
     */
    public static RichText.Color toColor(Severity severity) {
        return switch (severity) {
            case NA -> RichText.Color.GRAY;
            case OK -> RichText.Color.GREEN;
            case LOW -> RichText.Color.YELLOW;
            case MEDIUM -> RichText.Color.BRIGHT_RED;
            case HIGH, CRITICAL -> RichText.Color.RED;
        };
    }

    private void updateScored(Collection<Scored> scored, Group group) {
        scored.add(group);
        for (Group childGroup : group.getGroups()) {
            updateScored(scored, childGroup);
        }
        scored.addAll(group.getItems());
    }

    private void checkReadOnly() {
        if (readOnly) {
            throw new IllegalStateException("Health is read-only");
        }
    }

    /**
     * An interface for an object which provides a score.
     */
    public interface Scored extends Identifiable<String>, Nameable {

        /**
         * Returns the score of the object.
         *
         * @return the score
         */
        float getScore();
    }

    /**
     * A severity associated with the issue.
     */
    public enum Severity {

        /**
         * No severity can be determined - no impact
         */
        NA,

        /**
         * No severity issue - no impact
         */
        OK,

        /**
         * Low severity issue - minor impact
         */
        LOW,

        /**
         * Medium severity issue - moderate impact
         */
        MEDIUM,

        /**
         * High severity issue - significant impact
         */
        HIGH,

        /**
         * Critical severity issue - severe impact
         */
        CRITICAL;

        /**
         * Returns the severity as a glyph for display purposes.
         *
         * @return a non-null instance
         */
        public String getGlyph() {
            return switch (this) {
                case NA -> Glyph.WHITE_CIRCLE;
                case LOW -> Glyph.BLUE_CIRCLE;
                case OK -> Glyph.GREEN_CIRCLE;
                case MEDIUM -> Glyph.YELLOW_CIRCLE;
                case HIGH -> Glyph.ORANGE_CIRCLE;
                case CRITICAL -> Glyph.RED_CIRCLE;
            };
        }
    }

    /**
     * The area in which a score falls, delimited by the {@link #WARNING} and {@link #ERROR} thresholds.
     * <p>
     * The areas are ordered from best to worst.
     */
    public enum Area {

        /**
         * At or above {@link #WARNING}: the resource works as expected.
         */
        HEALTHY,

        /**
         * Between {@link #ERROR} and {@link #WARNING}: the resource works, but it is not in an optimal state.
         */
        IMPACTED,

        /**
         * Below {@link #ERROR}: the resource has major problems.
         */
        FAULTY;

        /**
         * Returns the area in which a score falls.
         *
         * @param score the score
         * @return the area, empty if the score is {@link #NA}
         */
        public static Optional<Area> of(float score) {
            if (score == NA) return Optional.empty();
            if (score >= WARNING) return Optional.of(HEALTHY);
            if (score >= ERROR) return Optional.of(IMPACTED);
            return Optional.of(FAULTY);
        }
    }

    /**
     * An enum which provides the type of the health score.
     */
    public enum Type {

        /**
         * The score is calculated for the entire site, which includes all resources supporting the site
         * (services, servers, etc).
         */
        SITE,

        /**
         * The score is calculated for a specific resource, which may include multiple instances
         * (a service, a server cluster, etc).
         */
        RESOURCE,

        /**
         * The score is calculated for a specific instance of a resource
         * (service replica, single server, etc).
         */
        INSTANCE
    }

    @Getter
    @ToString
    @net.microfalx.lang.annotation.Version
    public static class Group extends NamedIdentityAware<String> implements Scored {

        @Serial
        private static final long serialVersionUID = 5737407091915538304L;

        private final Collection<Item> items = new ArrayList<>();
        private final Map<String, Group> groups = new LinkedHashMap<>();

        /**
         * Holds the parent of this group, which is either another group or the health score itself.
         */
        private String group;

        /**
         * Holds the trend of the scores for this group and its subgroups.
         */
        private TrendStatisticalSummary trend;

        /**
         * Holds the order of the group within the score.
         */
        private int order;

        /**
         * Holds the depth of the group within the score. The root group has a depth of 1,
         * its subgroups have a depth of 2, and so on.
         */
        private int depth = 1;

        /**
         * Indicates whether the group is read-only. If {@code true}, the group cannot be modified.
         */
        private boolean readOnly;

        /**
         * Creates a group.
         *
         * @param name the name of the group
         * @return a non-null instance
         */
        public static Group create(String name) {
            return new Group(name);
        }

        private Group(String name) {
            requireNotEmpty(name);
            this.setId(toIdentifier(name));
            this.setName(name);
        }

        /**
         * Returns the subgroups of this group.
         *
         * @return a non-null instance
         */
        public Collection<Group> getGroups() {
            return immutableCollection(groups.values());
        }

        /**
         * Returns a subgroup by its name.
         *
         * @param name the name of the subgroup
         * @return a non-null instance
         */
        public Group getGroup(String name) {
            requireNotEmpty(name);
            return groups.computeIfAbsent(toIdentifier(name), s -> {
                checkReadOnly();
                Group group = new Group(name);
                group.setParent(this);
                group.order = groups.size() * 10;
                group.readOnly = readOnly;
                group.depth = depth + 1;
                group.setParent(this);
                return group;
            });
        }

        /**
         * Returns the  items of this group.
         *
         * @return a non-null instance
         */
        public Collection<Item> getItems() {
            return immutableCollection(items);
        }

        /**
         * Returns the items of this group and all its subgroups.
         *
         * @param all if {@code true}, returns all items from this group and its subgroups,
         *            otherwise returns only the items of this group
         * @return a non-null instance
         */
        public Collection<Item> getItems(boolean all) {
            if (all) {
                Collection<Item> allItems = new ArrayList<>(items);
                groups.values().forEach(group -> allItems.addAll(group.getItems(true)));
                allItems.addAll(items);
                return immutableCollection(allItems);
            } else {
                return getItems();
            }
        }

        /**
         * Returns whether this group or any of its subgroups has at least one item which should be reported.
         * <p>
         * Groups without such items are not displayed in reports.
         *
         * @return {@code true} if there is something to report, {@code false} otherwise
         * @see Item#shouldReport()
         */
        public boolean hasReportItems() {
            return items.stream().anyMatch(Item::shouldReport)
                    || groups.values().stream().anyMatch(Group::hasReportItems);
        }

        /**
         * Returns the score for this group, which is the score of the item with
         * the lowest score.
         *
         * @return a value between {@link Health#MIN} and {@link Health#MAX}
         */
        public float getScore() {
            return getLowest().map(Item::getScore).orElse(5f);
        }

        /**
         * Returns the item with the lowest score in this group or any subgroup.
         *
         * @return an optional item
         */
        public Optional<Item> getLowest() {
            Optional<Group> minGroup = groups.values().stream().min(Comparator.comparing(Group::getScore));
            Optional<Item> minItem = items.stream().filter(item -> item.getScore() != NA).min(Comparator.comparing(Item::getScore));
            return Stream.of(minGroup.flatMap(Group::getLowest), minItem)
                    .filter(Optional::isPresent)
                    .map(Optional::get)
                    .min(Comparator.comparing(Item::getScore));
        }


        /**
         * Returns the breadcrumbs for this group, which is a string representation of the group hierarchy.
         *
         * @return a non-null string
         */
        public String getBreadcrumbs() {
            if (StringUtils.isNotEmpty(group)) {
                return group + " / " + getName();
            } else {
                return getName();
            }
        }

        /**
         * Registers an item with its score and a {@link Policy} of {@link Policy#REPORT_IF_DOWNGRADE}..
         *
         * @param name  the name of the item
         * @param score the score of the item
         */
        public Item update(String name, float score) {
            Item item = new Item(name, score);
            item.setParent(this);
            checkReadOnly();
            items.add(item);
            return item;
        }

        /**
         * Registers an item with its score.
         *
         * @param item the item
         */
        public Item update(Item item) {
            requireNonNull(item);
            checkReadOnly();
            item.setParent(this);
            items.add(item);
            return item;
        }

        /**
         * Returns the summary of the scores for this group and its subgroups.
         *
         * @return a non-null instance
         */
        public TrendStatisticalSummary getTrend() {
            if (trend == null) {
                trend = new TimeWindowStatisticalSummary(METRICS_WINDOW);
                ((MutableStatisticalSummary) trend).add(getScore());
            }
            return trend;
        }

        /**
         * Attaches a new summary to this group.
         *
         * @param trend the trend to attach
         */
        public void setTrend(TrendStatisticalSummary trend) {
            requireNonNull(trend);
            this.trend = trend;
        }

        /**
         * Writes a report for this group to the provided report.
         * <p>
         * The item with the lowest score is tagged with {@link Report#LOWEST_GLYPH}, together with all the groups
         * which lead to it.
         *
         * @param report     the report to write to
         * @param lowestItem the item with the lowest score across all groups (may be {@code null})
         * @param depth      the depth of the group, starting with 1
         */
        void report(Report report, Item lowestItem, int depth) {
            String lowestSuffix = " " + Report.LOWEST_GLYPH;
            boolean isLowest = lowestItem != null && getItems(true).stream().anyMatch(item -> item == lowestItem);
            String finalName = isLowest ? getName() + lowestSuffix : getName();
            if (isLowest) report.hasLowest = true;
            if (depth > 1) {
                report.line(RichText.create().bullet().a(finalName));
            } else {
                report.line(RichText.of(finalName));
            }
            report.increaseIndent();
            groups.values().stream()
                    .sorted(Comparator.comparingInt(g -> g.order))
                    .filter(Group::hasReportItems)
                    .forEach(group -> {
                        group.report(report, lowestItem, depth + 1);
                    });
            for (Item item : items) {
                if (!item.shouldReport()) continue;
                boolean isLowestItem = item == lowestItem;
                RichText line = RichText.create();
                if (depth > 1) {
                    line.square();
                } else {
                    line.bullet();
                }
                Trend scoreTrend = item.getScoreTrend();
                report.trends.add(scoreTrend);
                line.a(item.toRichText(null, scoreTrend));
                if (isLowestItem) line.a(lowestSuffix);
                report.line(line);
            }
            report.decreaseIndent();
        }

        private void addGroups(Collection<Group> groups) {
            groups.add(this);
            for (Group group : this.groups.values()) {
                group.addGroups(groups);
            }
        }

        private void setParent(Identifiable<?> parent) {
            if (parent instanceof Nameable nameable) this.group = nameable.getName();
            this.setId(parent.getId() + "." + toIdentifier(getName()));
        }

        private void readOnly() {
            readOnly = true;
            for (Group group : groups.values()) {
                group.readOnly();
            }
        }

        private void checkReadOnly() {
            if (readOnly) {
                throw new IllegalStateException("Health is read-only");
            }
        }
    }

    @Getter
    @ToString
    @net.microfalx.lang.annotation.Version
    public static class Item extends NamedIdentityAware<String> implements Scored {

        @Serial
        private static final long serialVersionUID = 3745495489398322801L;

        /**
         * The group to which this item belongs
         */
        private String group;

        /**
         * The score of the item
         */
        private final float score;

        /**
         * The value used to calculate the score. This value is used to determine the score based on thresholds.
         */
        private final float value;

        /**
         * The minimum score of the item; if set (not {@link Health#NA}), the score never drops below this value.
         */
        private float minimumScore = NA;

        /**
         * Holds the trend of the scores for this group and its subgroups.
         */
        private TrendStatisticalSummary trend;

        /**
         * The policy associated with the item, which determines how it is reported in the score.
         */
        private Set<Policy> policies = EMPTY_POLICIES;

        /**
         * The thresholds used to create this item
         */
        private Thresholds thresholds;

        /**
         * Creates new item with a given name and score.
         *
         * @param name  the item name
         * @param score the item score
         * @return a new item instance
         */
        public static Item create(String name, float score) {
            return new Item(name, score);
        }

        /**
         * Creates new item from a value and thresholds.
         * <p>
         * This method creates an item with a score based on an absolute value.
         *
         * @param thresholds the thresholds used to score the value
         * @param value      the item value
         * @return a new item instance
         */
        public static Item create(Thresholds thresholds, float value) {
            requireNonNull(thresholds);
            float score = thresholds.getScore(value);
            return new Item(thresholds.getName(), score, value).withThresholds(thresholds);
        }

        /**
         * Creates new item from a value and thresholds.
         * <p>
         * This method creates an item with a score based on the value relative to thresholds and updates the description
         * with the value explained in the description
         *
         * @param thresholds the thresholds used to score the value
         * @param value      the item score
         * @return a new item instance
         */
        public static Item create(Thresholds thresholds, float value, Unit unit) {
            requireNonNull(thresholds);
            requireNonNull(unit);
            float score = thresholds.getScore(value);
            String description = String.format("%s", unit.format(value));
            return new Item(thresholds.getName(), score, value).withDescription(description)
                    .withThresholds(thresholds);
        }

        /**
         * Creates new item from a value relative to a maximum and thresholds.
         * <p>
         * This method creates an item with a score based on a percentage and updates the description with the
         * value & max & percentage explained in the description
         *
         * @param thresholds the thresholds used to score the value
         * @param value      the item score
         * @return a new item instance
         */
        public static Item create(Thresholds thresholds, float value, float maximum, Unit unit) {
            requireNonNull(thresholds);
            requireNonNull(unit);
            if (thresholds.getUnit() != Unit.PERCENT) {
                throw new IllegalArgumentException("Thresholds must have a unit of PERCENT");
            }
            float percent = NumberUtils.percent(value, maximum);
            float score = thresholds.getScore(percent);
            String description = String.format("%s [%s of %s]", Unit.PERCENT.format(percent),
                    unit.format(value), unit.format(maximum));
            return new Item(thresholds.getName(), score, value).withDescription(description)
                    .withThresholds(thresholds);
        }

        /**
         * Creates an empty item, used for serialization.
         */
        private Item() {
            this.score = NA;
            this.value = 0;
        }

        private Item(String name, float score) {
            this(name, score, Float.MIN_VALUE);
        }

        private Item(String name, float score, float value) {
            requireNotEmpty(name);
            this.setId(toIdentifier(name));
            this.setName(name);
            this.score = Health.normalize(score);
            this.value = value;
        }

        /**
         * Returns the score of the item.
         * <p>
         * If a {@link #getMinimumScore() minimum score} is set, the score falls back to the minimum score
         * when it would be lower.
         *
         * @return the score
         */
        @Override
        public float getScore() {
            if (score == NA || minimumScore == NA) return score;
            return Math.max(score, minimumScore);
        }

        /**
         * Creates a new item with a minimum score; the score of the item never drops below this value.
         *
         * @param minimumScore the minimum score, {@link Health#NA} to remove it
         * @return a new instance
         */
        public Item withMinimumScore(float minimumScore) {
            Item copy = (Item) copy();
            copy.minimumScore = Health.normalize(minimumScore);
            return copy;
        }

        /**
         * Returns whether the item has issues, which is determined by its score being below the maximum threshold.
         *
         * @return {@code true} if the item has issues, {@code false} otherwise
         */
        public boolean hasIssues() {
            return getScore() != Health.NA && getScore() < Health.WARNING;
        }

        /**
         * Returns the severity of the item score.
         *
         * @return a non-null instance
         */
        public Severity getSeverity() {
            return toSeverity(getScore());
        }

        /**
         * Renders the item as {@code name: score (description)}, with the score colored based on its severity.
         *
         * @return a non-null instance
         */
        public RichText toRichText() {
            return toRichText(null);
        }

        /**
         * Renders the item as {@code path/name: score trend (description)}, with the score colored based on its severity.
         * <p>
         * The trend is a glyph which shows where the score is heading, missing while the trend is not known.
         *
         * @param path the path (group hierarchy separated by {@code /}) prefixed to the name, can be {@code null}
         * @return a non-null instance
         */
        public RichText toRichText(String path) {
            return toRichText(path, getScoreTrend());
        }

        private RichText toRichText(String path, Trend scoreTrend) {
            String name = StringUtils.isNotEmpty(path) ? path + "/" + getName() : getName();
            RichText text = RichText.create().a(name).a(": ").a(scoreToRichText(getScore()));
            if (scoreTrend != Trend.UNKNOWN) text.a(" ").a(toIndicator(scoreTrend).toText());
            String description = getDescription();
            if (description != null && !description.isEmpty()) text.a(" (").a(description).a(")");
            return text;
        }

        private static TrendIndicator toIndicator(Trend scoreTrend) {
            return new TrendIndicator(scoreTrend, Direction.HIGHER_IS_BETTER);
        }

        private Trend getScoreTrend() {
            // without a score, there is nothing to follow
            if (getScore() == NA) return Trend.UNKNOWN;
            // use the field, the getter would create a summary which has no trend anyway
            return trend != null ? trend.getTrend() : Trend.UNKNOWN;
        }

        /**
         * Returns whether the item has a given policy.
         *
         * @param policy the policy to check
         * @return {@code true} if policy is present, {@code false} otherwise
         */
        public boolean has(Policy policy) {
            requireNonNull(policy);
            return policies.contains(policy);
        }

        /**
         * Returns the group to which this item belongs.
         *
         * @return a non-null instance
         */
        public Optional<String> getGroup() {
            if (StringUtils.isNotEmpty(group)) {
                return Optional.of(group);
            } else if (thresholds != null) {
                return thresholds.getGroup();
            } else {
                return Optional.empty();
            }
        }

        /**
         * Returns all registered policies.
         *
         * @return an immutable set
         */
        public Set<Policy> getPolicies() {
            return immutableSet(policies);
        }

        /**
         * Creates a new item with a different policy.
         *
         * @param policy the policy
         * @return a new instance
         */
        public Item withPolicy(Policy policy) {
            requireNonNull(policy);
            Item copy = (Item) copy();
            copy.policies.add(policy);
            return copy;
        }

        /**
         * Creates a new item with a different thresholds.
         *
         * @param thresholds the thresholds
         * @return a new instance
         */
        public Item withThresholds(Thresholds thresholds) {
            requireNonNull(thresholds);
            Item copy = (Item) copy();
            copy.thresholds = thresholds;
            return copy;
        }

        @Override
        public Item withName(String name) {
            return (Item) super.withName(name);
        }

        @Override
        public Item withDescription(String description) {
            return (Item) super.withDescription(description);
        }

        /**
         * Changes the group name of the thresholds.
         *
         * @param group the group name
         * @return a new instance of {@link Thresholds} with the specified reverse setting
         */
        public Item withGroup(String group) {
            requireNonNull(group);
            Item copy = (Item) copy();
            copy.group = group;
            return copy;
        }

        /**
         * Returns the summary of the scores for this item.
         *
         * @return a non-null instance
         */
        public TrendStatisticalSummary getTrend() {
            if (trend == null) {
                trend = new TimeWindowStatisticalSummary(METRICS_WINDOW);
                ((MutableStatisticalSummary) trend).add(getScore());
            }
            return trend;
        }

        /**
         * Attaches a new summary to this item.
         *
         * @param trend the trend to attach
         */
        public void setTrend(TrendStatisticalSummary trend) {
            requireNonNull(trend);
            this.trend = trend;
        }

        /**
         * Returns whether the item should be reported based on its score and the registered policies.
         *
         * @return {@code true} if the item should be reported, {@code false} otherwise
         */
        public boolean shouldReport() {
            if (policies.isEmpty()) return true;
            float score = getScore();
            if (policies.contains(Policy.REPORT_IF_WARNING) && score < Health.WARNING) return true;
            if (policies.contains(Policy.REPORT_IF_ERROR) && score < Health.ERROR) return true;
            if (policies.contains(Policy.REPORT_IF_NEEDED) && score < Health.WARNING) return true;
            if (policies.contains(Policy.REPORT_IF_HAS_VALUE) && value != 0) return true;
            return false;
        }

        @Override
        protected void copyProperties(IdentityAware<String> source, IdentityAware<String> target) {
            super.copyProperties(source, target);
            ((Item) target).thresholds = thresholds;
            ((Item) target).policies = EnumSet.copyOf(policies);
        }

        /**
         * Creates a copy suitable for snapshots (persisted): without the (mutable, potentially large) trend and
         * without the thresholds (configuration, not needed to describe the item).
         * <p>
         * The group is resolved before dropping the thresholds, so it is not lost.
         */
        private Item forSnapshot() {
            Item copy = (Item) copy();
            copy.group = getGroup().orElse(null);
            copy.trend = null;
            copy.thresholds = null;
            return copy;
        }

        private void setParent(Group parent) {
            this.group = parent.getBreadcrumbs();
            this.setId(parent.getId() + "." + toIdentifier(getName()));
        }
    }

    /**
     * An immutable record of a {@link Health} crossing a threshold, from one {@link Area area} to another.
     * <p>
     * A {@link Kind#DEGRADATION degradation} is recorded when the health gets worse ({@code healthy -> impacted},
     * {@code impacted -> faulty} or {@code healthy -> faulty}) and a {@link Kind#RECOVERY recovery} when it gets
     * better. The events of one unhealthy period form an <b>episode</b>: it starts with a degradation from
     * {@link Area#HEALTHY} and ends with a recovery to {@link Area#HEALTHY}; every event of an episode carries the
     * same {@link #getEpisodeId() episode identifier}, which is the identifier of the event which started it.
     * <p>
     * Each event holds a digest of the health at the time of the crossing: the score of each (top level) group and
     * the N lowest scored items. An event is independent of the owner of the health; the {@link HealthService}
     * persists them in a store dedicated to each {@link Resource.Type resource type}.
     * <p>
     * The timestamp is a {@link LocalDateTime} (unlike {@link Health}) to be compatible with time-based store queries.
     */
    @Getter
    @ToString
    public static final class Event implements Identifiable<String>, Timestampable<LocalDateTime>, Serializable {

        @Serial private static final long serialVersionUID = -2304789123478213410L;

        private final String id;
        private final String episodeId;
        private final Kind kind;
        private final Type scope;
        private final float score;
        private final Area from;
        private final Area to;
        private final LocalDateTime createdAt;

        /**
         * The score of each top level group, keyed by group name, in group order.
         */
        private final Map<String, Float> groups;

        /**
         * The lowest scored items (with issues), ordered by score (lowest first).
         */
        private final List<Item> items;

        /**
         * Creates an event for a health which moved from a given area to its {@link Health#getArea() current area},
         * with a default number of items.
         *
         * @param health    the health
         * @param from      the area before the crossing
         * @param episodeId the episode to which the event belongs, {@code null} to start a new episode
         * @return a non-null instance
         * @throws IllegalArgumentException if the health is not scored or did not change its area
         */
        public static Event create(Health health, Area from, String episodeId) {
            return create(health, from, episodeId, DEFAULT_WORSE_ITEMS);
        }

        /**
         * Creates an event for a health which moved from a given area to its {@link Health#getArea() current area}.
         *
         * @param health    the health
         * @param from      the area before the crossing
         * @param episodeId the episode to which the event belongs, {@code null} to start a new episode
         * @param maxItems  the maximum number of (lowest scored) items to retain
         * @return a non-null instance
         * @throws IllegalArgumentException if the health is not scored or did not change its area
         */
        public static Event create(Health health, Area from, String episodeId, int maxItems) {
            requireNonNull(health);
            requireNonNull(from);
            return new Event(health, from, episodeId, maxItems);
        }

        /**
         * Creates an empty event, used for serialization.
         */
        private Event() {
            this.id = null;
            this.episodeId = null;
            this.kind = null;
            this.scope = null;
            this.score = 0;
            this.from = null;
            this.to = null;
            this.createdAt = null;
            this.groups = null;
            this.items = null;
        }

        private Event(Health health, Area from, String episodeId, int maxItems) {
            Area to = health.getArea().orElseThrow(() -> new IllegalArgumentException("Health is not scored"));
            if (from == to) throw new IllegalArgumentException("Health did not change its area (" + to + ")");
            this.id = IdGenerator.get().nextAsString();
            this.episodeId = episodeId != null ? episodeId : id;
            this.kind = to.ordinal() > from.ordinal() ? Kind.DEGRADATION : Kind.RECOVERY;
            this.scope = health.getType();
            this.score = health.getScore();
            this.from = from;
            this.to = to;
            this.createdAt = health.getModifiedAt().toLocalDateTime();
            Map<String, Float> groupScores = new LinkedHashMap<>();
            health.groups.values().stream()
                    .sorted(Comparator.comparingInt(g -> g.order))
                    .forEach(g -> groupScores.put(g.getName(), g.getScore()));
            // keep mutable (Kryo friendly) collections internally, immutability is enforced by the getters
            this.groups = groupScores;
            this.items = health.getWorstItems(maxItems).stream().map(Item::forSnapshot)
                    .collect(Collectors.toCollection(ArrayList::new));
        }

        /**
         * Returns whether this event started an episode (the health left {@link Area#HEALTHY}).
         *
         * @return {@code true} if the event started an episode, {@code false} otherwise
         */
        public boolean isEpisodeStart() {
            return id != null && id.equals(episodeId);
        }

        /**
         * Returns whether this event ended an episode (the health returned to {@link Area#HEALTHY}).
         *
         * @return {@code true} if the event ended an episode, {@code false} otherwise
         */
        public boolean isEpisodeEnd() {
            return to == Area.HEALTHY;
        }

        /**
         * Returns the score of each top level group, keyed by group name, in group order.
         *
         * @return a non-null (unmodifiable) instance
         */
        public Map<String, Float> getGroups() {
            return immutableMap(groups);
        }

        /**
         * Returns the lowest scored items (with issues), ordered by score (lowest first).
         *
         * @return a non-null (unmodifiable) instance
         */
        public List<Item> getItems() {
            return immutableList(items);
        }

        /**
         * Returns the severity of the score.
         *
         * @return a non-null instance
         */
        public Severity getSeverity() {
            return toSeverity(score);
        }

        /**
         * The direction of a health event.
         */
        public enum Kind {

            /**
             * The health got worse: it crossed the warning or the error threshold downwards.
             */
            DEGRADATION,

            /**
             * The health got better: it crossed the error or the warning threshold upwards.
             */
            RECOVERY
        }
    }

    /**
     * An enum which provides a policy on how the individual items are reported or handled.
     */
    public enum Policy {
        REPORT_IF_DOWNGRADE,
        REPORT_IF_WARNING,
        REPORT_IF_ERROR,
        REPORT_IF_NEEDED,
        REPORT_IF_HAS_VALUE,
        IGNORE_FROM_OBSERVABILITY,
        RESTART_IF_NEEDED
    }

    private static final Set<Policy> EMPTY_POLICIES = EnumSet.noneOf(Policy.class);

    /**
     * Collects the (indented) lines of a health report and renders them in a given format.
     */
    private static final class Report {

        private static final int INDENT_STEP = 2;

        /**
         * Tags the item with the lowest score and the groups which lead to it.
         */
        private static final String LOWEST_GLYPH = "⚑";

        private final RichText.Format format;
        private final List<RichText> lines = new ArrayList<>();
        private final Set<Trend> trends = EnumSet.noneOf(Trend.class);
        private boolean hasLowest;
        private int indent;

        private Report(RichText.Format format) {
            this.format = format;
        }

        void increaseIndent() {
            indent += INDENT_STEP;
        }

        void decreaseIndent() {
            indent = Math.max(0, indent - INDENT_STEP);
        }

        void line(RichText text) {
            // HTML collapses regular spaces, so indent with non-breaking spaces
            char space = format == RichText.Format.HTML ? ' ' : ' ';
            lines.add(RichText.of(String.valueOf(space).repeat(indent)).a(text));
        }

        /**
         * Adds a legend with the trends and the markers used by the report, if there are any.
         */
        void legend() {
            List<String> entries = new ArrayList<>();
            for (Trend trend : trends) {
                if (trend == Trend.UNKNOWN) continue;
                TrendIndicator indicator = Item.toIndicator(trend);
                entries.add(indicator.toText() + " " + indicator.toDescription().toLowerCase(Locale.ROOT));
            }
            if (hasLowest) entries.add(LOWEST_GLYPH + " lowest score");
            if (entries.isEmpty()) return;
            line(RichText.create());
            line(RichText.dim("Legend: " + String.join(", ", entries)));
        }

        String render() {
            String separator = format == RichText.Format.HTML ? "<br>" : "\n";
            return lines.stream().map(line -> line.render(format)).collect(Collectors.joining(separator));
        }
    }
}
