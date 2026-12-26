package dev.sparklee.core.module.modules.auctionhouse;

import org.bukkit.entity.Player;

/** Opens an auction menu for a player; tests replace this with a recording double. */
public interface MenuView {

    void open(Player player, AuctionMenu menu);
}
