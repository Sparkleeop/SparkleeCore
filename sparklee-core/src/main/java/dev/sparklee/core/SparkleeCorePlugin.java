package dev.sparklee.core;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.command.SparkleeCommand;
import dev.sparklee.core.extension.ExtensionManager;
import dev.sparklee.core.module.ModuleManager;
import dev.sparklee.core.module.ModuleRegistry;
import dev.sparklee.core.platform.PlatformDetector;
import dev.sparklee.core.scheduler.FoliaSchedulerFacade;
import java.nio.file.Path;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * SparkleeCore entry point. The same jar runs on Paper and on Folia:
 * platform detection only decides what the status output reports, because
 * the threaded-region schedulers sit underneath on both platforms.
 */
public final class SparkleeCorePlugin extends JavaPlugin {

    private PlatformType platform;
    private SparkleeScheduler scheduler;
    private ExtensionManager extensions;
    private ModuleManager modules;

    @Override
    public void onEnable() {
        platform = PlatformDetector.detect();
        scheduler = new FoliaSchedulerFacade(this, platform, getLogger());
        extensions = new ExtensionManager(
                this, scheduler, platform, getDataFolder().toPath().resolve("extensions"));

        // Extensions are optional by design: even if loading fails in an
        // unexpected way, the core (and the server) must stay up.
        try {
            extensions.loadAll();
        } catch (Throwable ex) {
            getLogger().log(Level.SEVERE, "extension loading failed unexpectedly; SparkleeCore stays up", ex);
        }

        modules = new ModuleManager(
                getLogger(),
                scheduler,
                platform,
                getDataFolder().toPath().resolve("features"),
                getPluginMeta().getVersion(),
                ModuleRegistry.builtIns());
        // Built-in modules are optional too: a failure here must never keep
        // the server from starting.
        try {
            modules.enableAll();
        } catch (Throwable ex) {
            getLogger().log(Level.SEVERE, "feature loading failed unexpectedly; SparkleeCore stays up", ex);
        }

        var command = getCommand("sparklee");
        if (command != null) {
            command.setExecutor(new SparkleeCommand(scheduler, extensions, modules));
        } else {
            getLogger().warning("command 'sparklee' is not defined in plugin.yml");
        }

        getLogger().info("SparkleeCore ready: platform=" + platform
                + " java=" + System.getProperty("java.version", "unknown")
                + " minecraft=" + minecraftVersion()
                + " extensions enabled=" + extensions.enabledCount()
                + " failed=" + extensions.failedCount()
                + " features enabled=" + modules.enabledCount()
                + " disabled=" + modules.disabledCount()
                + " failed=" + modules.failedCount());
    }

    @Override
    public void onDisable() {
        // Built-in modules enable after jar extensions, so they disable
        // first (reverse order).
        if (modules != null) {
            try {
                modules.disableAll();
            } catch (Throwable ex) {
                getLogger().log(Level.WARNING, "failed to disable features cleanly", ex);
            }
        }
        if (extensions != null) {
            try {
                extensions.disableAll();
            } catch (Throwable ex) {
                getLogger().log(Level.WARNING, "failed to disable extensions cleanly", ex);
            }
        }
        getLogger().info("SparkleeCore disabled (platform="
                + (platform != null ? platform.name() : "unknown") + ")");
    }

    public PlatformType platform() {
        return platform;
    }

    public SparkleeScheduler scheduler() {
        return scheduler;
    }

    public ExtensionManager extensions() {
        return extensions;
    }

    public ModuleManager modules() {
        return modules;
    }

    private static String minecraftVersion() {
        try {
            if (Bukkit.getServer() != null && Bukkit.getMinecraftVersion() != null) {
                return Bukkit.getMinecraftVersion();
            }
        } catch (Throwable ignored) {
            // Logging only.
        }
        return "unknown";
    }

    /** Extensions folder on disk: {@code <plugin data folder>/extensions}. */
    public Path extensionsDir() {
        return getDataFolder().toPath().resolve("extensions");
    }
}
