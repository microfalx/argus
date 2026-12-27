package net.microfalx.argus.spring.actuator;

import net.microfalx.lang.JvmUtils;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.info.Info;

import java.time.OffsetDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UptimeInfoContributorTest {

    @Test
    @SuppressWarnings("unchecked")
    void contributesStartupTimeAndDuration() {
        Info.Builder builder = new Info.Builder();
        new UptimeInfoContributor().contribute(builder);

        Map<String, Object> uptime = (Map<String, Object>) builder.build().get("uptime");
        assertThat(uptime).containsOnlyKeys("startedAt", "duration");
        assertThat(OffsetDateTime.parse((String) uptime.get("startedAt")))
                .isEqualTo(JvmUtils.getStartupTime().toOffsetDateTime());
        assertThat((String) uptime.get("duration")).matches("\\d+\\S+( \\d+\\S+)?");
    }
}
