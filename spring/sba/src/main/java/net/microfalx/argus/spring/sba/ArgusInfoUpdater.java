package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.domain.entities.Instance;
import de.codecentric.boot.admin.server.domain.entities.InstanceRepository;
import de.codecentric.boot.admin.server.domain.values.Info;
import de.codecentric.boot.admin.server.services.ApiMediaTypeHandler;
import de.codecentric.boot.admin.server.services.InfoUpdater;
import de.codecentric.boot.admin.server.web.client.InstanceWebClient;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * An {@link InfoUpdater} which ignores how long an instance has been running ({@code uptime.duration}, published by
 * {@code argus-spring-actuator}).
 * <p>
 * SBA records an event (kept in the event store and shown in the Journal) every time the info of an instance changes,
 * and the duration is different on every poll. The UI reads the duration directly from the instance.
 */
class ArgusInfoUpdater extends InfoUpdater {

    private static final String UPTIME = "uptime";
    private static final String DURATION = "duration";

    ArgusInfoUpdater(InstanceRepository repository, InstanceWebClient instanceWebClient) {
        super(repository, instanceWebClient, new ApiMediaTypeHandler());
    }

    @Override
    protected Mono<Info> convertInfo(Instance instance, ClientResponse response) {
        return super.convertInfo(instance, response).map(ArgusInfoUpdater::withoutDuration);
    }

    static Info withoutDuration(Info info) {
        if (!(info.getValues().get(UPTIME) instanceof Map<?, ?> uptime) || !uptime.containsKey(DURATION)) return info;
        Map<Object, Object> stableUptime = new LinkedHashMap<>(uptime);
        stableUptime.remove(DURATION);
        Map<String, Object> values = new LinkedHashMap<>(info.getValues());
        values.put(UPTIME, stableUptime);
        return Info.from(values);
    }
}
