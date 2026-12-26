package dev.sparklee.core.extension;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.SparkleeApi;
import dev.sparklee.api.extension.SparkleeContext;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import java.nio.file.Path;
import java.util.Objects;
import java.util.logging.Logger;

/** Immutable {@link SparkleeContext} handed to one extension. */
public final class CoreExtensionContext implements SparkleeContext {

    private final SparkleeScheduler scheduler;
    private final PlatformType platform;
    private final Logger logger;
    private final Path dataFolder;

    public CoreExtensionContext(
            SparkleeScheduler scheduler, PlatformType platform, Logger logger, Path dataFolder) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.platform = Objects.requireNonNull(platform, "platform");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.dataFolder = Objects.requireNonNull(dataFolder, "dataFolder");
    }

    @Override
    public SparkleeScheduler scheduler() {
        return scheduler;
    }

    @Override
    public PlatformType platform() {
        return platform;
    }

    @Override
    public Logger logger() {
        return logger;
    }

    @Override
    public Path dataFolder() {
        return dataFolder;
    }

    @Override
    public String apiVersion() {
        return SparkleeApi.VERSION;
    }
}
