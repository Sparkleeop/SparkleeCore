package dev.sparklee.core.module.modules.kits;

import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Builds the grant item stacks for a kit. Called on the player's entity thread. */
@FunctionalInterface
public interface KitItemFactory {

    /**
     * Builds fresh item stacks for {@code kit}. {@code player} may be null
     * when validating configured items during module enable.
     *
     * @throws IllegalArgumentException when an item cannot be built from its config
     */
    List<ItemStack> create(KitDefinition kit, Player player);
}
