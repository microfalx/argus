package net.microfalx.argus.spring.actuator;

import lombok.Getter;
import lombok.ToString;
import net.microfalx.argus.api.Issue;
import net.microfalx.lang.NamedIdentityAware;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.Map;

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
            .thenComparing(Issue::getModifiedAt, Comparator.reverseOrder());

    private Issue.Type type;
    private Issue.Severity severity;
    private String module;
    private int totalOccurrences;
    private int pendingOccurrences;
    private LocalDateTime createdAt;
    private LocalDateTime modifiedAt;
    private String createdAge;
    private String modifiedAge;
    private LocalDateTime acknowledgedAt;
    private String acknowledgedAge;
    private Map<String, Object> attributes;
    private String attributesDescription;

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
        metadata.createdAt = issue.getCreatedAt();
        metadata.modifiedAt = issue.getModifiedAt();
        metadata.attributes = issue.getAttributes();
        metadata.attributesDescription = issue.getAttributesDescription();
        metadata.createdAge = AlertMetadata.ageOf(metadata.createdAt);
        metadata.modifiedAge = AlertMetadata.ageOf(metadata.modifiedAt);
        metadata.acknowledgedAt = issue.getAcknowledgedAt();
        metadata.acknowledgedAge = AlertMetadata.ageOf(metadata.acknowledgedAt);
        return metadata;
    }
}
