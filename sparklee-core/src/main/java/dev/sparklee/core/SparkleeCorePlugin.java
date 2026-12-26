package dev.sparklee.core;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.command.SparkleeCommand;
import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.extension.ExtensionManager;
import dev.sparklee.core.module.ModuleManager;
import dev.sparklee.core.module.ModuleRegistry;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.platform.PlatformDetector;
import dev.sparklee.core.scheduler.FoliaSchedulerFacade;
import dev.sparklee.core.text.TextService;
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
    private TextService textService;
    private DatabaseService databaseService;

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
        // Shared services are created once and registered before modules enable;
        // a broken service must never keep the server (or other modules) from starting.
        registerServices();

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
        if (databaseService != null) {
            try {
                databaseService.close();
            } catch (Throwable ex) {
                getLogger().log(Level.WARNING, "failed to close the database service cleanly", ex);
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

    /**
     * Creates the shared text and database services from {@code config.yml}
     * and registers them with the module manager. Each service is isolated:
     * if one cannot start, modules asking for it get {@code null} and fail
     * on their own while the rest of the core keeps running.
     */
    private void registerServices() {
        // Economy publishes its active provider here once it enables; modules
        // enabling after economy (such as auctionhouse) fetch this service.
        modules.registerService(EconomyService.class, new EconomyService());
        try {
            saveDefaultConfig();
            reloadConfig();
        } catch (Throwable ex) {
            getLogger().log(Level.SEVERE, "cannot load config.yml; using built-in defaults where possible", ex);
        }

        try {
            textService = new TextService(
                    getDataFolder().toPath(),
                    getLogger(),
                    getConfig().getString("language", TextService.DEFAULT_LOCALE));
            textService.load();
            modules.registerService(TextService.class, textService);
        } catch (Throwable ex) {
            textService = null;
            getLogger().log(Level.SEVERE, "text service failed to start; modules needing messages will be disabled", ex);
        }

        try {
            DatabaseConfig databaseConfig = DatabaseConfig.from(getConfig());
            DatabaseService service = new DatabaseService(
                    getDataFolder().toPath(), getLogger(), databaseConfig, scheduler);
            service.start();
            modules.registerService(DatabaseService.class, service);
            databaseService = service;
        } catch (Throwable ex) {
            databaseService = null;
            getLogger().log(Level.SEVERE, "database service failed to start; modules needing storage will be disabled", ex);
        }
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
