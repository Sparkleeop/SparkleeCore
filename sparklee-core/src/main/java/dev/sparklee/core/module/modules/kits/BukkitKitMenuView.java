package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.Messages;
import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Renders and opens the Bukkit chest inventory for {@link KitMenu}. Must run
 * on the player's entity thread; the GUI controller schedules it that way.
 */
public final class BukkitKitMenuView implements KitMenuView {

    private final Messages messages;

    public BukkitKitMenuView(Messages messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public void open(Player player, KitMenu menu) {
        KitMenuHolder holder = new KitMenuHolder(menu);
        Inventory inventory = Bukkit.createInventory(holder, menu.size(), messages.get(player, "gui.title"));
        holder.setInventory(inventory);
        for (KitMenu.Entry entry : menu.entries()) {
            inventory.setItem(entry.slot(), icon(player, entry));
        }
        player.openInventory(inventory);
    }

    private ItemStack icon(Player player, KitMenu.Entry entry) {
        ItemStack stack = new ItemStack(entry.kit().icon().material());
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(KitMenuIcons.displayName(messages, player, entry));
            meta.lore(KitMenuIcons.lore(messages, player, entry));
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
