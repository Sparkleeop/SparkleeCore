package dev.sparklee.core.module.modules.kits;

import org.bukkit.entity.Player;

/** Presents and opens the kit chest menu. */
@FunctionalInterface
public interface KitMenuView {

    /**
     * Renders and shows {@code menu} to {@code player}. Must run on the
     * player's entity thread.
     */
    void open(Player player, KitMenu menu);
}
