package net.microfalx.argus.spring.actuator;

import lombok.Getter;
import lombok.ToString;
import net.microfalx.argus.diagnostics.Diagnostics;
import net.microfalx.lang.NamedIdentityAware;

import java.time.Duration;
import java.time.ZonedDateTime;

/**
 * A JSON friendly view of a (collected) {@link Diagnostics}, including its content when the diagnostics is text.
 */
@Getter
@ToString(exclude = "content")
public class DiagnosticsMetadata extends NamedIdentityAware<String> {

    private Diagnostics.Type type;
    private ZonedDateTime startTime;
    private ZonedDateTime endTime;
    private long durationMillis;
    private long size;
    private String mimeType;
    private String failure;
    private String content;

    public static DiagnosticsMetadata of(Diagnostics diagnostics) {
        DiagnosticsMetadata metadata = new DiagnosticsMetadata();
        metadata.setId(diagnostics.getId());
        metadata.setName(diagnostics.getName());
        metadata.setDescription(diagnostics.getDescription());
        metadata.type = diagnostics.getType();
        metadata.startTime = diagnostics.getStartTime();
        metadata.endTime = diagnostics.getEndTime();
        Duration duration = diagnostics.getDuration();
        metadata.durationMillis = duration != null ? duration.toMillis() : -1;
        metadata.size = diagnostics.getSize();
        metadata.mimeType = diagnostics.getMimeType().getValue();
        if (diagnostics.getFailure() != null) {
            metadata.failure = diagnostics.getFailure().getRootCauseDescription();
        } else if (diagnostics.exists() && diagnostics.isText()) {
            metadata.content = loadContent(diagnostics);
        }
        return metadata;
    }

    private static String loadContent(Diagnostics diagnostics) {
        try {
            return diagnostics.getResource().loadAsString();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load the content of diagnostics '" + diagnostics.getName() + "'", e);
        }
    }
}
