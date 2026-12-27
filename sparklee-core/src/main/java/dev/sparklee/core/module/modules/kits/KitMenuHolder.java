package dev.sparklee.core.module.modules.kits;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Inventory holder that carries the pure kit menu model for click routing. */
public final class KitMenuHolder implements InventoryHolder {

    private final KitMenu menu;
    private Inventory inventory;

    public KitMenuHolder(KitMenu menu) {
        this.menu = menu;
    }

    public KitMenu menu() {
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
