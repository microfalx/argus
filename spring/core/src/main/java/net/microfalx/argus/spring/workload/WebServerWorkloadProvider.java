package net.microfalx.argus.spring.workload;

import net.microfalx.argus.api.Workload;
import net.microfalx.argus.api.WorkloadProvider;
import org.springframework.boot.web.embedded.jetty.JettyWebServer;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.WebServer;

import java.util.Collection;
import java.util.List;

import static net.microfalx.lang.StringUtils.toIdentifier;

/**
 * Exposes the requests served by an embedded web container as a workload.
 */
class WebServerWorkloadProvider implements WorkloadProvider {

    private final WorkloadFilter filter;
    private final String id;
    private final String name;
    private final ThreadUsage threadUsage;

    WebServerWorkloadProvider(WebServer webServer, WorkloadFilter filter) {
        this.filter = filter;
        String container;
        if (webServer instanceof TomcatWebServer tomcat) {
            container = "Tomcat";
            threadUsage = new TomcatThreadUsage(tomcat.getTomcat());
        } else if (webServer instanceof JettyWebServer jetty) {
            container = "Jetty";
            threadUsage = new JettyThreadUsage(jetty.getServer());
        } else {
            container = "Web Server";
            threadUsage = ThreadUsage.NONE;
        }
        this.name = container + " " + webServer.getPort();
        this.id = toIdentifier(name);
    }

    @Override
    public Collection<Workload> getWorkloads() {
        Workload workload = Workload.create(id, name, Workload.Type.WEB)
                .withActive(filter.getActive()).withWaiting(filter.getWaiting())
                .withCompleted(filter.getCompleted()).withFailed(filter.getFailed());
        return List.of(threadUsage.update(workload));
    }
}
