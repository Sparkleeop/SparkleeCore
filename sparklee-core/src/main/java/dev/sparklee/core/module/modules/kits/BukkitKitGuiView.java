package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Bukkit implementation of {@link KitGuiView}: configurable kit menus,
 * read-only preview chests and the admin edit GUI. All methods must run on the
 * player's entity thread.
 */
public final class BukkitKitGuiView implements KitGuiView {

    private final Messages messages;

    public BukkitKitGuiView(Messages messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public void open(Player player, KitGuiSession session) {
        KitGuiHolder holder = new KitGuiHolder(session);
        Inventory inventory = Bukkit.createInventory(holder, session.size(), session.title());
        holder.setInventory(inventory);
        for (KitGuiSession.Slot slot : session.slots()) {
            if (slot.slot() >= 0 && slot.slot() < inventory.getSize()) {
                inventory.setItem(slot.slot(), item(slot.material(), slot.name(), slot.lore()));
            }
        }
        player.openInventory(inventory);
    }

    @Override
    public void openPreview(Player player, KitDefinition kit, List<ItemStack> items) {
        int rows = Math.max(1, Math.min(6, (items.size() + 8) / 9));
        int size = rows * 9;
        if (size < 9) {
            size = 9;
        }
        KitPreviewHolder holder = new KitPreviewHolder(kit.id());
        Inventory inventory = Bukkit.createInventory(holder, size,
                messages.get(player, "preview.title", "kit", KitsReplies.plainName(kit.name())));
        holder.setInventory(inventory);
        for (int i = 0; i < items.size() && i < size; i++) {
            ItemStack stack = items.get(i);
            if (stack != null && !stack.isEmpty()) {
                inventory.setItem(i, stack.clone());
            }
        }
        player.openInventory(inventory);
    }

    @Override
    public void openEditor(Player player, KitEditSession session) {
        KitEditHolder holder = new KitEditHolder(session);
        Inventory inventory = Bukkit.createInventory(holder, session.size(), session.title());
        holder.setInventory(inventory);
        for (KitEditSession.Slot slot : session.slots()) {
            inventory.setItem(slot.slot(), item(slot.material(), slot.name(), slot.lore()));
        }
        player.openInventory(inventory);
    }

    static ItemStack item(org.bukkit.Material material, net.kyori.adventure.text.Component name,
            List<net.kyori.adventure.text.Component> lore) {
        ItemStack stack = new ItemStack(material == null ? org.bukkit.Material.STONE : material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (name != null) {
                meta.displayName(name);
            }
            if (lore != null && !lore.isEmpty()) {
                meta.lore(lore);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    @SuppressWarnings("unused")
    private static List<ItemStack> copy(List<ItemStack> items) {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack stack : items) {
            if (stack != null) {
                out.add(stack.clone());
            }
        }
        return out;
    }
}
