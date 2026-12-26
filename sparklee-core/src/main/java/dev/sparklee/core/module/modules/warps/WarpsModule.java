package dev.sparklee.core.module.modules.warps;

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
 * Built-in warps module: server-wide named teleport points stored in the
 * shared database. Enabled/disabled with {@code features/warps.yml}.
 */
public final class WarpsModule implements SparkleeModule {

    public static final String ID = "warps";
    private static final List<String> COMMANDS = List.of("warp", "warps", "setwarp", "delwarp");

    private WarpsCommands commands;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        DatabaseService database = context.service(DatabaseService.class);
        if (text == null) {
            throw new IllegalStateException("warps needs the shared text service, which is not available");
        }
        if (database == null) {
            throw new IllegalStateException("warps needs the shared database service, which is not available");
        }

        Messages messages = text.bundle(ID);
        WarpStore store = new WarpStore(database);
        store.ready().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING,
                        "could not prepare the warps table; warp commands will fail until this is fixed", error);
            } else {
                context.logger().info("warps table ready (" + store.table() + ", "
                        + database.type().name().toLowerCase(Locale.ROOT) + ")");
            }
        });

        commands = new WarpsCommands(store, messages, context.scheduler(), context.logger());
        bindCommands();
        context.logger().info("warps enabled");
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
        throw new IllegalStateException("SparkleeCore plugin is not available to register warp commands");
    }
}
