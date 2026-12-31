package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.domain.events.InstanceEvent;
import de.codecentric.boot.admin.server.eventstore.InstanceEventStore;
import de.codecentric.boot.admin.server.services.HealthGroupsCache;
import de.codecentric.boot.admin.server.services.InstanceRegistry;
import de.codecentric.boot.admin.server.web.AdminController;
import de.codecentric.boot.admin.server.web.InstancesController;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import reactor.core.publisher.Flux;

import java.util.Comparator;

/**
 * Replaces SBA's {@link InstancesController} to add the Argus health events (see {@link HealthEventCollector}) to
 * the instance events listed (and streamed) by {@code /instances/events}, which feed the Journal.
 * <p>
 * The health events are merged only into these responses: they never enter SBA's event store, so they do not
 * interfere with the instances (their versions, their state) or with the notifiers.
 */
@AdminController
@ResponseBody
public class ArgusInstancesController extends InstancesController {

    private final HealthEventCollector collector;

    public ArgusInstancesController(InstanceRegistry registry, InstanceEventStore eventStore,
                                    HealthGroupsCache healthGroupsCache,
                                    HealthEventCollector collector) {
        super(registry, eventStore, healthGroupsCache);
        this.collector = collector;
    }

    @Override
    @GetMapping(path = "/instances/events", produces = MediaType.APPLICATION_JSON_VALUE)
    public Flux<InstanceEvent> events() {
        return Flux.merge(super.events(), collector.getEvents())
                .sort(Comparator.comparing(InstanceEvent::getTimestamp));
    }

    @Override
    @GetMapping(path = "/instances/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<InstanceEvent>> eventStream() {
        return super.eventStream()
                .mergeWith(collector.stream().map(event -> ServerSentEvent.builder(event).build()));
    }
}
