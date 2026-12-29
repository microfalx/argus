package net.microfalx.argus.core.contributor;

import net.microfalx.argus.api.Health;
import net.microfalx.jvm.ServerMetrics;
import net.microfalx.jvm.model.FileSystem;
import net.microfalx.jvm.model.Server;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerHealthContributorTest {

    private final ServerHealthContributor contributor = new ServerHealthContributor();
    private final Health health = new Health();
    private final ServerMetrics metrics = ServerMetrics.get();

    @Test
    void disks() {
        Server server = metrics.getLast();
        contributor.updateDisk(health, metrics);
        // the host might not expose any physical disk (some containers)
        if (server.getDisks().isEmpty()) return;
        assertEquals(server.getDisks().size(), health.getGroup("Disk").getItems().size());
        health.getGroup("Disk").getItems().forEach(item -> assertTrue(item.getDescription().startsWith("Queue: ")));
    }

    @Test
    void fileSystems() {
        long expected = metrics.getLast().getFileSystems().stream().filter(fs -> !fs.isVirtual()).count();
        contributor.updateFileSystem(health, metrics);
        if (expected == 0) return;
        assertEquals(expected, health.getGroup("File System").getItems().size());
        health.getGroup("File System").getItems().forEach(item -> assertTrue(item.getDescription().contains("Mount: ")));
    }

    @Test
    void load() {
        Server server = new Server();
        server.setThreads(4);
        server.setLoad5(-1);
        contributor.updateLoad(health, server);
        assertTrue(health.getGroups().isEmpty());
        server.setLoad5(4);
        contributor.updateLoad(health, server);
        assertEquals(Health.WARNING, health.getScore());
        server.setLoad5(8);
        contributor.updateLoad(health, server);
        assertEquals(Health.ERROR, health.getScore());
    }

    @Test
    void memory() {
        Server server = new Server();
        server.setMemoryTotal(100);
        server.setMemoryUsed(85);
        contributor.updateMemory(health, server, 0);
        // without swap, only the memory is reported
        assertEquals(1, health.getGroup("Memory").getItems().size());
        assertEquals(Health.WARNING, health.getScore(), 0.01);
        contributor.updateMemory(health, server, 95);
        assertEquals(Health.ERROR, health.getScore(), 0.01);
    }

    @Test
    void swap() {
        Server server = new Server();
        server.setSwapTotal(100);
        server.setSwapUsed(80);
        contributor.updateMemory(health, server, 0);
        assertEquals(1, health.getGroup("Memory").getItems().size());
        assertEquals(Health.ERROR, health.getScore(), 0.01);
    }

    @Test
    void inodes() {
        Server server = new Server();
        server.setFileSystems(List.of(createFileSystem("/", 100, 10), createFileSystem("/data", 0, 0),
                createFileSystem("/etc/hosts", 100, 0)));
        contributor.updateInodes(health, server);
        assertEquals(1, health.getGroup("Inodes").getItems().size());
        assertEquals(Health.ERROR, health.getScore(), 0.01);
    }

    @Test
    void update() {
        contributor.update(health);
        assertTrue(health.getGroup("CPU").getItems().stream().anyMatch(item -> item.getName().equals("Stolen")));
        assertTrue(health.getGroup("Memory").getItems().stream().anyMatch(item -> item.getName().equals("Used")));
        assertEquals(12, contributor.getThresholds().size());
    }

    private FileSystem createFileSystem(String mount, long totalInodes, long freeInodes) {
        FileSystem fileSystem = new FileSystem();
        fileSystem.setName(mount);
        fileSystem.setMount(mount);
        fileSystem.setTotalSpace(100);
        fileSystem.setTotalInodes(totalInodes);
        fileSystem.setFreeInodes(freeInodes);
        return fileSystem;
    }
}
