package dev.sparklee.core.module.modules.shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/** Player-inventory helpers. Every method must run on the owning entity thread. */
public final class InventoryUtil {

    private InventoryUtil() {
    }

    /** Counts items similar to {@code sample} in the storage contents. */
    public static int count(PlayerInventory inventory, ItemStack sample) {
        if (sample == null || sample.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (ItemStack stack : inventory.getStorageContents()) {
            if (stack != null && !stack.isEmpty() && stack.isSimilar(sample)) {
                count += stack.getAmount();
            }
        }
        return count;
    }

    /** Removes up to {@code amount} items similar to {@code sample}; returns how many were removed. */
    public static int remove(PlayerInventory inventory, ItemStack sample, int amount) {
        if (sample == null || sample.isEmpty() || amount <= 0) {
            return 0;
        }
        ItemStack[] contents = inventory.getStorageContents();
        int remaining = amount;
        for (int slot = 0; slot < contents.length && remaining > 0; slot++) {
            ItemStack stack = contents[slot];
            if (stack == null || stack.isEmpty() || !stack.isSimilar(sample)) {
                continue;
            }
            int take = Math.min(remaining, stack.getAmount());
            remaining -= take;
            if (take == stack.getAmount()) {
                inventory.setItem(slot, null);
            } else {
                stack.setAmount(stack.getAmount() - take);
                inventory.setItem(slot, stack);
            }
        }
        return amount - remaining;
    }

    /** Simulates adding all stacks to storage contents; true when they would all fit. */
    public static boolean canFit(PlayerInventory inventory, List<ItemStack> products) {
        if (products == null || products.isEmpty()) {
            return true;
        }
        ItemStack[] simulated = inventory.getStorageContents().clone();
        for (int i = 0; i < simulated.length; i++) {
            if (simulated[i] != null) {
                simulated[i] = simulated[i].clone();
            }
        }
        for (ItemStack product : products) {
            if (product == null || product.isEmpty()) {
                continue;
            }
            int remaining = product.getAmount();
            int max = Math.max(1, product.getMaxStackSize());
            for (int i = 0; i < simulated.length && remaining > 0; i++) {
                ItemStack existing = simulated[i];
                if (existing != null && !existing.isEmpty() && existing.isSimilar(product)
                        && existing.getAmount() < max) {
                    int add = Math.min(remaining, max - existing.getAmount());
                    existing.setAmount(existing.getAmount() + add);
                    remaining -= add;
                }
            }
            for (int i = 0; i < simulated.length && remaining > 0; i++) {
                ItemStack existing = simulated[i];
                if (existing == null || existing.isEmpty()) {
                    int add = Math.min(remaining, max);
                    ItemStack placed = product.clone();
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

    /** Adds all stacks; returns stacks that did not fit. */
    public static List<ItemStack> addAll(PlayerInventory inventory, List<ItemStack> products) {
        List<ItemStack> leftovers = new ArrayList<>();
        if (products == null || products.isEmpty()) {
            return leftovers;
        }
        for (ItemStack product : products) {
            if (product == null || product.isEmpty()) {
                continue;
            }
            Map<Integer, ItemStack> left = inventory.addItem(product.clone());
            if (left != null) {
                leftovers.addAll(left.values());
            }
        }
        return leftovers;
    }

    /**
     * Returns items after a failed deposit or closing the sell GUI. Items that
     * still do not fit are dropped at the player's location as a last resort;
     * returns the stacks dropped (or unplaced) for diagnostics/tests.
     */
    public static List<ItemStack> giveBack(Player player, List<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<ItemStack> leftovers = addAll(player.getInventory(), items);
        if (leftovers.isEmpty()) {
            return List.of();
        }
        List<ItemStack> dropped = new ArrayList<>();
        Location location = player.getLocation();
        World world = location == null ? null : location.getWorld();
        for (ItemStack stack : leftovers) {
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            if (world != null) {
                world.dropItemNaturally(location, stack);
                dropped.add(stack);
            } else {
                // No live world (headless test): keep track of what could not be placed.
                dropped.add(stack);
            }
        }
        return dropped;
    }
}
