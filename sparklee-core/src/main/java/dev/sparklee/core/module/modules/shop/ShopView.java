package dev.sparklee.core.module.modules.shop;

import org.bukkit.entity.Player;

/** Opens one rendered shop screen. Implementations must run on the entity thread. */
public interface ShopView {

    ShopGuiHolder open(Player player, ShopMenuModel model, ShopState state);
}
