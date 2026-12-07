package net.microfalx.argus.spring.deploy;

import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.HealthSettings;
import net.microfalx.argus.api.LoggerService;
import net.microfalx.argus.api.LoggerSettings;
import net.microfalx.lang.JvmUtils;
import net.microfalx.resource.FileResource;
import net.microfalx.resource.ResourceException;
import net.microfalx.resource.ResourceFactory;
import net.microfalx.service.api.ServiceLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.boot.context.event.SpringApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

import java.io.File;
import java.util.Map;
import java.util.UUID;

import static net.microfalx.lang.ExceptionUtils.getRootCauseDescription;
import static net.microfalx.lang.StringUtils.isEmpty;
import static net.microfalx.lang.StringUtils.isNotEmpty;

/**
 * Wires the Argus services into the SBA application so it monitors itself, the same way Bootstrap does it for
 * its applications:
 * <ul>
 *     <li>sets up the JVM directories (variable, cache, temporary) under a single variable directory</li>
 *     <li>registers the logger service early (lazy mode), so logs are captured, counted and turned into alerts</li>
 *     <li>configures the health report token</li>
 *     <li>marks the service locator ready once the application started</li>
 * </ul>
 */
public class ArgusApplicationListener implements ApplicationListener<SpringApplicationEvent>, Ordered {

    /**
     * The directory where logs are stored (maps to the {@code ARGUS_LOGGER_DIRECTORY} environment variable).
     */
    static final String LOGGER_DIRECTORY_PROPERTY = "argus.logger.directory";

    /**
     * The token which gives access to the health report without authentication (maps to the
     * {@code ARGUS_REPORT_TOKEN} environment variable); a random one is generated if not set.
     */
    static final String REPORT_TOKEN_PROPERTY = "argus.report.token";

    /**
     * The directory where the SBA stores its data (maps to the {@code SBA_VAR_DIRECTORY} environment variable);
     * if not set, the default JVM variable directory is used.
     */
    static final String VAR_DIRECTORY_PROPERTY = "sba.var.directory";

    private static final String TRANSIENT_DIRECTORY_NAME = "tmp";

    private File initialVariableDirectory;
    private File initialTemporaryDirectory;
    private File persistedDirectory;
    private File transientDirectory;

    @Override
    public void onApplicationEvent(SpringApplicationEvent event) {
        if (event instanceof ApplicationEnvironmentPreparedEvent environmentPreparedEvent) {
            initializeOpenActuator(environmentPreparedEvent.getEnvironment());
            initializeDirectories(environmentPreparedEvent.getEnvironment());
            initializeLoggers(environmentPreparedEvent.getEnvironment());
        } else if (event instanceof ApplicationStartedEvent startedEvent) {
            initializeServices(startedEvent.getApplicationContext().getEnvironment());
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 100;
    }

    /**
     * Without security nobody is ever "authorized", so health details would never be visible (not even to the SBA
     * polling itself); show them always. Placed after the environment variables, so they can still override it.
     */
    private void initializeOpenActuator(ConfigurableEnvironment environment) {
        if (SecurityConfiguration.isEnabled(environment)) return;
        MapPropertySource propertySource = new MapPropertySource("argusOpenActuator", Map.of(
                "management.endpoint.health.show-details", "always",
                "management.endpoint.health.show-components", "always"));
        MutablePropertySources propertySources = environment.getPropertySources();
        String systemEnvironment = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        if (propertySources.contains(systemEnvironment)) {
            propertySources.addAfter(systemEnvironment, propertySource);
        } else {
            propertySources.addFirst(propertySource);
        }
    }

    /**
     * Same as Bootstrap's {@code ResourceService}: the variable directory holds persisted data (JVM variable &
     * cache directories, resource workspace) and a subdirectory of it holds transient data (temporary files).
     * <p>
     * Runs before the logger service is registered, so the logger stores are created under the variable directory;
     * the directories are logged once the application started (SLF4J is not usable yet).
     */
    private void initializeDirectories(Environment environment) {
        initialVariableDirectory = JvmUtils.getVariableDirectory();
        initialTemporaryDirectory = JvmUtils.getTemporaryDirectory();
        String varDirectory = environment.getProperty(VAR_DIRECTORY_PROPERTY);
        persistedDirectory = isNotEmpty(varDirectory) ? new File(varDirectory).getAbsoluteFile() : initialVariableDirectory;
        transientDirectory = new File(persistedDirectory, TRANSIENT_DIRECTORY_NAME);
        validateDirectory(persistedDirectory);
        validateDirectory(transientDirectory);
        JvmUtils.setVariableDirectory(persistedDirectory);
        JvmUtils.setCacheDirectory(persistedDirectory);
        ResourceFactory.setWorkspace(FileResource.directory(persistedDirectory));
        // also changes the JVM temporary directory
        ResourceFactory.setTemporary(FileResource.directory(transientDirectory));
    }

    private void validateDirectory(File directory) {
        if (!directory.exists() && !directory.mkdirs()) {
            throw new ResourceException("Directory " + directory + " cannot be created");
        }
    }

    private void logDirectories(Logger logger) {
        logger.info("Initial JVM directories: home = {}, working = {}, var = {}, tmp = {}", JvmUtils.getHomeDirectory(),
                JvmUtils.getWorkingDirectory(false), initialVariableDirectory, initialTemporaryDirectory);
        logger.info("Persisted resources directory {}", persistedDirectory);
        logger.info("Transient resources directory {}", transientDirectory);
        logger.info("Final JVM directories: home = {}, working = {}, var = {}, tmp = {}", JvmUtils.getHomeDirectory(),
                JvmUtils.getWorkingDirectory(false), JvmUtils.getVariableDirectory(), JvmUtils.getTemporaryDirectory());
    }

    private void initializeLoggers(Environment environment) {
        // do not log with SL4J until the logger service is initialized
        ServiceLocator.current().setQuiet(true);
        String loggerDirectory = environment.getProperty(LOGGER_DIRECTORY_PROPERTY);
        if (isNotEmpty(loggerDirectory)) System.setProperty(LoggerSettings.DIRECTORY_PROP, loggerDirectory);
        // wait for the application to start before initializing stores & tasks
        System.setProperty(LoggerSettings.LAZY_PROP, "true");
        // initializes the loggers and redirects the logging to the logger service
        LoggerService.getInstance().register();
    }

    private void initializeServices(Environment environment) {
        Logger logger = LoggerFactory.getLogger(ArgusApplicationListener.class);
        logDirectories(logger);
        try {
            HealthService healthService = HealthService.getInstance();
            String reportToken = environment.getProperty(REPORT_TOKEN_PROPERTY);
            if (isEmpty(reportToken)) reportToken = UUID.randomUUID().toString();
            HealthSettings settings = healthService.getSettings().withReportToken(reportToken);
            healthService.setSettings(settings);
        } catch (Exception e) {
            logger.warn("Failed to initialize health settings, root cause: {}", getRootCauseDescription(e));
        }
        LoggerService loggerService = LoggerService.getInstance();
        logger.info("Started Argus SBA, warnings: {}, errors: {}", loggerService.getWarningCounts()[0],
                loggerService.getErrorCounts()[0]);
        ServiceLocator.current().ready();
    }
}
