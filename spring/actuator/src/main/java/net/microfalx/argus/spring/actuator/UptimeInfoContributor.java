package net.microfalx.argus.spring.actuator;

import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

import static net.microfalx.lang.FormatterUtils.formatDuration;
import static net.microfalx.lang.JvmUtils.getStartupTime;
import static net.microfalx.lang.JvmUtils.getUptime;

/**
 * An {@link InfoContributor} which publishes when the process was started and for how long it has been running.
 */
public class UptimeInfoContributor implements InfoContributor {

    static final String NAME = "uptime";
    static final String STARTED_AT = "startedAt";
    static final String DURATION = "duration";

    // The startup time is recorded when JvmUtils is first used, so make sure it happens no later than the application
    // startup, instead of when the info is first requested
    private final ZonedDateTime startupTime = getStartupTime();

    @Override
    public void contribute(Info.Builder builder) {
        Map<String, Object> uptime = new LinkedHashMap<>();
        uptime.put(STARTED_AT, DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(startupTime));
        uptime.put(DURATION, formatDuration(getUptime()));
        builder.withDetail(NAME, uptime);
    }
}
