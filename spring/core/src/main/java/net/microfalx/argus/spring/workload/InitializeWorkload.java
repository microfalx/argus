package net.microfalx.argus.spring.workload;

import jakarta.servlet.DispatcherType;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.WorkloadProvider;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.core.Ordered;

import java.util.EnumSet;

/**
 * Tracks the embedded web container of an application as a workload.
 */
public class InitializeWorkload {

    static final String FILTER_BEAN_NAME = "argusWorkloadFilterRegistration";

    /**
     * Registers the filter which counts the requests, must be called before the context is refreshed.
     *
     * @param applicationContext the application context
     */
    public void prepare(ApplicationContext applicationContext) {
        if (!(applicationContext instanceof ServletWebServerApplicationContext context)) return;
        FilterRegistrationBean<WorkloadFilter> registration = new FilterRegistrationBean<>(new WorkloadFilter());
        registration.setName("argusWorkloadFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST, DispatcherType.ASYNC));
        registration.setAsyncSupported(true);
        context.getBeanFactory().registerSingleton(FILTER_BEAN_NAME, registration);
    }

    /**
     * Registers the workload, must be called after the web container started.
     *
     * @param applicationContext the application context
     */
    public void start(ApplicationContext applicationContext) {
        if (!(applicationContext instanceof ServletWebServerApplicationContext context)) return;
        WebServer webServer = context.getWebServer();
        if (webServer == null || !context.containsLocalBean(FILTER_BEAN_NAME)) return;
        WorkloadFilter filter = (WorkloadFilter) context.getBean(FILTER_BEAN_NAME, FilterRegistrationBean.class).getFilter();
        WorkloadProvider provider = new WebServerWorkloadProvider(webServer, filter);
        HealthService.getInstance().register(provider);
        context.addApplicationListener(new CloseListener(context, provider));
    }

    private record CloseListener(ApplicationContext context, WorkloadProvider provider)
            implements ApplicationListener<ContextClosedEvent> {

        @Override
        public void onApplicationEvent(ContextClosedEvent event) {
            // events of child contexts are published to the parent too
            if (event.getApplicationContext() == context) HealthService.getInstance().unregister(provider);
        }
    }
}
