package dev.sparklee.core.text;

import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * The messages of one module, for example {@code text.bundle("homes")}.
 *
 * <p>Each module keeps its texts in {@code plugins/SparkleeCore/lang/<module>/<locale>.yml}.
 * Default files bundled in the jar are copied there on first use and are never
 * overwritten, so edits made by the server owner stay intact. Looking up a key
 * in the active language falls back to the bundled defaults of that language
 * and then to English ({@code en}).
 *
 * <p>Templates may use MiniMessage tags ({@code <red>}), legacy ampersand or
 * section codes ({@code &a}, {@code §a}) and hex ({@code &#RRGGBB}).
 * Placeholders are passed as name/value pairs and may be written either as
 * {@code <name>} (MiniMessage style) or {@code %name%} (legacy style); values
 * are inserted as plain text, never parsed as formatting.
 */
public final class Messages {

    private final TextService service;
    private final String bundleId;

    Messages(TextService service, String bundleId) {
        this.service = service;
        this.bundleId = bundleId;
    }

    /** Bundle id, for example {@code homes}. */
    public String bundleId() {
        return bundleId;
    }

    /**
     * Raw template for {@code key} in the active language, before any parsing.
     *
     * @return the template, or {@code null} when the key exists nowhere
     */
    public String raw(String key) {
        return service.raw(bundleId, key);
    }

    /** Renders {@code key} without a player context (no player placeholders). */
    public Component get(String key, String... placeholders) {
        return service.render(bundleId, key, null, placeholders);
    }

    /**
     * Renders {@code key} for {@code receiver}. When the receiver is a player
     * and PlaceholderAPI is installed, {@code %placeholder%} values are
     * expanded for that player.
     */
    public Component get(CommandSender receiver, String key, String... placeholders) {
        Player player = receiver instanceof Player p ? p : null;
        return service.render(bundleId, key, player, placeholders);
    }

    /** Renders {@code key} and sends it to {@code receiver}. */
    public void send(CommandSender receiver, String key, String... placeholders) {
        Objects.requireNonNull(receiver, "receiver");
        receiver.sendMessage(get(receiver, key, placeholders));
    }

    /**
     * Renders a custom template (for example a configurable broadcast format)
     * with the same formatting rules as message keys. Values are plain text.
     */
    public Component renderTemplate(String template, String... placeholders) {
        return service.renderTemplate(template, null, placeholders);
    }

    /** Renders a custom template, expanding PlaceholderAPI placeholders for a player receiver. */
    public Component renderTemplate(CommandSender receiver, String template, String... placeholders) {
        Objects.requireNonNull(receiver, "receiver");
        Player player = receiver instanceof Player p ? p : null;
        return service.renderTemplate(template, player, placeholders);
    }

    /** Renders a custom template and sends it to {@code receiver}. */
    public void sendTemplate(CommandSender receiver, String template, String... placeholders) {
        Objects.requireNonNull(receiver, "receiver");
        receiver.sendMessage(renderTemplate(receiver, template, placeholders));
    }
}
