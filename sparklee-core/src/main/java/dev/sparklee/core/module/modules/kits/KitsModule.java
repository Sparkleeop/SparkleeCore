package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in kits module: chest menu and direct-command kits with permissions,
 * cooldowns, one-time claims and optional console commands. Definitions live
 * under {@code kits} in {@code features/kits.yml}; no kit is enabled by
 * default. Claim state is stored per player in the prefixed
 * {@code sparklee_kits} table.
 */
public final class KitsModule implements SparkleeModule {

    public static final String ID = "kits";
    public static final String PERMISSION_USE = "sparklee.kits.use";
    public static final String PERMISSION_ADMIN = "sparklee.kits.admin";
    private static final List<String> COMMANDS = List.of("kits", "kit");

    private final KitItemFactory itemFactoryOverride;
    private KitsService service;
    private KitsCommands commands;
    private KitsListeners listeners;

    public KitsModule() {
        this(null);
    }

    /** Test seam: replaces the Bukkit item builder with an item seam. */
    KitsModule(KitItemFactory itemFactoryOverride) {
        this.itemFactoryOverride = itemFactoryOverride;
    }

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("kits needs the shared text service, which is not available");
        }
        DatabaseService database = context.service(DatabaseService.class);
        if (database == null) {
            throw new IllegalStateException("kits needs the shared database service, which is not available");
        }

        KitsConfig config;
        try {
            config = KitsConfig.loadOrCreate(context.configFile());
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + context.configFile(), ex);
        }

        Messages messages = text.bundle(ID);
        KitItemFactory itemFactory = itemFactoryOverride != null
                ? itemFactoryOverride
                : new BukkitKitItemFactory(messages);
        // Build every configured item once on enable so bad enchantments or
        // damage settings fail only this module with a clear reason.
        for (KitDefinition kit : config.ordered()) {
            try {
                itemFactory.create(kit, null);
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("kits: invalid kit '" + kit.id() + "': " + ex.getMessage(), ex);
            } catch (RuntimeException ex) {
                throw new IllegalStateException("kits: cannot build items for kit '" + kit.id()
                        + "': " + ex.getMessage(), ex);
            }
        }

        KitStore store = new KitStore(database);
        store.ready().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING,
                        "could not prepare the kits table; kit claims will fail until this is fixed", error);
            } else {
                context.logger().info("kits table ready (" + store.table() + ", "
                        + database.type().name().toLowerCase(Locale.ROOT) + ")");
            }
        });

        service = new KitsService(config, store, itemFactory, context.scheduler(), context.logger());
        KitMenuView view = new BukkitKitMenuView(messages);
        KitsGuiController gui = new KitsGuiController(
                service, messages, context.scheduler(), context.logger(), view);
        commands = new KitsCommands(service, gui, messages, context.scheduler(), context.logger());
        listeners = new KitsListeners(gui);
        bindCommands();
        registerListeners();
        context.logger().info("kits enabled (" + config.kits().size() + " kits configured)");
    }

    @Override
    public void onDisable(ModuleContext context) {
        if (service != null) {
            service.deactivate();
        }
        releaseCommands();
        unregisterListeners();
    }

    private void bindCommands() {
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

    private void registerListeners() {
        JavaPlugin plugin = corePlugin();
        Bukkit.getPluginManager().registerEvents(listeners, plugin);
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
        throw new IllegalStateException("SparkleeCore plugin is not available to register kits commands");
    }
}
