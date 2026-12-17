package net.microfalx.argus.spring.actuator;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.ToString;
import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.Resource;
import net.microfalx.lang.IdentityAware;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import static net.microfalx.lang.FormatterUtils.formatNumber;

/**
 * The JSON representation of a {@link Health.Event}, as exposed by {@link HealthEventsEndpoint}.
 * <p>
 * Unlike the event itself, it carries the {@link Resource.Type resource type} (the store the event comes from), the
 * timestamp with its time zone (events are stored with a local time) and a one-line summary.
 */
@Getter
@ToString
public class HealthEventMetadata extends IdentityAware<String> {

    private String episodeId;
    private Health.Event.Kind kind;
    private Resource.Type resource;
    private Health.Type scope;
    private Health.Area from;
    private Health.Area to;
    private float score;
    private Health.Severity severity;
    private boolean episodeStart;
    private boolean episodeEnd;
    private ZonedDateTime createdAt;
    private String summary;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private Map<String, Float> groups;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<Item> items;

    public static HealthEventMetadata of(Resource.Type resource, Health.Event event) {
        HealthEventMetadata metadata = new HealthEventMetadata();
        metadata.setId(event.getId());
        metadata.episodeId = event.getEpisodeId();
        metadata.kind = event.getKind();
        metadata.resource = resource;
        metadata.scope = event.getScope();
        metadata.from = event.getFrom();
        metadata.to = event.getTo();
        metadata.score = event.getScore();
        metadata.severity = event.getSeverity();
        metadata.episodeStart = event.isEpisodeStart();
        metadata.episodeEnd = event.isEpisodeEnd();
        metadata.createdAt = event.getCreatedAt().atZone(ZoneId.systemDefault());
        metadata.groups = event.getGroups();
        metadata.items = event.getItems().stream().map(Item::of).toList();
        metadata.summary = getSummary(resource, event);
        return metadata;
    }

    private static String getSummary(Resource.Type resource, Health.Event event) {
        String direction = event.getKind() == Health.Event.Kind.DEGRADATION ? "degraded" : "recovered";
        StringBuilder builder = new StringBuilder();
        builder.append(capitalize(resource.name())).append(" health ").append(direction).append(" from ")
                .append(event.getFrom()).append(" to ").append(event.getTo())
                .append(" (score ").append(formatNumber(event.getScore(), 1)).append(")");
        if (!event.getItems().isEmpty()) {
            builder.append(", worst: ");
            boolean first = true;
            for (Health.Item item : event.getItems()) {
                if (!first) builder.append(", ");
                builder.append(item.getName()).append(' ').append(formatNumber(item.getScore(), 1));
                first = false;
            }
        }
        return builder.toString();
    }

    private static String capitalize(String value) {
        return value.charAt(0) + value.substring(1).toLowerCase();
    }

    /**
     * One of the lowest scored items of an event.
     */
    @Getter
    @ToString
    public static class Item {

        private String name;
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        private String group;
        private float score;
        private float value;
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        private String description;

        static Item of(Health.Item item) {
            Item metadata = new Item();
            metadata.name = item.getName();
            metadata.group = item.getGroup().orElse(null);
            metadata.score = item.getScore();
            metadata.value = item.getValue();
            metadata.description = item.getDescription();
            return metadata;
        }
    }
}
