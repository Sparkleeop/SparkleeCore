package dev.sparklee.core.text;

import org.bukkit.entity.Player;

/**
 * Optional placeholder expansion step applied to a message template before it
 * is parsed. The real implementation delegates to PlaceholderAPI when that
 * plugin is installed; tests plug in a simple fake.
 */
@FunctionalInterface
public interface PlaceholderHook {

    /**
     * @param player recipient of the message, used by player-specific placeholders
     * @param text   template before MiniMessage parsing
     * @return the template with placeholders expanded
     */
    String apply(Player player, String text);
}
