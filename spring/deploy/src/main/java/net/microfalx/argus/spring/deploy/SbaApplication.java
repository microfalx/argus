package net.microfalx.argus.spring.deploy;

import de.codecentric.boot.admin.server.config.EnableAdminServer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

/**
 * Spring Boot Admin server bundling the Argus UI extensions (Wallboard score, Issues, Alerts, Health Report).
 * <p>
 * This is the entry point of the container image built by this module; the default configuration lives in
 * {@code application.properties} and can be overridden with environment variables or an external configuration file.
 */
@SpringBootApplication
@EnableAdminServer
// the auto-configurations must not be scanned: their conditions would be evaluated too early, and fail
@ComponentScan(basePackages = {"net.microfalx.argus.spring.deploy", "net.microfalx.argus.spring.sba"},
        excludeFilters = @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class))
public class SbaApplication {

    public static void main(String[] args) {
        SpringApplication.run(SbaApplication.class, args);
    }
}
