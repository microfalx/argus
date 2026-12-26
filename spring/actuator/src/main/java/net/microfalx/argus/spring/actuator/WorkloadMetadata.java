package net.microfalx.argus.spring.actuator;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.ToString;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Workload;
import net.microfalx.lang.NamedIdentityAware;

import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * The representation of a {@link Workload}: the work in flight now, the work finished since startup and the statistics
 * over the last 5 minutes; the metrics which are not supported by the workload are left out.
 */
@Getter
@ToString(callSuper = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class WorkloadMetadata extends NamedIdentityAware<String> {

    private Workload.Type type;
    private boolean informational;
    private Integer active;
    private Integer maxActive;
    private Integer waiting;
    private Integer queued;
    private Integer queueCapacity;
    private Long completed;
    private Long failed;
    private Long rejected;
    private WorkloadStatistics last5m;

    public static WorkloadMetadata of(HealthService healthService, Workload workload) {
        WorkloadMetadata metadata = new WorkloadMetadata();
        metadata.setId(workload.getId());
        metadata.setName(workload.getName());
        metadata.setDescription(workload.getDescription());
        metadata.type = workload.getType();
        metadata.informational = workload.isInformational();
        metadata.active = toNullable(workload.getActive());
        metadata.maxActive = toNullable(workload.getMaxActive());
        metadata.waiting = toNullable(workload.getWaiting());
        metadata.queued = toNullable(workload.getQueued());
        metadata.queueCapacity = toNullable(workload.getQueueCapacity());
        metadata.completed = toNullable(workload.getCompleted());
        metadata.failed = toNullable(workload.getFailed());
        metadata.rejected = toNullable(workload.getRejected());
        metadata.last5m = WorkloadStatistics.of(healthService, workload);
        return metadata;
    }

    private static Integer toNullable(OptionalInt value) {
        return value.isPresent() ? value.getAsInt() : null;
    }

    private static Long toNullable(OptionalLong value) {
        return value.isPresent() ? value.getAsLong() : null;
    }
}
