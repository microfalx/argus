package net.microfalx.argus.core.contributor;

import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.Resource;
import net.microfalx.argus.api.Thresholds;
import net.microfalx.argus.api.Unit;
import net.microfalx.jvm.ServerMetrics;
import net.microfalx.jvm.model.Disk;
import net.microfalx.jvm.model.FileSystem;
import net.microfalx.jvm.model.Server;
import net.microfalx.lang.JvmUtils;
import net.microfalx.lang.NumberUtils;
import net.microfalx.lang.StringUtils;
import net.microfalx.lang.annotation.Order;
import net.microfalx.lang.annotation.Provider;
import net.microfalx.lang.annotation.Tag;
import net.microfalx.metrics.Batch;
import net.microfalx.metrics.Metric;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@SuppressWarnings("FieldMayBeFinal")
@Provider
@Order(20)
@Tag("server")
public class ServerHealthContributor extends AbstractHealthContributor {

    private final static String CPU_GROUP = "CPU";
    private final static String LOAD_GROUP = "Load";
    private final static String MEMORY_GROUP = "Memory";
    private final static String DISK_GROUP = "Disk";
    private final static String FILE_SYSTEM_GROUP = "File System";
    private final static String INODES_GROUP = "Inodes";

    @Override
    public String getName() {
        return "Server";
    }

    @Override
    public boolean supports(Resource.Type type) {
        return type == Resource.Type.SERVER;
    }

    @Override
    public void update(Batch batch) {
        Health health = getHealth(Resource.Type.SERVER);
        batch.add(SCORE_METRIC, health.getScore());
    }

    @Override
    public void update(Health health) {
        ServerMetrics metrics = ServerMetrics.get();
        Server server = metrics.getLast();
        updateCpu(health, metrics);
        updateLoad(health, server);
        updateMemory(health, server, metrics.getAverageMemoryUsed());
        updateDisk(health, metrics);
        updateFileSystem(health, metrics);
        updateInodes(health, server);
    }

    public void updateCpu(Health health, ServerMetrics metrics) {
        health.update(asPercentageItem(CPU_TOTAL, metrics.getAverageTotalCpu()));
        health.update(asPercentageItem(CPU_USER, metrics.getAverageUserCpu()));
        health.update(asPercentageItem(CPU_SYSTEM, metrics.getAverageSystemCpu()));
        health.update(asPercentageItem(CPU_NICE, metrics.getAverageNiceCpu()));
        health.update(asPercentageItem(CPU_IO_WAIT, metrics.getAverageIoWaitCpu()));
        health.update(asPercentageItem(CPU_STOLEN, metrics.getAverageStolenCpu()));
    }

    void updateLoad(Health health, Server server) {
        // the load is negative when it is not supported by the operating system (Windows)
        if (server.getLoad5() < 0 || server.getThreads() <= 0) return;
        Health.Item item = asPercentageItem(LOAD_5, 100 * server.getLoad5() / server.getThreads());
        health.update(item.withDescription(item.getDescription() + ", Load: " + server.getLoad5()
                + ", Threads: " + server.getThreads()));
    }

    void updateMemory(Health health, Server server, long averageMemoryUsed) {
        if (server.getMemoryTotal() > 0) {
            // there is no average until the first scrape
            long memoryUsed = averageMemoryUsed > 0 ? averageMemoryUsed : server.getMemoryUsed();
            health.update(Health.Item.create(MEMORY_USED, memoryUsed, server.getMemoryTotal(), Unit.BYTE));
        }
        if (server.getSwapTotal() > 0) {
            health.update(Health.Item.create(MEMORY_SWAP, server.getSwapUsed(), server.getSwapTotal(), Unit.BYTE));
        }
    }

    public void updateDisk(Health health, ServerMetrics metrics) {
        for (Disk disk : metrics.getLast().getDisks()) {
            Health.Item diskItem = asCounterItem(DISK_QUEUE, (int) disk.getQueueLength()).withName(disk.getName());
            diskItem = diskItem.withDescription("Queue: " + diskItem.getDescription() + ", Model: " + disk.getModel()
                    + ", Size: " + Unit.BYTE.format(disk.getSize()));
            health.update(diskItem);
        }
    }

    public void updateFileSystem(Health health, ServerMetrics metrics) {
        Iterable<FileSystem> fileSystems = metrics.getLast().getFileSystems();
        for (FileSystem fileSystem : fileSystems) {
            if (fileSystem.isVirtual()) continue;
            float usedPercent = fileSystem.getUsedPercent();
            if (usedPercent < 0) continue;
            Health.Item fsItem = asPercentageItem(FILE_SYSTEM, usedPercent).withName(StringUtils.defaultIfEmpty(fileSystem.getName(), fileSystem.getMount()));
            fsItem = fsItem.withDescription(fsItem.getDescription() + ", Mount: " + fileSystem.getMount()
                    + ", Type: " + fileSystem.getTypeName() + ", Description: " + fileSystem.getDescription());
            health.update(fsItem);
        }
    }

    void updateInodes(Health health, Server server) {
        for (FileSystem fileSystem : server.getFileSystems()) {
            // some file systems do not have (NTFS) or do not report (btrfs) inodes
            if (fileSystem.isVirtual() || fileSystem.getTotalInodes() <= 0) continue;
            long usedInodes = fileSystem.getTotalInodes() - fileSystem.getFreeInodes();
            Health.Item item = Health.Item.create(INODES, usedInodes, fileSystem.getTotalInodes(), Unit.COUNTER)
                    .withName(StringUtils.defaultIfEmpty(fileSystem.getName(), fileSystem.getMount()));
            health.update(item.withDescription(item.getDescription() + ", Mount: " + fileSystem.getMount()));
        }
    }

    @Override
    public Collection<Thresholds> getThresholds() {
        return List.of(CPU_TOTAL, CPU_USER, CPU_SYSTEM, CPU_NICE, CPU_IO_WAIT, CPU_STOLEN, LOAD_5,
                MEMORY_USED, MEMORY_SWAP, DISK_QUEUE, FILE_SYSTEM, INODES);
    }

    private static volatile Thresholds CPU_TOTAL = Thresholds.create("Total", 85f, 95f, Unit.PERCENT).withId("server.cpu.total").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_USER = Thresholds.create("User", 75f, 90f, Unit.PERCENT).withId("server.cpu.user").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_SYSTEM = Thresholds.create("System", 5f, 15f, Unit.PERCENT).withId("server.cpu.system").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_NICE = Thresholds.create("Nice", 85f, 95f, Unit.PERCENT).withId("server.cpu.nice").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_IO_WAIT = Thresholds.create("I/O Wait", 5f, 15f, Unit.PERCENT).withId("server.cpu.io.wait").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_STOLEN = Thresholds.create("Stolen", 5f, 15f, Unit.PERCENT).withId("server.cpu.stolen").withGroup(CPU_GROUP);

    private static volatile Thresholds LOAD_5 = Thresholds.create("5 Minutes", 100f, 200f, Unit.PERCENT).withId("server.load.5").withGroup(LOAD_GROUP);

    private static volatile Thresholds MEMORY_USED = Thresholds.create("Used", 85f, 95f, Unit.PERCENT).withId("server.memory.used").withGroup(MEMORY_GROUP);
    private static volatile Thresholds MEMORY_SWAP = Thresholds.create("Swap", 50f, 80f, Unit.PERCENT).withId("server.memory.swap").withGroup(MEMORY_GROUP);

    private static volatile Thresholds DISK_QUEUE = Thresholds.create("Queue", 16f, 32f, Unit.COUNTER).withId("server.disk.queue").withGroup(DISK_GROUP);

    private static volatile Thresholds FILE_SYSTEM = Thresholds.create("File System", 80f, 90f, Unit.PERCENT).withId("server.file.system").withGroup(FILE_SYSTEM_GROUP);
    private static volatile Thresholds INODES = Thresholds.create("Inodes", 80f, 90f, Unit.PERCENT).withId("server.file.inodes").withGroup(INODES_GROUP);

    public static final Metric SCORE_METRIC = Metric.get(ServerMetrics.METRIC_PREFIX + "score").withGroup("Health").withDisplayName("Server Score");
}
