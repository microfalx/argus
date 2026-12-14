package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.diagnostics.Diagnostics;
import net.microfalx.argus.diagnostics.DiagnosticsService;
import org.springframework.boot.actuate.endpoint.InvalidEndpointRequestException;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Exposes the collection of diagnostics (on demand) through Spring Boot Actuator.
 * <ul>
 *     <li>{@code GET /actuator/diagnostics} - lists the diagnostics types which can be collected</li>
 *     <li>{@code POST /actuator/diagnostics/thread-dump} - collects a thread dump and returns it</li>
 *     <li>{@code POST /actuator/diagnostics/histogram} - collects a memory histogram (live objects, which
 *     triggers a full GC) and returns it</li>
 *     <li>{@code POST /actuator/diagnostics/vm-report} - collects a VM report (VM info and native memory) and
 *     returns it</li>
 * </ul>
 * The collection is synchronous: the response carries the diagnostics (see {@link DiagnosticsMetadata}), with its
 * content, or the failure if the collection failed. The diagnostics is also kept by the {@link DiagnosticsService}.
 */
@Endpoint(id = "diagnostics")
public class DiagnosticsEndpoint {

    /**
     * The diagnostics which can be collected on demand: text, and cheap enough to collect from a UI.
     */
    static final Set<Diagnostics.Type> SUPPORTED_TYPES = EnumSet.of(Diagnostics.Type.THREAD_DUMP,
            Diagnostics.Type.HISTOGRAM, Diagnostics.Type.VM_REPORT);

    private static final String DESCRIPTION = "Collected on demand through the actuator";

    private final Supplier<DiagnosticsService> diagnosticsServiceSupplier;

    public DiagnosticsEndpoint() {
        this(DiagnosticsService::getInstance);
    }

    DiagnosticsEndpoint(Supplier<DiagnosticsService> diagnosticsServiceSupplier) {
        this.diagnosticsServiceSupplier = diagnosticsServiceSupplier;
    }

    @ReadOperation
    public Collection<String> getTypes() {
        return SUPPORTED_TYPES.stream().map(DiagnosticsEndpoint::toSelector).toList();
    }

    @WriteOperation
    public DiagnosticsMetadata collect(@Selector String type) {
        Diagnostics.Type diagnosticsType = parseType(type);
        Diagnostics diagnostics = getDiagnosticsService().collect(diagnosticsType, getName(diagnosticsType), DESCRIPTION);
        return DiagnosticsMetadata.of(diagnostics);
    }

    static String toSelector(Diagnostics.Type type) {
        return type.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static String getName(Diagnostics.Type type) {
        return switch (type) {
            case THREAD_DUMP -> "Thread Dump";
            case HISTOGRAM -> "Memory Histogram";
            case VM_REPORT -> "VM Report";
            default -> type.name();
        };
    }

    private static Diagnostics.Type parseType(String type) {
        Diagnostics.Type diagnosticsType;
        try {
            diagnosticsType = Diagnostics.Type.valueOf(type.toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (Exception e) {
            diagnosticsType = null;
        }
        if (diagnosticsType == null || !SUPPORTED_TYPES.contains(diagnosticsType)) {
            throw new InvalidEndpointRequestException("Unsupported diagnostics type: " + type,
                    "Unsupported diagnostics type, expected one of " + SUPPORTED_TYPES);
        }
        return diagnosticsType;
    }

    private DiagnosticsService getDiagnosticsService() {
        DiagnosticsService diagnosticsService;
        try {
            diagnosticsService = diagnosticsServiceSupplier.get();
        } catch (Exception e) {
            throw new IllegalStateException("Argus DiagnosticsService is unavailable", e);
        }
        if (diagnosticsService == null) throw new IllegalStateException("Argus DiagnosticsService is unavailable");
        return diagnosticsService;
    }
}
