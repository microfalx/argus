package net.microfalx.argus.spring.actuator;

import lombok.Getter;
import lombok.ToString;
import net.microfalx.argus.api.Issue;
import net.microfalx.lang.NamedIdentityAware;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.Map;

import static net.microfalx.lang.FormatterUtils.formatElapsed;

/**
 * A JSON friendly view of an {@link Issue}.
 */
@Getter
@ToString
public class IssueMetadata extends NamedIdentityAware<String> {

    /**
     * Orders issues by severity (most severe first), then by most recent detection.
     */
    public static final Comparator<Issue> ORDER = Comparator.comparing(Issue::getSeverity).reversed()
            .thenComparing(Issue::getLastDetectedAt, Comparator.reverseOrder());

    private Issue.Type type;
    private Issue.Severity severity;
    private String module;
    private int totalOccurrences;
    private int pendingOccurrences;
    private LocalDateTime firstDetectedAt;
    private LocalDateTime lastDetectedAt;
    private String age;
    private LocalDateTime acknowledgedAt;
    private String acknowledgedAge;
    private Map<String, Object> attributes;

    public static IssueMetadata of(Issue issue) {
        IssueMetadata metadata = new IssueMetadata();
        metadata.setId(issue.getId());
        metadata.setName(issue.getName());
        metadata.setDescription(issue.getDescription());
        metadata.type = issue.getType();
        metadata.severity = issue.getSeverity();
        metadata.module = issue.getModule();
        metadata.totalOccurrences = issue.getTotalOccurrences();
        metadata.pendingOccurrences = issue.getPendingOccurrences();
        metadata.firstDetectedAt = issue.getFirstDetectedAt();
        metadata.lastDetectedAt = issue.getLastDetectedAt();
        metadata.attributes = issue.getAttributes();
        if (issue.getLastDetectedAt() != null) {
            metadata.age = formatElapsed(Duration.between(issue.getLastDetectedAt(), LocalDateTime.now()));
        }
        metadata.acknowledgedAt = issue.getAcknowledgedAt();
        if (metadata.acknowledgedAt != null) {
            metadata.acknowledgedAge = formatElapsed(Duration.between(metadata.acknowledgedAt, LocalDateTime.now()));
        }
        return metadata;
    }
}
