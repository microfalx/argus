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
     * Orders alerts by severity (most severe first), then by most recent detection.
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
    private String createdAge;
    private String modifiedAge;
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
        metadata.createdAge = ageOf(metadata.createdAt);
        metadata.modifiedAge = ageOf(metadata.modifiedAt);
        metadata.acknowledgedAt = alert.getAcknowledgedAt();
        metadata.acknowledgedAge = ageOf(metadata.acknowledgedAt);
        return metadata;
    }

    /**
     * Returns how long ago a timestamp was, in a human friendly format.
     *
     * @param timestamp the timestamp, can be null
     * @return the elapsed time, {@code null} if the timestamp is null
     */
    static String ageOf(LocalDateTime timestamp) {
        return timestamp != null ? formatElapsed(Duration.between(timestamp, LocalDateTime.now())) : null;
    }

    static Alert.Severity severityOf(Alert alert) {
        return alert.getLevel() != null ? alert.getSeverity() : Alert.Severity.INFO;
    }
}
