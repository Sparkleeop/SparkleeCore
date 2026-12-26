package dev.sparklee.core.module.modules.chatformat;

import dev.sparklee.core.text.TextService;
import io.papermc.paper.chat.ChatRenderer;
import java.util.Objects;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;

/**
 * Per-chat renderer. Immutable and safe to call from any thread: the format
 * and captured player/world names never change, and the shared text service
 * is thread-safe after startup.
 *
 * <p>The chat message component is converted to plain text and handed to the
 * text service as an unparsed placeholder, so player-typed content can never
 * inject colors, MiniMessage tags or click/hover components.
 */
public final class ChatFormatRenderer implements ChatRenderer {

    private final TextService text;
    private final String format;
    private final String playerName;
    private final String worldName;

    ChatFormatRenderer(TextService text, String format, String playerName, String worldName) {
        this.text = Objects.requireNonNull(text, "text");
        this.format = Objects.requireNonNull(format, "format");
        this.playerName = Objects.requireNonNull(playerName, "playerName");
        this.worldName = Objects.requireNonNull(worldName, "worldName");
    }

    @Override
    public Component render(Player source, Component sourceDisplayName, Component message, Audience viewer) {
        String displayName = sourceDisplayName == null
                ? playerName
                : PlainTextComponentSerializer.plainText().serialize(sourceDisplayName);
        String messageText = message == null
                ? ""
                : PlainTextComponentSerializer.plainText().serialize(message);
        return text.renderTemplate(format, source,
                "player", playerName,
                "display_name", displayName,
                "world", worldName,
                "message", messageText);
    }
}
