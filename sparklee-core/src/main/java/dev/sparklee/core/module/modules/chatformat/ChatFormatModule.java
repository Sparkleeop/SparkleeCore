package dev.sparklee.core.module.modules.chatformat;

import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.bukkit.Bukkit;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in chat format module: formats player chat using {@code format} and
 * optional ordered {@code permission-formats} from
 * {@code features/chatformat.yml}, rendered through the shared text service.
 */
public final class ChatFormatModule implements SparkleeModule {

    public static final String ID = "chatformat";

    private ChatFormatListener listener;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("chatformat needs the shared text service, which is not available");
        }

        ChatFormatConfig config;
        try {
            config = ChatFormatConfig.loadOrCreate(context.configFile());
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + context.configFile(), ex);
        }

        ChatFormatListener created = new ChatFormatListener(config, text);
        JavaPlugin plugin = corePlugin();
        plugin.getServer().getPluginManager().registerEvents(created, plugin);
        listener = created;
        context.logger().info("chatformat enabled");
    }

    @Override
    public void onDisable(ModuleContext context) {
        ChatFormatListener active = listener;
        if (active == null) {
            return;
        }
        listener = null;
        HandlerList.unregisterAll(active);
    }

    private static JavaPlugin corePlugin() {
        if (Bukkit.getServer() != null) {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("SparkleeCore");
            if (plugin instanceof JavaPlugin javaPlugin) {
                return javaPlugin;
            }
        }
        throw new IllegalStateException("SparkleeCore plugin is not available to register chatformat listener");
    }
}
