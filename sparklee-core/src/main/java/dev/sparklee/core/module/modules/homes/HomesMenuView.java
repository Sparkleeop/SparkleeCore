package dev.sparklee.core.module.modules.homes;

import org.bukkit.entity.Player;

/** Opens the homes menu for a player and returns the holder used for click routing. */
public interface HomesMenuView {

    /** Must be called on the player's entity thread. */
    HomesMenuHolder open(Player player, HomesMenu menu);
}
