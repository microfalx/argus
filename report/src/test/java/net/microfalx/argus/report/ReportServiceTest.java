package net.microfalx.argus.report;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.FileHeader;
import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Issue;
import net.microfalx.argus.api.Resource.Type;
import net.microfalx.argus.report.fragment.LoggerProvider;
import net.microfalx.lang.JvmUtils;
import net.microfalx.lang.annotation.Provider;
import net.microfalx.resource.MimeType;
import net.microfalx.resource.Resource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.lenient;

class ReportServiceTest extends AbstractReportServiceTestCase {

    @Test
    void initialize() {
        assertEquals(6, reportService.getProviders().size());
    }

    @Test
    void createTemplate() throws IOException {
        LoggerProvider provider = new LoggerProvider();
        Template template = reportService.createTemplate("logger");
        assertNotNull(template);
        template.addVariable("report", new Report(reportService));
        provider.update(template);
        Resource resource = Resource.memory();
        template.render(resource);
        Assertions.assertThat(resource.loadAsString()).contains("This system");
    }

    @Test
    void sendReport() throws IOException {
        Report report = reportService.send(Duration.ofHours(1));
        Report.Metadata metadata = report.getMetadata().orElseThrow();
        Report.Content content = report.getContent().orElseThrow();
        assertNotNull(metadata.getId());
        assertNotNull(metadata.getCreatedAt());
        assertEquals(report.getName(), metadata.getName());
        Assertions.assertThat(metadata.getName()).contains("System Report - Test System");
        assertEquals(content.getId(), metadata.getContentId());
        assertEquals(content.getSummary().getBytes(StandardCharsets.UTF_8).length, metadata.getSummarySize());
        assertEquals(content.getContent().getBytes(StandardCharsets.UTF_8).length, metadata.getContentSize());
        assertTrue(metadata.hasArchive());
        Assertions.assertThat(content.getSummary()).isNotBlank().contains("<html");
        Assertions.assertThat(content.getContent()).isNotBlank().contains("<html");
        Assertions.assertThat(content.getSummaryResource().loadAsString()).isEqualTo(content.getSummary());
        Assertions.assertThat(content.getContentResource().loadAsString()).isEqualTo(content.getContent());
    }

    @Test
    void reportNotSent() {
        Report report = reportService.createReport();
        assertTrue(report.getMetadata().isEmpty());
        assertTrue(report.getContent().isEmpty());
    }

    @Test
    void getReport() {
        Report.Metadata metadata = sendAndGetMetadata();
        Report.Metadata found = reportService.getReport(metadata.getId()).orElseThrow();
        assertEquals(metadata.getId(), found.getId());
        assertEquals(metadata.getName(), found.getName());
        assertEquals(metadata.getCreatedAt(), found.getCreatedAt());
        assertEquals(metadata.getSummarySize(), found.getSummarySize());
        assertEquals(metadata.getContentSize(), found.getContentSize());
        assertEquals(metadata.getContentId(), found.getContentId());
        assertEquals(metadata.getArchiveId(), found.getArchiveId());
    }

    @Test
    void getContent() {
        Report report = reportService.send(Duration.ofHours(1));
        Report.Content content = report.getContent().orElseThrow();
        Report.Content found = reportService.getContent(report.getMetadata().orElseThrow().getId()).orElseThrow();
        assertEquals(content.getId(), found.getId());
        assertEquals(content.getSummary(), found.getSummary());
        assertEquals(content.getContent(), found.getContent());
    }

    @Test
    void getReports() {
        Report.Metadata metadata = sendAndGetMetadata();
        Assertions.assertThat(reportService.getReports()).extracting(Report.Metadata::getId).contains(metadata.getId());
        LocalDateTime createdAt = metadata.getCreatedAt();
        Assertions.assertThat(reportService.getReports(createdAt.minusSeconds(1), createdAt.plusSeconds(1)))
                .extracting(Report.Metadata::getId).contains(metadata.getId());
        Assertions.assertThat(reportService.getReports(createdAt.minusDays(2), createdAt.minusDays(1)))
                .extracting(Report.Metadata::getId).doesNotContain(metadata.getId());
    }

    @Test
    void getReportNotFound() {
        assertTrue(reportService.getReport("missing").isEmpty());
        assertTrue(reportService.getContent("missing").isEmpty());
        assertTrue(reportService.getArchive("missing").isEmpty());
    }

    @Test
    void getEncryptedArchive() throws IOException {
        Report.Metadata metadata = sendAndGetMetadata();
        Optional<Resource> archive = reportService.getArchive(metadata.getId());
        assertTrue(archive.isPresent());
        assertEquals(MimeType.APPLICATION_ZIP.getValue(), archive.get().getMimeType());
        Assertions.assertThat(archive.get().getFileName()).startsWith("support_report_").endsWith(".zip");
        File file = JvmUtils.getTemporaryFile("report_archive", ".zip");
        Resource.file(file).copyFrom(archive.get());
        try (ZipFile zipFile = new ZipFile(file, reportService.getSettings().getPassword().toCharArray())) {
            assertTrue(zipFile.isEncrypted());
            List<FileHeader> headers = zipFile.getFileHeaders();
            Assertions.assertThat(headers).extracting(FileHeader::getFileName)
                    .anyMatch(name -> name.startsWith("support_report_") && name.endsWith(".html"));
            FileHeader report = headers.stream().filter(header -> header.getFileName().endsWith(".html"))
                    .findFirst().orElseThrow();
            try (InputStream inputStream = zipFile.getInputStream(report)) {
                Assertions.assertThat(new String(inputStream.readAllBytes(), StandardCharsets.UTF_8)).contains("<html");
            }
        } finally {
            file.delete();
        }
    }

    @Test
    void getPlainArchive() throws IOException {
        reportService.setSettings(reportService.getSettings().withPassword(null));
        Report report = reportService.send(Duration.ofHours(1));
        Report.Content content = report.getContent().orElseThrow();
        Optional<Resource> archive = reportService.getArchive(report.getMetadata().orElseThrow().getId());
        assertTrue(archive.isPresent());
        assertEquals(MimeType.TEXT_HTML.getValue(), archive.get().getMimeType());
        Assertions.assertThat(archive.get().loadAsString()).isEqualTo(content.getContent());
    }

    private Report.Metadata sendAndGetMetadata() {
        return reportService.send(Duration.ofHours(1)).getMetadata().orElseThrow();
    }

    @Test
    void createReport() throws IOException {
        Report report = reportService.createReport();
        assertNotNull(report);
        assertEquals(6, report.getFragments().size());
    }

    @Test
    void sendWhenUnhealthy() {
        assertReportSent(checkIssues(Issue.Severity.CRITICAL, 1.9f), "Unhealthy");
        // still unhealthy, the issues are not reported as resolved
        Assertions.assertThat(checkIssues(Issue.Severity.MEDIUM, 1.9f)).isEmpty();
        assertReportSent(checkIssues(Issue.Severity.CRITICAL, Health.MAX), "Resolved");
        Assertions.assertThat(checkIssues(Issue.Severity.CRITICAL, Health.MAX)).isEmpty();
    }

    @Test
    void doNotSendWhenHealthIsNotCritical() {
        Assertions.assertThat(checkIssues(Issue.Severity.CRITICAL, Health.BAD)).isEmpty();
    }

    private static void assertReportSent(List<String> reports, String suffix) {
        assertEquals(1, reports.size());
        Assertions.assertThat(reports.getFirst()).contains("- " + suffix + " (");
    }

    /**
     * Runs the check with a given service health, with the thresholds for issues out of reach.
     *
     * @return the names of the reports sent by the check
     */
    private List<String> checkIssues(Issue.Severity severity, float score) {
        reportService.setSettings(reportService.getSettings().withCriticalIssuesThreshold(Integer.MAX_VALUE)
                .withHighIssuesThreshold(Integer.MAX_VALUE));
        Set<String> previous = reportService.getReports().stream().map(Report.Metadata::getId).collect(Collectors.toSet());
        Health health = new Health();
        health.update("Test", "Item", score);
        HealthService healthService = Mockito.spy(HealthService.getInstance());
        lenient().doReturn(health).when(healthService).getHealth(Type.SERVICE);
        try (MockedStatic<HealthService> mocked = Mockito.mockStatic(HealthService.class)) {
            mocked.when(HealthService::getInstance).thenReturn(healthService);
            reportService.extractAndSendIssues(severity);
        }
        return reportService.getReports().stream().filter(metadata -> !previous.contains(metadata.getId()))
                .map(Report.Metadata::getName).toList();
    }

    @Provider
    public static class TestReportingListener implements ReportingListener {

        @Override
        public void update(Template template) {
            template.addVariable("test", "test");
        }

        @Override
        public boolean send(Set<String> destinations, String title,
                            Resource summary, Resource fullReport,
                            Optional<Resource> attachment) {
            ReportTestUtils.openInBrowser(summary);
            ReportTestUtils.openInBrowser(fullReport);
            return false;
        }
    }


}