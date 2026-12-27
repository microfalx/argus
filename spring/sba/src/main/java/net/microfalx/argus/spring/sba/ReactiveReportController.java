package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.web.AdminController;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Serves the health reports of the monitored instances in a reactive SBA server, see {@link InstanceReportProxy}.
 */
@AdminController
public class ReactiveReportController {

    private final InstanceReportProxy proxy;

    public ReactiveReportController(InstanceReportProxy proxy) {
        this.proxy = proxy;
    }

    @GetMapping(InstanceReportProxy.PATH)
    public Mono<ResponseEntity<Flux<DataBuffer>>> report(@PathVariable("instanceId") String instanceId,
                                                         @RequestParam MultiValueMap<String, String> parameters) {
        return proxy.getReport(instanceId, parameters);
    }
}
