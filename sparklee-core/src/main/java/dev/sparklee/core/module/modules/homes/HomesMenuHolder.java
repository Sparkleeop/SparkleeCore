package dev.sparklee.core.module.modules.homes;

import java.util.Objects;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/**
 * Marker holder for the homes menu. Only inventories carrying this holder are
 * treated as homes menus by the listener and the GUI controller.
 */
public final class HomesMenuHolder implements InventoryHolder {

    private final HomesMenu menu;
    private Inventory inventory;

    public HomesMenuHolder(HomesMenu menu) {
        this.menu = Objects.requireNonNull(menu, "menu");
    }

    public HomesMenu menu() {
        return menu;
    }

    void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
