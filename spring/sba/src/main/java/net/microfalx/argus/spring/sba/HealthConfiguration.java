package net.microfalx.argus.spring.sba;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableConfigurationProperties(HealthEventsProperties.class)
@EnableScheduling
public class HealthConfiguration {
}
