package dev.sparklee.core.module.modules.spawn;

import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in spawn module: {@code /setspawn} saves the server spawn point in
 * the shared database and {@code /spawn} teleports players to it.
 * Enabled/disabled with {@code features/spawn.yml}.
 */
public final class SpawnModule implements SparkleeModule {

    public static final String ID = "spawn";
    private static final List<String> COMMANDS = List.of("spawn", "setspawn");

    private SpawnCommands commands;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        DatabaseService database = context.service(DatabaseService.class);
        if (text == null) {
            throw new IllegalStateException("spawn needs the shared text service, which is not available");
        }
        if (database == null) {
            throw new IllegalStateException("spawn needs the shared database service, which is not available");
        }

        Messages messages = text.bundle(ID);
        SpawnStore store = new SpawnStore(database);
        store.ready().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING,
                        "could not prepare the spawn table; spawn commands will fail until this is fixed", error);
            } else {
                context.logger().info("spawn table ready (" + store.table() + ", "
                        + database.type().name().toLowerCase(Locale.ROOT) + ")");
            }
        });

        commands = new SpawnCommands(store, messages, context.scheduler(), context.logger());
        bindCommands();
        context.logger().info("spawn enabled");
    }

    @Override
    public void onDisable(ModuleContext context) {
        releaseCommands();
    }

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
        throw new IllegalStateException("SparkleeCore plugin is not available to register spawn commands");
    }
}
