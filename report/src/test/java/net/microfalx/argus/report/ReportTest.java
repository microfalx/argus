package net.microfalx.argus.report;

import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Workload;
import net.microfalx.argus.api.WorkloadProvider;
import net.microfalx.resource.Resource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

class ReportTest extends AbstractReportServiceTestCase {

    @Test
    void defaultSettings() throws IOException {
        Report report = reportService.createReport().setTheme(Report.Theme.LIGHT);
        Resource resource = Resource.memory();
        report.render(resource);
        Assertions.assertThat(resource.loadAsString()).contains("btn-back-to-top")
                .contains("class=\"page\"").contains("Average CPU");
        ReportTestUtils.openInBrowser(resource);
    }

    @Test
    void offlineSettings() throws IOException {
        Report report = reportService.createReport().setOffline(false).setTheme(Report.Theme.DARK);
        Resource resource = Resource.memory();
        report.render(resource);
        Assertions.assertThat(resource.loadAsString()).contains("btn-back-to-top")
                .contains("class=\"page\"").contains("Average CPU");
        ReportTestUtils.openInBrowser(resource);
    }

    @Test
    void summary() throws IOException {
        Report report = reportService.createReport().setFragment("summary")
                .setDynamic(false).setOffline(false).setSecure(true);
        Resource resource = Resource.memory();
        report.render(resource);
        Assertions.assertThat(resource.loadAsString()).contains("css/bootstrap/tabler.css");
        ReportTestUtils.openInBrowser(resource);
    }

    @Test
    void workloads() throws IOException {
        WorkloadProvider provider = () -> List.of(Workload.create("test_jobs", "Test Jobs", Workload.Type.JOB)
                .withActive(3).withMaxActive(1234).withCompleted(1234567));
        HealthService.getInstance().register(provider);
        try {
            for (String fragment : List.of("workloads", "summary")) {
                Report report = reportService.createReport().setFragment(fragment).setFailOnError(true);
                Resource resource = Resource.memory();
                report.render(resource);
                Assertions.assertThat(resource.loadAsString()).contains("Test Jobs").contains("Queue Capacity");
                ReportTestUtils.openInBrowser(resource);
            }
        } finally {
            HealthService.getInstance().unregister(provider);
        }
    }

}
