package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in RTP module: random teleport destinations with a chest menu
 * ({@code /rtp}, alias {@code /wild}), direct teleports
 * ({@code /rtp <destination>}), an admin menu ({@code /adminrtp}) and
 * {@code /rtp reload}, configured by {@code features/rtp.yml}.
 *
 * <p>Requires the shared text and database services (cooldowns live in
 * {@code sparklee_rtp_cooldowns}). Economy is optional: when no active
 * provider exists the module still enables and skips costs, but it fails
 * clearly if any enabled destination has a cost above zero. Invalid config
 * fails only this module.
 */
public final class RtpModule implements SparkleeModule {

    public static final String ID = "rtp";
    private static final List<String> COMMANDS = List.of("rtp", "adminrtp");

    private final AtomicReference<RtpState> state = new AtomicReference<>();
    private dev.sparklee.api.scheduler.SparkleeScheduler scheduler;
    private Logger logger;
    private TextService textService;
    private EconomyService economyService;
    private Path pluginFolder;
    private Path configFile;
    private RtpStore store;
    private RtpController controller;
    private RtpCommands commands;
    private RtpListeners listeners;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("rtp needs the shared text service, which is not available");
        }
        DatabaseService database = context.service(DatabaseService.class);
        if (database == null) {
            throw new IllegalStateException("rtp needs the shared database service, which is not available");
        }
        EconomyService economy = context.service(EconomyService.class);
        this.scheduler = context.scheduler();
        this.logger = context.logger();
        this.textService = text;
        this.economyService = economy;
        this.configFile = context.configFile();
        this.pluginFolder = pluginFolder(context.dataFolder());

        RtpConfig config;
        try {
            config = RtpConfig.loadOrCreate(configFile);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + configFile, ex);
        }
        requireEconomyForCosts(config, economy);
        RtpState initial = new RtpState(config, text.bundle(ID), this::formatMoney);
        validateLiveItems(initial);

        this.store = new RtpStore(database);
        store.ready().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING,
                        "could not prepare the rtp cooldowns table; RTP cooldown lookups will fail until this is fixed",
                        error);
            } else {
                context.logger().info("rtp cooldowns table ready (" + store.table() + ", "
                        + database.type().name().toLowerCase(Locale.ROOT) + ")");
            }
        });

        this.state.set(initial);
        this.controller = new RtpController(
                state::get, store, economy, context.scheduler(), context.logger(),
                new BukkitRtpMenuView(state::get),
                new BukkitRtpWorldAccess(context.scheduler()),
                RtpWarmupScheduler.bukkit(context.scheduler()),
                new RtpAdminStore() {
                    @Override
                    public CompletableFuture<Void> write(Destination updated) {
                        CompletableFuture<Void> future = new CompletableFuture<>();
                        context.scheduler().executeAsync(() -> {
                            try {
                                RtpConfig.writeDestination(configFile, updated);
                                future.complete(null);
                            } catch (Throwable ex) {
                                future.completeExceptionally(ex);
                            }
                        });
                        return future;
                    }

                    @Override
                    public void refresh() throws Exception {
                        rebuildState();
                    }
                });
        this.commands = new RtpCommands(state::get, controller, context.scheduler(), this::reload);
        this.listeners = new RtpListeners(controller);
        bindCommands();
        registerListeners();
        context.logger().info("rtp enabled (provider "
                + (economy != null && economy.available() ? economy.id() : "none") + ", "
                + config.destinations().size() + " destinations)");
    }

    @Override
    public void onDisable(ModuleContext context) {
        releaseCommands();
        unregisterListeners();
        if (controller != null) {
            controller.deactivate();
        }
    }

    private Path pluginFolder(Path moduleDataFolder) {
        // ModuleContext.dataFolder() is <plugin>/features/rtp.
        if (moduleDataFolder != null && moduleDataFolder.getParent() != null
                && moduleDataFolder.getParent().getParent() != null) {
            return moduleDataFolder.getParent().getParent();
        }
        return moduleDataFolder == null ? Path.of(".") : moduleDataFolder;
    }

    private static void requireEconomyForCosts(RtpConfig config, EconomyService economy) {
        boolean available = economy != null && economy.available();
        if (available) {
            return;
        }
        for (Destination destination : config.destinations().values()) {
            if (destination.enabled() && destination.cost() > 0d) {
                throw new IllegalStateException("rtp: destination '" + destination.id() + "' costs "
                        + RtpTime.plainMoney(destination.cost())
                        + " but no active economy provider is available (enable the economy feature with a provider)");
            }
        }
    }

    /** Reloads config, language bundle and safety rules atomically; keeps the old state on any failure. */
    public boolean reload(CommandSender sender) {
        RtpState old = state.get();
        if (old == null) {
            return false;
        }
        try {
            RtpState candidate = rebuildState();
            candidate.messages().send(sender, "reload.success",
                    "destinations", String.valueOf(candidate.config().destinations().size()));
            logger.info("rtp reloaded (" + candidate.config().destinations().size() + " destinations)");
            return true;
        } catch (Throwable ex) {
            String reason = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            logger.log(Level.WARNING, "rtp reload failed; keeping the previous configuration", ex);
            old.messages().send(sender, "reload.failed", "reason", reason);
            return false;
        }
    }

    /** Reads config and language from disk, validates them and swaps the active state. */
    RtpState rebuildState() throws Exception {
        RtpConfig config = RtpConfig.loadOrCreate(configFile);
        requireEconomyForCosts(config, economyService);
        TextService freshText = new TextService(pluginFolder, logger, textService.language());
        freshText.load();
        RtpState candidate = new RtpState(config, freshText.bundle(ID), this::formatMoney);
        validateLiveItems(candidate);
        state.set(candidate);
        return candidate;
    }

    private String formatMoney(double amount) {
        if (economyService != null && economyService.available()) {
            return economyService.format(amount);
        }
        return RtpTime.plainMoney(amount);
    }

    private void validateLiveItems(RtpState candidate) {
        if (Bukkit.getServer() == null) {
            return;
        }
        RtpConfig config = candidate.config();
        RtpConfig.AdminConfig admin = config.admin();
        requireItem("features/rtp.yml menu.filler", config.menu().filler().material());
        requireItem("features/rtp.yml admin-menu.filler", admin.filler().material());
        requireItem("features/rtp.yml admin-menu.edit-filler", admin.editFiller().material());
        requireItem("features/rtp.yml admin-menu.toggle", admin.toggle().material());
        requireItem("features/rtp.yml admin-menu.toggle disabled-material", admin.toggle().disabledMaterial());
        requireItem("features/rtp.yml admin-menu.min-radius", admin.minRadius().material());
        requireItem("features/rtp.yml admin-menu.max-radius", admin.maxRadius().material());
        requireItem("features/rtp.yml admin-menu.cooldown", admin.cooldown().material());
        requireItem("features/rtp.yml admin-menu.back", admin.back().material());
        for (Destination destination : config.destinations().values()) {
            requireItem("features/rtp.yml destinations." + destination.id() + ".icon",
                    destination.icon().material());
        }
    }

    private static void requireItem(String where, Material material) {
        if (material == null || !material.isItem()) {
            throw new IllegalStateException("rtp: " + where + " material "
                    + (material == null ? "null" : material.name()) + " is not an item");
        }
    }

    private void bindCommands() {
        if (Bukkit.getServer() == null) {
            return;
        }
        JavaPlugin plugin = corePlugin();
        for (String name : COMMANDS) {
            PluginCommand command = plugin.getCommand(name);
            if (command == null) {
                throw new IllegalStateException("command '/" + name + "' is missing from plugin.yml");
            }
            command.setExecutor(commands);
            command.setTabCompleter(commands);
        }
    }

    private void releaseCommands() {
        if (Bukkit.getServer() == null) {
            return;
        }
        Plugin plugin = Bukkit.getPluginManager().getPlugin("SparkleeCore");
        if (!(plugin instanceof JavaPlugin javaPlugin)) {
            return;
        }
        for (String name : COMMANDS) {
            PluginCommand command = javaPlugin.getCommand(name);
            if (command != null) {
                command.setExecutor(null);
                command.setTabCompleter(null);
            }
        }
    }

    private void registerListeners() {
        if (Bukkit.getServer() == null) {
            return;
        }
        Bukkit.getPluginManager().registerEvents(listeners, corePlugin());
    }

    private void unregisterListeners() {
        if (listeners == null || Bukkit.getServer() == null) {
            return;
        }
        try {
            HandlerList.unregisterAll(listeners);
        } catch (Throwable ignored) {
            // Plugin unload will drop remaining handlers anyway.
        }
    }

    private static JavaPlugin corePlugin() {
        if (Bukkit.getServer() != null) {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("SparkleeCore");
            if (plugin instanceof JavaPlugin javaPlugin) {
                return javaPlugin;
            }
        }
        throw new IllegalStateException("SparkleeCore plugin is not available to register rtp commands");
    }

    /** Current immutable state, for tests/diagnostics. */
    RtpState state() {
        return state.get();
    }

    RtpController controller() {
        return controller;
    }
}
