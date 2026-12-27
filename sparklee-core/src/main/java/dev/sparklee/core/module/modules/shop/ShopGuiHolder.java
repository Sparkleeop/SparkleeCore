package dev.sparklee.core.module.modules.shop;

import java.util.Objects;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/**
 * Marker holder carrying the model of the top inventory. Listeners only route
 * clicks/drags/closes whose top inventory has this holder.
 */
public final class ShopGuiHolder implements InventoryHolder {

    private final ShopMenuModel model;
    private Inventory inventory;
    private boolean closing;

    public ShopGuiHolder(ShopMenuModel model) {
        this.model = Objects.requireNonNull(model, "model");
    }

    public ShopMenuModel model() {
        return model;
    }

    public ShopGuiType type() {
        return model.type();
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    public Inventory inventory() {
        return inventory;
    }

    /** True once the controller has handled the close (prevents double handling). */
    public boolean markClosing() {
        if (closing) {
            return false;
        }
        closing = true;
        return true;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
