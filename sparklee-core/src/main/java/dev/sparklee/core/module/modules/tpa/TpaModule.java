package dev.sparklee.core.module.modules.tpa;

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
 * Built-in teleport-request module: {@code /tpa}, {@code /tpahere},
 * {@code /tpaccept}, {@code /tpdeny} and {@code /tpcancel}. Requests are
 * held in memory and expire after {@code timeout-seconds} in
 * {@code features/tpa.yml}.
 */
public final class TpaModule implements SparkleeModule {

    public static final String ID = "tpa";
    private static final List<String> COMMANDS = List.of("tpa", "tpahere", "tpaccept", "tpdeny", "tpcancel");

    private TpaCommands commands;
    private TpaRequests requests;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("tpa needs the shared text service, which is not available");
        }

        TpaConfig config;
        try {
            config = TpaConfig.loadOrCreate(context.configFile());
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + context.configFile(), ex);
        }

        Messages messages = text.bundle(ID);
        requests = new TpaRequests();
        commands = new TpaCommands(requests, messages, context.scheduler(), context.logger(), config.timeoutMillis());
        bindCommands();
        context.logger().info("tpa enabled (request timeout " + config.timeoutSeconds() + "s)");
    }

    @Override
    public void onDisable(ModuleContext context) {
        releaseCommands();
        if (requests != null) {
            requests.clear();
        }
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
        throw new IllegalStateException("SparkleeCore plugin is not available to register tpa commands");
    }
}
