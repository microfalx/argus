package net.microfalx.argus.report;

import net.microfalx.lang.Serde;
import net.microfalx.resource.MimeType;
import net.microfalx.resource.Resource;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class ReportContentTest {

    @Test
    void createMetadata() {
        Report.Metadata metadata = Report.Metadata.create("Report");
        assertNotNull(metadata.getId());
        assertEquals("Report", metadata.getName());
        assertNotNull(metadata.getCreatedAt());
        assertEquals(metadata.getCreatedAt(), metadata.getModifiedAt());
        assertEquals(0, metadata.getSummarySize());
        assertEquals(0, metadata.getContentSize());
        assertFalse(metadata.hasContent());
        assertFalse(metadata.hasArchive());
        assertNotEquals(metadata.getId(), Report.Metadata.create("Report").getId());
    }

    @Test
    void metadataReferencesContent() {
        Report.Content content = Report.Content.create("summary", "caf\u00e9");
        Report.Metadata metadata = Report.Metadata.create("Report");
        Report.Metadata changed = metadata.withContent(content).withArchiveId("archive");
        assertNull(metadata.getContentId());
        assertNull(metadata.getArchiveId());
        assertEquals(metadata.getId(), changed.getId());
        assertEquals(content.getId(), changed.getContentId());
        assertEquals("archive", changed.getArchiveId());
        assertTrue(changed.hasContent());
        assertTrue(changed.hasArchive());
        // sizes are in bytes, not characters
        assertEquals(7, changed.getSummarySize());
        assertEquals(5, changed.getContentSize());
    }

    @Test
    void contentResources() throws IOException {
        Report.Content content = Report.Content.create("<html>summary</html>", "<html>content</html>");
        assertEquals("<html>summary</html>", content.getSummaryResource().loadAsString());
        assertEquals("<html>content</html>", content.getContentResource().loadAsString());
        assertEquals(MimeType.TEXT_HTML.getValue(), content.getContentResource().getMimeType());
        assertEquals("", Report.Content.create(null, null).getContentResource().loadAsString());
    }

    @Test
    void serializeMetadata() {
        Report.Metadata metadata = Report.Metadata.create("Report")
                .withContent(Report.Content.create("summary", "content!")).withArchiveId("archive");
        Report.Metadata deserialized = (Report.Metadata) Serde.deserialize(Serde.serialize(metadata));
        assertEquals(metadata.getId(), deserialized.getId());
        assertEquals(metadata.getName(), deserialized.getName());
        assertEquals(metadata.getCreatedAt(), deserialized.getCreatedAt());
        assertEquals(7, deserialized.getSummarySize());
        assertEquals(8, deserialized.getContentSize());
        assertEquals(metadata.getContentId(), deserialized.getContentId());
        assertEquals("archive", deserialized.getArchiveId());
    }

    @Test
    void serializeContent() {
        Report.Content content = Report.Content.create("summary", "content");
        Report.Content deserialized = (Report.Content) Serde.deserialize(Serde.serialize(content));
        assertEquals(content.getId(), deserialized.getId());
        assertEquals("summary", deserialized.getSummary());
        assertEquals("content", deserialized.getContent());
    }

    @Test
    void serializeArchive() throws IOException {
        byte[] data = {'P', 'K', 3, 4};
        Report.Archive archive = new Report.Archive("id", "report.zip", MimeType.APPLICATION_ZIP.getValue(), data);
        Report.Archive deserialized = (Report.Archive) Serde.deserialize(Serde.serialize(archive));
        assertEquals("id", deserialized.getId());
        assertEquals("report.zip", deserialized.getFileName());
        assertArrayEquals(data, deserialized.getData());
        Resource resource = deserialized.toResource();
        assertEquals("report.zip", resource.getFileName());
        assertEquals(MimeType.APPLICATION_ZIP.getValue(), resource.getMimeType());
        assertArrayEquals(data, resource.loadAsBytes());
    }
}
