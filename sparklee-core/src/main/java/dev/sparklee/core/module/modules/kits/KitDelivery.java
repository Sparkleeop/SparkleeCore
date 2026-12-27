package dev.sparklee.core.module.modules.kits;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * Plans and applies kit deliveries on the player's entity thread: optional
 * automatic armor/offhand equipping, whole-kit inventory space checks and the
 * configurable drop-on-full behavior with snapshot rollback so items are never
 * lost or duplicated.
 */
final class KitDelivery {

    static final int BOOTS_SLOT = 36;
    static final int LEGGINGS_SLOT = 37;
    static final int CHEST_SLOT = 38;
    static final int HELMET_SLOT = 39;
    static final int OFFHAND_SLOT = 40;
    private static final int[] EQUIPMENT_SLOTS = {BOOTS_SLOT, LEGGINGS_SLOT, CHEST_SLOT, HELMET_SLOT, OFFHAND_SLOT};

    record Equip(int slot, ItemStack stack) {
    }

    record Plan(List<Equip> equips, List<ItemStack> remaining, boolean dropOnFull) {
    }

    private KitDelivery() {
    }

    /**
     * Builds the delivery plan: armor/offhand pieces that fit empty equipment
     * slots are equipped, the rest of the kit goes to inventory (or is dropped
     * when the inventory is full and drop-on-full is enabled).
     */
    static Plan plan(PlayerInventory inventory, KitDefinition kit, List<ItemStack> items, boolean globalDropOnFull) {
        boolean dropOnFull = kit.effectiveDropOnFull(globalDropOnFull);
        List<Equip> equips = new ArrayList<>();
        List<ItemStack> remaining = new ArrayList<>();
        boolean[] reserved = new boolean[EQUIPMENT_SLOTS.length];
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            KitItem definition = i < kit.items().size() ? kit.items().get(i) : null;
            int equipSlot = -1;
            if (definition != null) {
                if (kit.autoOffhand() && definition.offhand()) {
                    equipSlot = OFFHAND_SLOT;
                } else if (kit.autoArmor()) {
                    equipSlot = armorSlot(definition.material());
                }
            }
            if (equipSlot >= 0 && isFree(inventory, equipSlot, reserved)) {
                reserved[equipSlot - BOOTS_SLOT] = true;
                equips.add(new Equip(equipSlot, stack.clone()));
            } else {
                remaining.add(stack.clone());
            }
        }
        return new Plan(List.copyOf(equips), List.copyOf(remaining), dropOnFull);
    }

    static boolean canDeliver(PlayerInventory inventory, Plan plan) {
        if (plan.remaining().isEmpty()) {
            return true;
        }
        if (plan.dropOnFull()) {
            return true;
        }
        return KitInventoryUtil.canFitAll((Inventory) inventory, plan.remaining());
    }

    /**
     * Applies a plan atomically. On any failure the player's inventory (storage
     * and equipment) is restored and already-dropped items are removed, so a
     * failed delivery never loses or duplicates items.
     */
    static boolean apply(Player player, PlayerInventory inventory, Plan plan) {
        if (player == null || inventory == null || plan == null) {
            return false;
        }
        for (Equip equip : plan.equips()) {
            if (!isEmpty(inventory.getItem(equip.slot()))) {
                return false;
            }
        }
        ItemStack[] storageBefore = cloneAll(inventory.getStorageContents());
        ItemStack[] equipmentBefore = new ItemStack[EQUIPMENT_SLOTS.length];
        for (int i = 0; i < EQUIPMENT_SLOTS.length; i++) {
            ItemStack current = inventory.getItem(EQUIPMENT_SLOTS[i]);
            equipmentBefore[i] = current == null ? null : current.clone();
        }
        List<Item> dropped = new ArrayList<>();
        try {
            for (Equip equip : plan.equips()) {
                inventory.setItem(equip.slot(), equip.stack().clone());
            }
            if (!plan.remaining().isEmpty()) {
                if (KitInventoryUtil.canFitAll(inventory, plan.remaining())) {
                    if (!KitInventoryUtil.grantAll(inventory, plan.remaining())) {
                        restore(inventory, storageBefore, equipmentBefore, dropped);
                        return false;
                    }
                } else if (plan.dropOnFull()) {
                    if (!addAndDrop(player, inventory, plan.remaining(), dropped)) {
                        restore(inventory, storageBefore, equipmentBefore, dropped);
                        return false;
                    }
                } else {
                    restore(inventory, storageBefore, equipmentBefore, dropped);
                    return false;
                }
            }
            return true;
        } catch (Throwable ex) {
            restore(inventory, storageBefore, equipmentBefore, dropped);
            return false;
        }
    }

    private static boolean addAndDrop(
            Player player, PlayerInventory inventory, List<ItemStack> remaining, List<Item> dropped) {
        ItemStack[] toAdd = new ItemStack[remaining.size()];
        for (int i = 0; i < remaining.size(); i++) {
            toAdd[i] = remaining.get(i).clone();
        }
        Map<Integer, ItemStack> leftover = inventory.addItem(toAdd);
        if (leftover == null || leftover.isEmpty()) {
            return true;
        }
        Location location = player.getLocation();
        World world = player.getWorld();
        if (location == null || world == null) {
            return false;
        }
        for (ItemStack stack : leftover.values()) {
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            Item entity = world.dropItemNaturally(location.clone(), stack.clone());
            if (entity == null) {
                return false;
            }
            dropped.add(entity);
        }
        return true;
    }

    private static void restore(
            PlayerInventory inventory, ItemStack[] storageBefore, ItemStack[] equipmentBefore, List<Item> dropped) {
        for (Item item : dropped) {
            try {
                item.remove();
            } catch (Throwable ignored) {
                // Best effort cleanup of a partially dropped stack.
            }
        }
        for (int slot = 0; slot < storageBefore.length; slot++) {
            inventory.setItem(slot, storageBefore[slot] == null ? null : storageBefore[slot].clone());
        }
        for (int i = 0; i < EQUIPMENT_SLOTS.length; i++) {
            inventory.setItem(EQUIPMENT_SLOTS[i],
                    equipmentBefore[i] == null ? null : equipmentBefore[i].clone());
        }
    }

    private static boolean isFree(PlayerInventory inventory, int slot, boolean[] reserved) {
        if (reserved[slot - BOOTS_SLOT]) {
            return false;
        }
        return isEmpty(inventory.getItem(slot));
    }

    private static boolean isEmpty(ItemStack stack) {
        return stack == null || stack.isEmpty();
    }

    private static ItemStack[] cloneAll(ItemStack[] source) {
        if (source == null) {
            return new ItemStack[0];
        }
        ItemStack[] out = new ItemStack[source.length];
        for (int i = 0; i < source.length; i++) {
            out[i] = source[i] == null ? null : source[i].clone();
        }
        return out;
    }

    /** Equipment slot for an armor piece, or -1 when the material is not armor. */
    static int armorSlot(org.bukkit.Material material) {
        if (material == null) {
            return -1;
        }
        String name = material.name().toUpperCase(Locale.ROOT);
        if (name.endsWith("_HELMET") || name.equals("TURTLE_HELMET")) {
            return HELMET_SLOT;
        }
        if (name.endsWith("_CHESTPLATE") || name.equals("ELYTRA")) {
            return CHEST_SLOT;
        }
        if (name.endsWith("_LEGGINGS")) {
            return LEGGINGS_SLOT;
        }
        if (name.endsWith("_BOOTS")) {
            return BOOTS_SLOT;
        }
        return -1;
    }
}
