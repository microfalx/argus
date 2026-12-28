package net.microfalx.argus.core.contributor;

import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.Resource;
import net.microfalx.argus.api.Thresholds;
import net.microfalx.argus.api.Unit;
import net.microfalx.jvm.ServerMetrics;
import net.microfalx.jvm.model.FileSystem;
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
    private final static String FILE_SYSTEM_GROUP = "File System";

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
        updateCpu(health, metrics);
        updateFileSystem(health, metrics);
    }

    public void updateCpu(Health health, ServerMetrics metrics) {
        health.update(asPercentageItem(CPU_TOTAL, metrics.getAverageTotalCpu()));
        health.update(asPercentageItem(CPU_USER, metrics.getAverageUserCpu()));
        health.update(asPercentageItem(CPU_SYSTEM, metrics.getAverageSystemCpu()));
        health.update(asPercentageItem(CPU_NICE, metrics.getAverageNiceCpu()));
        health.update(asPercentageItem(CPU_IO_WAIT, metrics.getAverageIoWaitCpu()));
    }

    public void updateFileSystem(Health health, ServerMetrics metrics) {
        Iterable<FileSystem> fileSystems = metrics.getLast().getFileSystems();
        for (FileSystem fileSystem : fileSystems) {
            float usedPercent = fileSystem.getUsedPercent();
            if (usedPercent < 0) continue;
            Health.Item fsItem = asPercentageItem(FILE_SYSTEM, usedPercent).withName(fileSystem.getMount());
            fsItem = fsItem.withDescription(fsItem.getDescription() + ", Type:" + fileSystem.getTypeName()
                    + ", Description:" + fileSystem.getDescription());
            health.update(fsItem);
        }
    }

    @Override
    public Collection<Thresholds> getThresholds() {
        return List.of(CPU_TOTAL, CPU_USER, CPU_SYSTEM, CPU_NICE, CPU_IO_WAIT);
    }

    private static volatile Thresholds CPU_TOTAL = Thresholds.create("Total", 85f, 95f, Unit.PERCENT).withId("server.cpu.total").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_USER = Thresholds.create("User", 75f, 90f, Unit.PERCENT).withId("server.cpu.user").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_SYSTEM = Thresholds.create("System", 5f, 15f, Unit.PERCENT).withId("server.cpu.system").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_NICE = Thresholds.create("Nice", 85f, 95f, Unit.PERCENT).withId("server.cpu.nice").withGroup(CPU_GROUP);
    private static volatile Thresholds CPU_IO_WAIT = Thresholds.create("I/O Wait", 5f, 15f, Unit.PERCENT).withId("server.cpu.io.wait").withGroup(CPU_GROUP);

    private static volatile Thresholds FILE_SYSTEM = Thresholds.create("File System", 80f, 90f, Unit.PERCENT).withId("server.file.system").withGroup(FILE_SYSTEM_GROUP);

    public static final Metric SCORE_METRIC = Metric.get(ServerMetrics.METRIC_PREFIX + "score").withGroup("Health").withDisplayName("Server Score");
}
