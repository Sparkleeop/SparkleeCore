package dev.sparklee.core.module.modules.auctionhouse;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Player-inventory helpers that work on the entity thread (Paper or Folia). */
final class InventoryUtil {

    private InventoryUtil() {
    }

    /**
     * Whether {@code inventory} has enough room to hold the whole {@code item}
     * stack. Used before charging a buyer and before granting any claim.
     */
    static boolean canFit(Inventory inventory, ItemStack item) {
        if (inventory == null || item == null || item.isEmpty() || item.getAmount() <= 0) {
            return false;
        }
        int maxStack = item.getMaxStackSize();
        if (maxStack < 1) {
            maxStack = 64;
        }
        long capacity = 0;
        ItemStack[] contents = inventory.getStorageContents();
        if (contents != null) {
            for (ItemStack slot : contents) {
                if (slot == null || slot.isEmpty()) {
                    capacity += maxStack;
                } else if (slot.isSimilar(item)) {
                    int room = maxStack - slot.getAmount();
                    if (room > 0) {
                        capacity += room;
                    }
                }
                if (capacity >= item.getAmount()) {
                    return true;
                }
            }
        }
        return capacity >= item.getAmount();
    }

    /** Adds {@code item} to {@code inventory}; true only when the whole stack fit. */
    static boolean grant(Inventory inventory, ItemStack item) {
        if (inventory == null || item == null || item.isEmpty() || item.getAmount() <= 0) {
            return false;
        }
        if (!canFit(inventory, item)) {
            return false;
        }
        var leftover = inventory.addItem(item);
        return leftover == null || leftover.isEmpty();
    }
}
