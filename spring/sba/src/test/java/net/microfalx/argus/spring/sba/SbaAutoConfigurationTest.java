package net.microfalx.argus.spring.sba;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.codecentric.boot.admin.server.config.AdminServerAutoConfiguration;
import de.codecentric.boot.admin.server.config.AdminServerMarkerConfiguration;
import de.codecentric.boot.admin.server.domain.values.InstanceId;
import de.codecentric.boot.admin.server.services.InfoUpdater;
import de.codecentric.boot.admin.server.web.InstancesController;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.client.RestTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.web.reactive.function.client.WebClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SbaAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class, RestTemplateAutoConfiguration.class,
                    WebClientAutoConfiguration.class, AdminServerAutoConfiguration.class, SbaAutoConfiguration.class,
                    InfoAutoConfiguration.class))
            .withUserConfiguration(AdminServerMarkerConfiguration.class);

    @Test
    void instancesControllerIsReplaced() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(InstancesController.class);
            assertThat(context.getBean(InstancesController.class)).isInstanceOf(ArgusInstancesController.class);
            assertThat(context).hasSingleBean(HealthEventCollector.class);
        });
    }

    @Test
    void infoUpdaterIsReplaced() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(InfoUpdater.class);
            assertThat(context.getBean(InfoUpdater.class)).isInstanceOf(ArgusInfoUpdater.class);
        });
    }

    @Test
    void canBeDisabled() {
        contextRunner.withPropertyValues("argus.sba.health-events.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(HealthEventCollector.class);
            assertThat(context.getBean(InstancesController.class)).isNotInstanceOf(ArgusInstancesController.class);
        });
    }

    @Test
    void healthEventsAreSerializedLikeInstanceEvents() {
        contextRunner.run(context -> {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            HealthInstanceEvent event = new HealthInstanceEvent(InstanceId.of("abc"), 1, HealthInstanceEvent.DEGRADED,
                    Instant.parse("2026-12-16T11:00:00Z"), "e1", Map.of("summary", "Service health degraded"));

            Map<String, Object> json = mapper.readValue(mapper.writeValueAsString(event),
                    new TypeReference<Map<String, Object>>() {
                    });

            assertThat(json.get("instance")).isEqualTo("abc");
            assertThat(json.get("type")).isEqualTo(HealthInstanceEvent.DEGRADED);
            assertThat(json.get("timestamp")).isNotNull();
            assertThat(json.get("health")).isEqualTo(Map.of("summary", "Service health degraded"));
            assertThat(json).doesNotContainKey("eventId");
        });
    }
}
