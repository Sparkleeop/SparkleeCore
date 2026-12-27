package dev.sparklee.core.module.modules.kits;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Inventory holder carrying an open edit GUI. */
public final class KitEditHolder implements InventoryHolder {

    private final KitEditSession session;
    private Inventory inventory;

    public KitEditHolder(KitEditSession session) {
        this.session = session;
    }

    public KitEditSession session() {
        return session;
    }

    void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
