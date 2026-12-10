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
                return health.getGroups().isEmpty() ? null : resource;
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Returns the degradations recorded in the report interval, counted per resource, per group and per item.
     *
     * @return a non-null instance, only resources with degradations are included
     */
    private static List<ResourceDegradations> getDegradations(HealthService healthService) {
        Report report = Report.current();
        return report.getAttribute("degradations", () -> {
            List<ResourceDegradations> result = new ArrayList<>();
            for (Resource.Type type : Resource.Type.class.getEnumConstants()) {
                Collection<Health.Degradation> degradations;
                try {
                    degradations = healthService.getDegradations(type, report.getStartTime().toLocalDateTime(),
                            report.getEndTime().toLocalDateTime());
                } catch (Exception e) {
                    LOGGER.atError().setCause(e).log("Failed to get degradations for type {}", type);
                    continue;
                }
                if (degradations.isEmpty()) continue;
                result.add(aggregate(type, getResourceName(healthService, type), degradations));
            }
            return result;
        });
    }

    private static ResourceDegradations aggregate(Resource.Type type, String name, Collection<Health.Degradation> degradations) {
        Stats resourceStats = new Stats();
        Map<String, Stats> groupStats = new LinkedHashMap<>();
        Map<String, Map<String, Stats>> itemStats = new HashMap<>();
        for (Health.Degradation degradation : degradations) {
            LocalDateTime createdAt = degradation.getCreatedAt();
            resourceStats.add(createdAt);
            Set<String> degradedGroups = new LinkedHashSet<>();
            degradation.getGroups().forEach((group, score) -> {
                if (score != Health.NA && score < Health.WARNING) degradedGroups.add(group);
            });
            for (Health.Item item : degradation.getItems()) {
                String group = getTopLevelGroup(item);
                itemStats.computeIfAbsent(group, g -> new HashMap<>())
                        .computeIfAbsent(item.getName(), i -> new Stats()).add(createdAt);
                // items with issues imply a degraded group, even if the group was not captured with a low score
                degradedGroups.add(group);
            }
            degradedGroups.forEach(group -> groupStats.computeIfAbsent(group, g -> new Stats()).add(createdAt));
        }
        List<GroupDegradations> groups = groupStats.entrySet().stream()
                .map(e -> new GroupDegradations(e.getKey(), e.getValue().count, e.getValue().first,
                        e.getValue().last, toItems(itemStats.get(e.getKey()))))
                .sorted(Comparator.comparingInt(GroupDegradations::count).reversed())
                .toList();
        return new ResourceDegradations(type, name, resourceStats.count, resourceStats.first, resourceStats.last, groups);
    }

    private static List<ItemDegradations> toItems(Map<String, Stats> stats) {
        if (stats == null) return List.of();
        return stats.entrySet().stream()
                .map(e -> new ItemDegradations(e.getKey(), e.getValue().count, e.getValue().first, e.getValue().last))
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
     * The number of degradations of a resource (type) in the report interval.
     *
     * @param type   the resource type
     * @param name   the display name of the resource
     * @param count  the number of degradations
     * @param first  the time of the earliest degradation
     * @param last   the time of the latest degradation
     * @param groups the degraded groups, most degraded first
     */
    public record ResourceDegradations(Resource.Type type, String name, int count, LocalDateTime first,
                                       LocalDateTime last, List<GroupDegradations> groups) {
    }

    /**
     * The number of degradations in which a (top level) group was degraded.
     *
     * @param name  the group name
     * @param count the number of degradations
     * @param first the time of the earliest degradation
     * @param last  the time of the latest degradation
     * @param items the degraded items of the group, most degraded first
     */
    public record GroupDegradations(String name, int count, LocalDateTime first, LocalDateTime last,
                                    List<ItemDegradations> items) {
    }

    /**
     * The number of degradations in which an item was among the lowest scored items.
     *
     * @param name  the item name
     * @param count the number of degradations
     * @param first the time of the earliest degradation
     * @param last  the time of the latest degradation
     */
    public record ItemDegradations(String name, int count, LocalDateTime first, LocalDateTime last) {
    }

    /**
     * Accumulates the number of degradations and the earliest/latest time when they were detected.
     */
    private static final class Stats {

        private int count;
        private LocalDateTime first;
        private LocalDateTime last;

        private void add(LocalDateTime createdAt) {
            count++;
            if (createdAt == null) return;
            if (first == null || createdAt.isBefore(first)) first = createdAt;
            if (last == null || createdAt.isAfter(last)) last = createdAt;
        }
    }
}
