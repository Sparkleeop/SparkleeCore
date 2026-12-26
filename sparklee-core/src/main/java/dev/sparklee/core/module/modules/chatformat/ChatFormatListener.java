package dev.sparklee.core.module.modules.chatformat;

import dev.sparklee.core.text.TextService;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Objects;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Formats player chat through Paper's {@link AsyncChatEvent} on both Paper and
 * Folia. The listener runs at the lowest priority so other plugins can still
 * cancel the event or replace the renderer, and cancelled events are left
 * untouched.
 */
public final class ChatFormatListener implements Listener {

    private final ChatFormatConfig config;
    private final TextService text;

    public ChatFormatListener(ChatFormatConfig config, TextService text) {
        this.config = Objects.requireNonNull(config, "config");
        this.text = Objects.requireNonNull(text, "text");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (event.isCancelled()) {
            return;
        }
        Player player = event.getPlayer();
        String format = config.selectFormat(player);
        String playerName = player.getName();
        World world = player.getWorld();
        String worldName = world == null ? "" : world.getName();
        event.renderer(new ChatFormatRenderer(text, format, playerName, worldName));
    }
}
