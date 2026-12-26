package dev.sparklee.core.module.modules.auctionhouse;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Inventory holder that carries the pure menu model for click routing. */
public final class AuctionMenuHolder implements InventoryHolder {

    private final AuctionMenu menu;
    private Inventory inventory;

    public AuctionMenuHolder(AuctionMenu menu) {
        this.menu = menu;
    }

    public AuctionMenu menu() {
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
