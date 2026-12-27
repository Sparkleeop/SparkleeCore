package dev.sparklee.core.module.modules.homes;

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
import org.bukkit.Material;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in homes module: players save and teleport to named homes stored in
 * the shared database, and {@code /homes} opens a chest menu of their home
 * slots. Enabled/disabled with {@code features/homes.yml}.
 */
public final class HomesModule implements SparkleeModule {

    public static final String ID = "homes";
    private static final List<String> COMMANDS = List.of("home", "sethome", "delhome", "homes");

    private HomesCommands commands;
    private HomesMenuController menu;
    private HomesMenuListeners listeners;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        DatabaseService database = context.service(DatabaseService.class);
        if (text == null) {
            throw new IllegalStateException("homes needs the shared text service, which is not available");
        }
        if (database == null) {
            throw new IllegalStateException("homes needs the shared database service, which is not available");
        }

        HomesConfig config;
        try {
            config = HomesConfig.loadOrCreate(context.configFile());
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + context.configFile(), ex);
        }
        validateMenuMaterials(config.menu());

        Messages messages = text.bundle(ID);
        HomeStore store = new HomeStore(database);
        store.ready().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING,
                        "could not prepare the homes table; home commands will fail until this is fixed", error);
            } else {
                context.logger().info("homes table ready (" + store.table() + ", "
                        + database.type().name().toLowerCase(Locale.ROOT) + ")");
            }
        });

        menu = new HomesMenuController(
                config, store, messages, context.scheduler(), context.logger(),
                new BukkitHomesMenuView(config, messages));
        commands = new HomesCommands(store, messages, context.scheduler(), context.logger(), config.maxHomes(), menu);
        listeners = new HomesMenuListeners(menu);
        bindCommands();
        registerListeners();
        context.logger().info("homes enabled (max " + config.maxHomes() + " homes per player)");
    }

    @Override
    public void onDisable(ModuleContext context) {
        releaseCommands();
        unregisterListeners();
        if (menu != null) {
            menu.deactivate();
        }
    }

    /**
     * On a live server, make sure every configured menu icon is an actual item
     * before any menu opens. Headless config tests stop at the enum-level check.
     */
    private static void validateMenuMaterials(HomesConfig.MenuConfig menu) {
        if (Bukkit.getServer() == null) {
            return;
        }
        requireItem("filler", menu.filler());
        requireItem("new-home", menu.newHome());
        requireItem("new-home-indicator", menu.newHomeIndicator());
        requireItem("primary-bed", menu.primaryBed());
        requireItem("primary-dye", menu.primaryDye());
        requireItem("bed", menu.bed());
        requireItem("other-dye", menu.otherDye());
        requireItem("previous-page", menu.previousPage());
        requireItem("next-page", menu.nextPage());
    }

    private static void requireItem(String key, Material material) {
        if (!material.isItem()) {
            throw new IllegalStateException("homes: features/homes.yml menu." + key + " material "
                    + material.name() + " is not an item and cannot be shown in a menu");
        }
    }

    /** Hooks the four plugin.yml commands up to this module's executor. */
    private void bindCommands() {
        JavaPlugin plugin = corePlugin();
        for (String name : COMMANDS) {
            PluginCommand command = plugin.getCommand(name);
            if (command == null) {
                throw new IllegalStateException("command '/" + name + "' is missing from plugin.yml");
            }
            command.setExecutor(commands);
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
        throw new IllegalStateException("SparkleeCore plugin is not available to register home commands");
    }
}
