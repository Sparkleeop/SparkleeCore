package dev.sparklee.core.module.modules.rtp;

import java.util.Objects;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/**
 * Marker holder for every RTP menu (main, admin list, admin edit). Only
 * inventories carrying this holder are routed to the RTP controller; other
 * inventories are ignored.
 */
public final class RtpMenuHolder implements InventoryHolder {

    private final RtpMenuModel model;
    private Inventory inventory;
    private boolean closing;

    public RtpMenuHolder(RtpMenuModel model) {
        this.model = Objects.requireNonNull(model, "model");
    }

    public RtpMenuModel model() {
        return model;
    }

    public RtpMenuModel.Type type() {
        return model.type();
    }

    void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    /** True the first time the close is handled (prevents double handling). */
    boolean markClosing() {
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
