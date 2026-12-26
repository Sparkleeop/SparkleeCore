package dev.sparklee.core.module.modules.lagclearer;

import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in lag clearer module: every {@code interval-seconds} in
 * {@code features/lagclearer.yml} it removes dropped item entities only,
 * chunk by chunk on each region's own thread. {@code /lagclear} runs the same
 * clear immediately.
 */
public final class LagClearerModule implements SparkleeModule {

    public static final String ID = "lagclearer";
    private static final String COMMAND = "lagclear";

    private LagClearer clearer;
    private LagClearerCommands commands;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("lagclearer needs the shared text service, which is not available");
        }

        LagClearerConfig config;
        try {
            config = LagClearerConfig.loadOrCreate(context.configFile());
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + context.configFile(), ex);
        }

        Messages messages = text.bundle(ID);
        clearer = new LagClearer(context.scheduler(), context.logger());
        commands = new LagClearerCommands(clearer, messages, context.scheduler());
        bindCommand();
        clearer.start(config.intervalTicks());
        context.logger().info("lagclearer enabled (dropped items only, every "
                + config.intervalSeconds() + "s)");
    }

    @Override
    public void onDisable(ModuleContext context) {
        if (clearer != null) {
            clearer.stop();
        }
        releaseCommand();
    }

    private void bindCommand() {
        JavaPlugin plugin = corePlugin();
        PluginCommand command = plugin.getCommand(COMMAND);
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
        throw new IllegalStateException("SparkleeCore plugin is not available to register lagclearer command");
    }
}
