package net.microfalx.argus.spring.actuator;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.microfalx.lang.UriUtils;
import net.microfalx.metrics.Metrics;
import net.microfalx.metrics.Summary;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.time.Duration;

import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.StringUtils.addStartSlash;

public class ActuatorRequestInterceptor implements AsyncHandlerInterceptor {

    private static final Metrics METRICS = Metrics.of("Actuator").withGroup("Requests");

    private static final String START_TIME_ATTRIBUTE = ActuatorRequestInterceptor.class.getName() + ".startTime";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (request.getAttribute(START_TIME_ATTRIBUTE) == null) {
            request.setAttribute(START_TIME_ATTRIBUTE, System.nanoTime());
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        Long startTime = (Long) request.getAttribute(START_TIME_ATTRIBUTE);
        request.removeAttribute(START_TIME_ATTRIBUTE);
        if (startTime == null) return;
        String matchedPattern = getRequestPattern(request);
        Summary summary = METRICS.getSummary(matchedPattern);
        summary.record(Duration.ofNanos(System.nanoTime() - startTime));
    }

    public static String getRequestPattern(HttpServletRequest request) {
        requireNonNull(request);
        String matchedPattern = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (matchedPattern == null) matchedPattern = UriUtils.getRootPath(request.getRequestURI(), -1);
        return addStartSlash(matchedPattern);
    }
}
