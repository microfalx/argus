package net.microfalx.argus.spring.actuator;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.ToString;
import net.microfalx.argus.api.Alert;
import net.microfalx.lang.IdentityAware;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;

import static net.microfalx.lang.FormatterUtils.formatElapsed;

/**
 * A JSON friendly view of an {@link Alert}.
 */
@Getter
@ToString
public class AlertMetadata extends IdentityAware<String> {

    /**
     * Orders alerts by severity (most severe first), then by most recent event.
     */
    public static final Comparator<Alert> ORDER = Comparator.comparing(AlertMetadata::severityOf).reversed()
            .thenComparing(Alert::getModifiedAt, Comparator.reverseOrder());

    private String message;
    private Alert.Severity severity;
    private boolean acknowledged;
    private int totalOccurrences;
    private int pendingOccurrences;
    private LocalDateTime createdAt;
    private LocalDateTime modifiedAt;
    private String age;
    private LocalDateTime acknowledgedAt;
    private String acknowledgedAge;
    private String failureClass;
    private String failureType;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private String failureStackTrace;

    /**
     * Creates a summary of an alert, without the stack trace.
     *
     * @param alert the alert
     * @return a non-null instance
     */
    public static AlertMetadata of(Alert alert) {
        return of(alert, false);
    }

    /**
     * Creates a view of an alert.
     *
     * @param alert      the alert
     * @param stackTrace {@code true} to include the stack trace of the failure, {@code false} otherwise
     * @return a non-null instance
     */
    public static AlertMetadata of(Alert alert, boolean stackTrace) {
        AlertMetadata metadata = new AlertMetadata();
        metadata.setId(alert.getId());
        metadata.message = alert.getMessage();
        metadata.severity = severityOf(alert);
        metadata.acknowledged = alert.isAcknowledged();
        metadata.totalOccurrences = alert.getTotalOccurrences();
        metadata.pendingOccurrences = alert.getPendingOccurrences();
        metadata.createdAt = alert.getCreatedAt();
        metadata.modifiedAt = alert.getModifiedAt();
        metadata.failureClass = alert.getFailureClass();
        metadata.failureType = alert.getFailureType();
        if (stackTrace) metadata.failureStackTrace = alert.getFailureStackTrace();
        if (metadata.modifiedAt != null) {
            metadata.age = formatElapsed(Duration.between(metadata.modifiedAt, LocalDateTime.now()));
        }
        metadata.acknowledgedAt = alert.getAcknowledgedAt();
        if (metadata.acknowledgedAt != null) {
            metadata.acknowledgedAge = formatElapsed(Duration.between(metadata.acknowledgedAt, LocalDateTime.now()));
        }
        return metadata;
    }

    static Alert.Severity severityOf(Alert alert) {
        return alert.getLevel() != null ? alert.getSeverity() : Alert.Severity.INFO;
    }
}
