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

    /** Removes up to {@code item}'s amount of similar stacks; used to roll back a delivery that could not be recorded. */
    static boolean remove(Inventory inventory, ItemStack item) {
        if (inventory == null || item == null || item.isEmpty() || item.getAmount() <= 0) {
            return false;
        }
        int needed = item.getAmount();
        int available = 0;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack current = inventory.getItem(slot);
            if (current != null && !current.isEmpty() && current.isSimilar(item)) {
                available += current.getAmount();
            }
        }
        if (available < needed) {
            return false;
        }
        for (int slot = 0; slot < inventory.getSize() && needed > 0; slot++) {
            ItemStack current = inventory.getItem(slot);
            if (current == null || current.isEmpty() || !current.isSimilar(item)) {
                continue;
            }
            int take = Math.min(needed, current.getAmount());
            if (take >= current.getAmount()) {
                inventory.setItem(slot, null);
            } else {
                ItemStack remainder = current.clone();
                remainder.setAmount(current.getAmount() - take);
                inventory.setItem(slot, remainder);
            }
            needed -= take;
        }
        return needed == 0;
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
