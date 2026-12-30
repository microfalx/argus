package net.microfalx.argus.report.fragment;

import lombok.extern.slf4j.Slf4j;
import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Resource;
import net.microfalx.argus.report.AbstractFragmentProvider;
import net.microfalx.argus.report.Fragment;
import net.microfalx.argus.report.Report;
import net.microfalx.argus.report.Template;
import net.microfalx.lang.annotation.Provider;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

import static net.microfalx.lang.StringUtils.capitalizeWords;

@SuppressWarnings("unused")
@Provider
@Slf4j
public class HealthProvider extends AbstractFragmentProvider {

    private static final String GROUP_SEPARATOR = " / ";

    @Override
    public Fragment create() {
        return Fragment.builder("Health").template("health")
                .icon("fa-solid fa-kit-medical")
                .order(20)
                .build();
    }

    @Override
    public void update(Template template) {
        doUpdate(template);
    }

    static void doUpdate(Template template) {
        HealthService healthService = HealthService.getInstance();
        template.addVariable("serviceResource", getResource(healthService, Resource.Type.SERVICE));
        template.addVariable("serverResource", getResource(healthService, Resource.Type.SERVER));
        template.addVariable("databaseResource", getResource(healthService, Resource.Type.DATABASE));
        template.addVariable("cacheResource", getResource(healthService, Resource.Type.CACHE));
        template.addVariable("brokerResource", getResource(healthService, Resource.Type.BROKER));
        List<ResourceDegradations> degradations = getDegradations(healthService);
        template.addVariable("degradations", degradations);
        template.addVariable("degradationsCount", degradations.stream().mapToInt(ResourceDegradations::count).sum());
    }

    private static Resource getResource(HealthService healthService, Resource.Type type) {
        try {
            Resource resource = healthService.getResource(type);
            Health health = resource.getHealth();
            if (type == Resource.Type.SERVICE || type == Resource.Type.SERVER) {
                return resource;
            } else {
                return health.getGroups().stream().anyMatch(Health.Group::hasReportItems) ? resource : null;
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Returns the degradation episodes which overlap the report interval, counted per resource, per group and
     * per item.
     * <p>
     * An episode starts when a resource leaves the healthy area and ends when it returns to it; its events are
     * loaded up to the end of the report, so an episode which started before the report interval is included,
     * with its duration clipped to the interval.
     *
     * @return a non-null instance, only resources with degradations are included
     */
    private static List<ResourceDegradations> getDegradations(HealthService healthService) {
        Report report = Report.current();
        return report.getAttribute("degradations", () -> {
            LocalDateTime start = report.getStartTime().toLocalDateTime();
            LocalDateTime end = report.getEndTime().toLocalDateTime();
            List<ResourceDegradations> result = new ArrayList<>();
            for (Resource.Type type : Resource.Type.class.getEnumConstants()) {
                Collection<Health.Event> events;
                try {
                    events = healthService.getEvents(type, null, end);
                } catch (Exception e) {
                    LOGGER.atError().setCause(e).log("Failed to get health events for type {}", type);
                    continue;
                }
                List<Episode> episodes = getEpisodes(events, start, end);
                if (episodes.isEmpty()) continue;
                result.add(aggregate(type, getResourceName(healthService, type), episodes));
            }
            return result;
        });
    }

    private static List<Episode> getEpisodes(Collection<Health.Event> events, LocalDateTime start, LocalDateTime end) {
        Map<String, List<Health.Event>> eventsByEpisode = new LinkedHashMap<>();
        events.stream().filter(event -> event.getCreatedAt() != null)
                .sorted(Comparator.comparing(Health.Event::getCreatedAt))
                .forEach(event -> eventsByEpisode.computeIfAbsent(event.getEpisodeId(), id -> new ArrayList<>()).add(event));
        LocalDateTime now = LocalDateTime.now();
        List<Episode> episodes = new ArrayList<>();
        for (List<Health.Event> episodeEvents : eventsByEpisode.values()) {
            // the first event is the start of the episode, unless it expired, then the oldest event is the best guess
            LocalDateTime startedAt = episodeEvents.getFirst().getCreatedAt();
            Health.Event last = episodeEvents.getLast();
            LocalDateTime endedAt = last.isEpisodeEnd() ? last.getCreatedAt() : null;
            if (startedAt.isAfter(end) || (endedAt != null && endedAt.isBefore(start))) continue;
            LocalDateTime from = startedAt.isBefore(start) ? start : startedAt;
            LocalDateTime to = endedAt != null ? endedAt : (now.isBefore(end) ? now : end);
            if (to.isAfter(end)) to = end;
            Duration duration = to.isAfter(from) ? Duration.between(from, to) : Duration.ZERO;
            List<Health.Event> degradations = episodeEvents.stream()
                    .filter(event -> event.getKind() == Health.Event.Kind.DEGRADATION).toList();
            episodes.add(new Episode(startedAt, endedAt == null, duration, degradations));
        }
        return episodes;
    }

    private static ResourceDegradations aggregate(Resource.Type type, String name, List<Episode> episodes) {
        Stats resourceStats = new Stats();
        Map<String, Stats> groupStats = new LinkedHashMap<>();
        Map<String, Map<String, Stats>> itemStats = new HashMap<>();
        boolean ongoing = false;
        for (Episode episode : episodes) {
            resourceStats.add(episode.startedAt(), episode.duration());
            ongoing |= episode.ongoing();
            // a group or an item is counted once per episode, detected when it was first part of a degradation
            Map<String, LocalDateTime> degradedGroups = new LinkedHashMap<>();
            Map<String, Map<String, LocalDateTime>> degradedItems = new HashMap<>();
            for (Health.Event degradation : episode.degradations()) {
                LocalDateTime createdAt = degradation.getCreatedAt();
                degradation.getGroups().forEach((group, score) -> {
                    if (score != Health.NA && score < Health.WARNING) degradedGroups.putIfAbsent(group, createdAt);
                });
                for (Health.Item item : degradation.getItems()) {
                    String group = getTopLevelGroup(item);
                    degradedItems.computeIfAbsent(group, g -> new HashMap<>()).putIfAbsent(item.getName(), createdAt);
                    // items with issues imply a degraded group, even if the group was not captured with a low score
                    degradedGroups.putIfAbsent(group, createdAt);
                }
            }
            degradedGroups.forEach((group, detectedAt) -> groupStats.computeIfAbsent(group, g -> new Stats())
                    .add(detectedAt, episode.duration()));
            degradedItems.forEach((group, items) -> items.forEach((item, detectedAt) ->
                    itemStats.computeIfAbsent(group, g -> new HashMap<>()).computeIfAbsent(item, i -> new Stats())
                            .add(detectedAt, episode.duration())));
        }
        List<GroupDegradations> groups = groupStats.entrySet().stream()
                .map(e -> new GroupDegradations(e.getKey(), e.getValue().count, e.getValue().duration,
                        e.getValue().first, e.getValue().last, toItems(itemStats.get(e.getKey()))))
                .sorted(Comparator.comparingInt(GroupDegradations::count).reversed())
                .toList();
        return new ResourceDegradations(type, name, resourceStats.count, resourceStats.duration, ongoing,
                resourceStats.first, resourceStats.last, groups);
    }

    private static List<ItemDegradations> toItems(Map<String, Stats> stats) {
        if (stats == null) return List.of();
        return stats.entrySet().stream()
                .map(e -> new ItemDegradations(e.getKey(), e.getValue().count, e.getValue().duration,
                        e.getValue().first, e.getValue().last))
                .sorted(Comparator.comparingInt(ItemDegradations::count).reversed()
                        .thenComparing(ItemDegradations::name))
                .toList();
    }

    private static String getTopLevelGroup(Health.Item item) {
        String group = item.getGroup().orElse("General");
        int index = group.indexOf(GROUP_SEPARATOR);
        return index > 0 ? group.substring(0, index) : group;
    }

    private static String getResourceName(HealthService healthService, Resource.Type type) {
        String typeName = capitalizeWords(type.name().toLowerCase());
        try {
            Resource resource = healthService.getResource(type);
            String name = resource.getName();
            return name != null && !name.isEmpty() && !name.equalsIgnoreCase(typeName)
                    ? typeName + " (" + name + ")" : typeName;
        } catch (Exception e) {
            return typeName;
        }
    }

    /**
     * The degradation episodes of a resource (type) in the report interval.
     *
     * @param type     the resource type
     * @param name     the display name of the resource
     * @param count    the number of episodes
     * @param duration the time spent unhealthy, within the report interval
     * @param ongoing  {@code true} if the resource is still unhealthy
     * @param first    the start of the earliest episode
     * @param last     the start of the latest episode
     * @param groups   the degraded groups, most degraded first
     */
    public record ResourceDegradations(Resource.Type type, String name, int count, Duration duration, boolean ongoing,
                                       LocalDateTime first, LocalDateTime last, List<GroupDegradations> groups) {
    }

    /**
     * The degradation episodes in which a (top level) group was degraded.
     *
     * @param name     the group name
     * @param count    the number of episodes
     * @param duration the duration of these episodes, within the report interval
     * @param first    the earliest time the group was detected as degraded
     * @param last     the latest time the group was detected as degraded
     * @param items    the degraded items of the group, most degraded first
     */
    public record GroupDegradations(String name, int count, Duration duration, LocalDateTime first, LocalDateTime last,
                                    List<ItemDegradations> items) {
    }

    /**
     * The degradation episodes in which an item was among the lowest scored items of a degradation.
     *
     * @param name     the item name
     * @param count    the number of episodes
     * @param duration the duration of these episodes, within the report interval
     * @param first    the earliest time the item was detected as degraded
     * @param last     the latest time the item was detected as degraded
     */
    public record ItemDegradations(String name, int count, Duration duration, LocalDateTime first, LocalDateTime last) {
    }

    /**
     * A degradation episode, from leaving the healthy area to returning to it.
     *
     * @param startedAt    the time when the episode started
     * @param ongoing      {@code true} if the resource did not recover (yet)
     * @param duration     the duration of the episode, within the report interval
     * @param degradations the degradation events of the episode (the start and the escalations)
     */
    private record Episode(LocalDateTime startedAt, boolean ongoing, Duration duration,
                           List<Health.Event> degradations) {
    }

    /**
     * Accumulates the number of episodes, their duration and the earliest/latest time when they were detected.
     */
    private static final class Stats {

        private int count;
        private Duration duration = Duration.ZERO;
        private LocalDateTime first;
        private LocalDateTime last;

        private void add(LocalDateTime detectedAt, Duration duration) {
            count++;
            this.duration = this.duration.plus(duration);
            if (detectedAt == null) return;
            if (first == null || detectedAt.isBefore(first)) first = detectedAt;
            if (last == null || detectedAt.isAfter(last)) last = detectedAt;
        }
    }
}
