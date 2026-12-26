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
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in homes module: players save and teleport to named homes stored in
 * the shared database. Enabled/disabled with {@code features/homes.yml}.
 */
public final class HomesModule implements SparkleeModule {

    public static final String ID = "homes";
    private static final List<String> COMMANDS = List.of("home", "sethome", "delhome", "homes");

    private HomesCommands commands;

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

        commands = new HomesCommands(store, messages, context.scheduler(), context.logger(), config.maxHomes());
        bindCommands();
        context.logger().info("homes enabled (max " + config.maxHomes() + " homes per player)");
    }

    @Override
    public void onDisable(ModuleContext context) {
        releaseCommands();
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
