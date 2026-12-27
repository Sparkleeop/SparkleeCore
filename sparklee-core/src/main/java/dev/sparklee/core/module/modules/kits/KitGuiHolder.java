package dev.sparklee.core.module.modules.kits;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Inventory holder carrying a rendered configured menu page. */
public final class KitGuiHolder implements InventoryHolder {

    private final KitGuiSession session;
    private Inventory inventory;

    public KitGuiHolder(KitGuiSession session) {
        this.session = session;
    }

    public KitGuiSession session() {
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
