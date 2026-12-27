package dev.sparklee.core.module.modules.rtp;

import org.bukkit.entity.Player;

/**
 * Opens one RTP menu screen for a player. The controller calls this on the
 * player's entity thread; production uses {@link BukkitRtpMenuView}.
 */
public interface RtpMenuView {

    /** Opens the menu inventory for {@code player} and returns its marker holder. */
    RtpMenuHolder open(Player player, RtpMenuModel model);
}
