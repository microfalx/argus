package net.microfalx.argus.spring.actuator;

import net.microfalx.argus.api.Failure;
import net.microfalx.argus.diagnostics.Diagnostics;
import net.microfalx.argus.diagnostics.DiagnosticsService;
import net.microfalx.resource.MimeType;
import net.microfalx.resource.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.endpoint.InvalidEndpointRequestException;

import java.time.Duration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class DiagnosticsEndpointTest {

    @Test
    void listsSupportedTypes() {
        DiagnosticsEndpoint endpoint = new DiagnosticsEndpoint(() -> mock(DiagnosticsService.class));

        assertThat(endpoint.getTypes()).containsExactlyInAnyOrder("thread-dump", "histogram", "vm-report");
    }

    @Test
    void collectsThreadDump() {
        Diagnostics diagnostics = mockDiagnostics(Diagnostics.Type.THREAD_DUMP, "\"main\" #1 prio=5");
        DiagnosticsService diagnosticsService = mock(DiagnosticsService.class);
        when(diagnosticsService.collect(eq(Diagnostics.Type.THREAD_DUMP), any(), any())).thenReturn(diagnostics);

        DiagnosticsMetadata metadata = new DiagnosticsEndpoint(() -> diagnosticsService).collect("thread-dump");

        assertThat(metadata.getType()).isEqualTo(Diagnostics.Type.THREAD_DUMP);
        assertThat(metadata.getContent()).isEqualTo("\"main\" #1 prio=5");
        assertThat(metadata.getDurationMillis()).isEqualTo(25);
        assertThat(metadata.getFailure()).isNull();
    }

    @Test
    void acceptsEnumNames() {
        Diagnostics diagnostics = mockDiagnostics(Diagnostics.Type.HISTOGRAM, "num #instances #bytes class name");
        DiagnosticsService diagnosticsService = mock(DiagnosticsService.class);
        when(diagnosticsService.collect(eq(Diagnostics.Type.HISTOGRAM), any(), any())).thenReturn(diagnostics);

        DiagnosticsEndpoint endpoint = new DiagnosticsEndpoint(() -> diagnosticsService);

        assertThat(endpoint.collect("HISTOGRAM").getContent()).startsWith("num #instances");
    }

    @Test
    void collectsVmReport() {
        Diagnostics diagnostics = mockDiagnostics(Diagnostics.Type.VM_REPORT, "VM Info");
        DiagnosticsService diagnosticsService = mock(DiagnosticsService.class);
        when(diagnosticsService.collect(eq(Diagnostics.Type.VM_REPORT), any(), any())).thenReturn(diagnostics);

        DiagnosticsMetadata metadata = new DiagnosticsEndpoint(() -> diagnosticsService).collect("vm-report");

        assertThat(metadata.getType()).isEqualTo(Diagnostics.Type.VM_REPORT);
        assertThat(metadata.getContent()).isEqualTo("VM Info");
    }

    @Test
    void reportsFailure() {
        Diagnostics diagnostics = mockDiagnostics(Diagnostics.Type.HISTOGRAM, null);
        when(diagnostics.getFailure()).thenReturn(Failure.of(new IllegalStateException("MBean not available")));
        DiagnosticsService diagnosticsService = mock(DiagnosticsService.class);
        when(diagnosticsService.collect(eq(Diagnostics.Type.HISTOGRAM), any(), any())).thenReturn(diagnostics);

        DiagnosticsMetadata metadata = new DiagnosticsEndpoint(() -> diagnosticsService).collect("histogram");

        assertThat(metadata.getFailure()).contains("MBean not available");
        assertThat(metadata.getContent()).isNull();
    }

    @Test
    void rejectsUnsupportedTypes() {
        DiagnosticsService diagnosticsService = mock(DiagnosticsService.class);
        DiagnosticsEndpoint endpoint = new DiagnosticsEndpoint(() -> diagnosticsService);

        assertThatThrownBy(() -> endpoint.collect("heap-dump")).isInstanceOf(InvalidEndpointRequestException.class);
        assertThatThrownBy(() -> endpoint.collect("unknown")).isInstanceOf(InvalidEndpointRequestException.class);
        verifyNoInteractions(diagnosticsService);
    }

    @Test
    void failsWhenServiceUnavailable() {
        DiagnosticsEndpoint endpoint = new DiagnosticsEndpoint(() -> null);

        assertThatThrownBy(() -> endpoint.collect("thread-dump")).isInstanceOf(IllegalStateException.class);
    }

    private static Diagnostics mockDiagnostics(Diagnostics.Type type, String content) {
        Diagnostics diagnostics = mock(Diagnostics.class);
        when(diagnostics.getId()).thenReturn("1");
        when(diagnostics.getName()).thenReturn(type.name());
        when(diagnostics.getType()).thenReturn(type);
        when(diagnostics.getDuration()).thenReturn(Duration.ofMillis(25));
        when(diagnostics.getMimeType()).thenReturn(MimeType.TEXT_PLAIN);
        if (content != null) {
            when(diagnostics.exists()).thenReturn(true);
            when(diagnostics.isText()).thenReturn(true);
            when(diagnostics.getResource()).thenReturn(Resource.bytes(content.getBytes(UTF_8)));
        }
        return diagnostics;
    }
}
