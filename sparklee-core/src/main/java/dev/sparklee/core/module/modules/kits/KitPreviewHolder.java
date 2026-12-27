package dev.sparklee.core.module.modules.kits;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Read-only inventory holder for {@code /kit preview}; all clicks are cancelled. */
public final class KitPreviewHolder implements InventoryHolder {

    private final String kitId;
    private Inventory inventory;

    public KitPreviewHolder(String kitId) {
        this.kitId = kitId;
    }

    public String kitId() {
        return kitId;
    }

    void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
