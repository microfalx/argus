package net.microfalx.argus.spring.sba;

import de.codecentric.boot.admin.server.domain.values.Info;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ArgusInfoUpdaterTest {

    @Test
    void infoDoesNotChangeWithTheDuration() {
        Info first = ArgusInfoUpdater.withoutDuration(info("1m 5s"));
        Info second = ArgusInfoUpdater.withoutDuration(info("2m 5s"));

        assertThat(first).isEqualTo(second);
        assertThat(first.getValues()).containsEntry("build", Map.of("version", "1.0"))
                .containsEntry("uptime", Map.of("startedAt", "2026-12-27T10:00:00Z"));
    }

    @Test
    void otherInfoIsKept() {
        Info info = Info.from(Map.of("uptime", "5 days", "build", Map.of("version", "1.0")));
        assertThat(ArgusInfoUpdater.withoutDuration(info)).isSameAs(info);
        assertThat(ArgusInfoUpdater.withoutDuration(Info.empty())).isSameAs(Info.empty());
    }

    private static Info info(String duration) {
        return Info.from(Map.of("build", Map.of("version", "1.0"),
                "uptime", Map.of("startedAt", "2026-12-27T10:00:00Z", "duration", duration)));
    }
}
