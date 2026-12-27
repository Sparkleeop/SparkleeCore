package dev.sparklee.core.module.modules.kits;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Inventory helpers that run on the player's entity thread (Paper or Folia). */
final class KitInventoryUtil {

    private KitInventoryUtil() {
    }

    /**
     * Whether the inventory can hold the whole set of items at once. Works on
     * clones of the storage contents so it never touches the live inventory.
     */
    static boolean canFitAll(Inventory inventory, List<ItemStack> items) {
        if (inventory == null || items == null || items.isEmpty()) {
            return false;
        }
        ItemStack[] contents = inventory.getStorageContents();
        if (contents == null) {
            return false;
        }
        ItemStack[] simulated = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            simulated[i] = contents[i] == null ? null : contents[i].clone();
        }
        for (ItemStack item : items) {
            if (item == null || item.isEmpty() || item.getAmount() <= 0) {
                continue;
            }
            int remaining = item.getAmount();
            int maxStack = Math.max(1, item.getMaxStackSize());
            // Top up similar partial stacks first, like addItem does.
            for (ItemStack slot : simulated) {
                if (remaining <= 0) {
                    break;
                }
                if (slot != null && !slot.isEmpty() && slot.isSimilar(item) && slot.getAmount() < maxStack) {
                    int add = Math.min(remaining, maxStack - slot.getAmount());
                    slot.setAmount(slot.getAmount() + add);
                    remaining -= add;
                }
            }
            // Then fill empty slots.
            for (int i = 0; i < simulated.length && remaining > 0; i++) {
                ItemStack slot = simulated[i];
                if (slot == null || slot.isEmpty()) {
                    int add = Math.min(remaining, maxStack);
                    ItemStack placed = item.clone();
                    placed.setAmount(add);
                    simulated[i] = placed;
                    remaining -= add;
                }
            }
            if (remaining > 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Grants every item in one go. If anything cannot be added, any items
     * already placed are removed again, so nothing is dropped or lost.
     */
    static boolean grantAll(Inventory inventory, List<ItemStack> items) {
        if (inventory == null || items == null || items.isEmpty() || !canFitAll(inventory, items)) {
            return false;
        }
        ItemStack[] raw = inventory.getStorageContents();
        ItemStack[] before = new ItemStack[raw.length];
        for (int i = 0; i < raw.length; i++) {
            before[i] = raw[i] == null ? null : raw[i].clone();
        }
        ItemStack[] toAdd = new ItemStack[items.size()];
        for (int i = 0; i < items.size(); i++) {
            toAdd[i] = items.get(i).clone();
        }
        Map<Integer, ItemStack> leftover = inventory.addItem(toAdd);
        if (leftover != null && !leftover.isEmpty()) {
            for (int i = 0; i < before.length; i++) {
                inventory.setItem(i, before[i] == null ? null : before[i].clone());
            }
            return false;
        }
        return true;
    }
}
