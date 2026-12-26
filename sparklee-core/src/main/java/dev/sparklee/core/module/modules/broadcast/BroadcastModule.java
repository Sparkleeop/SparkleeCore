package dev.sparklee.core.module.modules.broadcast;

import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in broadcast module: {@code /broadcast <message>} sends the format in
 * {@code features/broadcast.yml} to every online player.
 */
public final class BroadcastModule implements SparkleeModule {

    public static final String ID = "broadcast";
    private static final String COMMAND = "broadcast";

    private BroadcastCommands commands;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("broadcast needs the shared text service, which is not available");
        }

        BroadcastConfig config;
        try {
            config = BroadcastConfig.loadOrCreate(context.configFile());
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + context.configFile(), ex);
        }

        Messages messages = text.bundle(ID);
        commands = new BroadcastCommands(config, messages, context.scheduler(), context.logger());
        bindCommand();
        context.logger().info("broadcast enabled");
    }

    @Override
    public void onDisable(ModuleContext context) {
        releaseCommand();
    }

    private void bindCommand() {
        PluginCommand command = corePlugin().getCommand(COMMAND);
        if (command == null) {
            throw new IllegalStateException("command '/" + COMMAND + "' is missing from plugin.yml");
        }
        command.setExecutor(commands);
    }

    private void releaseCommand() {
        if (Bukkit.getServer() == null) {
            return;
        }
        Plugin plugin = Bukkit.getPluginManager().getPlugin("SparkleeCore");
        if (!(plugin instanceof JavaPlugin javaPlugin)) {
            return;
        }
        PluginCommand command = javaPlugin.getCommand(COMMAND);
        if (command != null) {
            command.setExecutor(null);
        }
    }

    private static JavaPlugin corePlugin() {
        if (Bukkit.getServer() != null) {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("SparkleeCore");
            if (plugin instanceof JavaPlugin javaPlugin) {
                return javaPlugin;
            }
        }
        throw new IllegalStateException("SparkleeCore plugin is not available to register broadcast command");
    }
}
