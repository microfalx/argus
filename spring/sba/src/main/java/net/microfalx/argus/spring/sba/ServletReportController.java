package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.web.AdminController;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import reactor.core.publisher.Flux;

import java.io.InputStream;

/**
 * Serves the health reports of the monitored instances in a servlet-based SBA server, see {@link InstanceReportProxy}.
 */
@AdminController
public class ServletReportController {

    private static final int BUFFER_COUNT = 16;

    private final InstanceReportProxy proxy;

    public ServletReportController(InstanceReportProxy proxy) {
        this.proxy = proxy;
    }

    @GetMapping(InstanceReportProxy.PATH)
    public ResponseEntity<StreamingResponseBody> report(@PathVariable("instanceId") String instanceId,
                                                        @RequestParam MultiValueMap<String, String> parameters) {
        ResponseEntity<Flux<DataBuffer>> response = proxy.getReport(instanceId, parameters).block();
        return ResponseEntity.status(response.getStatusCode()).headers(response.getHeaders()).body(outputStream -> {
            // written by this thread, a slow browser must not block the event loop of the client
            try (InputStream inputStream = DataBufferUtils.subscriberInputStream(response.getBody(), BUFFER_COUNT)) {
                inputStream.transferTo(outputStream);
            }
        });
    }
}
