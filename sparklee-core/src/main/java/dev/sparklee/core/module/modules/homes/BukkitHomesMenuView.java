package dev.sparklee.core.module.modules.homes;

import dev.sparklee.core.text.Messages;
import java.util.List;
import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Renders and opens the Bukkit chest inventory for {@link HomesMenu}. Must run
 * on the player's entity thread; the GUI controller schedules it that way.
 */
public final class BukkitHomesMenuView implements HomesMenuView {

    private final HomesConfig config;
    private final Messages messages;

    public BukkitHomesMenuView(HomesConfig config, Messages messages) {
        this.config = Objects.requireNonNull(config, "config");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public HomesMenuHolder open(Player player, HomesMenu menu) {
        HomesMenuHolder holder = new HomesMenuHolder(menu);
        Inventory inventory = Bukkit.createInventory(holder, HomesMenu.SIZE,
                messages.renderTemplate(player, config.menu().title()));
        holder.setInventory(inventory);
        for (HomesMenu.Entry entry : menu.entries()) {
            inventory.setItem(entry.slot(), icon(player, menu, entry));
        }
        player.openInventory(inventory);
        return holder;
    }

    private ItemStack icon(Player player, HomesMenu menu, HomesMenu.Entry entry) {
        ItemStack stack = new ItemStack(HomesMenuIcons.material(config, entry.kind()));
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        String[] placeholders = placeholders(menu, entry);
        meta.displayName(messages.get(player, HomesMenuIcons.nameKey(entry.kind()), placeholders));
        String loreKey = HomesMenuIcons.loreKey(entry.kind());
        if (loreKey != null) {
            meta.lore(List.of(messages.get(player, loreKey, placeholders)));
        }
        stack.setItemMeta(meta);
        return stack;
    }

    /** Plain-text values for the entry's message placeholders. */
    private static String[] placeholders(HomesMenu menu, HomesMenu.Entry entry) {
        return switch (entry.kind()) {
            case PRIMARY_HOME, HOME -> new String[] {"home", entry.home().name()};
            // Page numbers are shown 1-based; the model keeps pages 0-based.
            case PREVIOUS_PAGE -> new String[] {
                "page", String.valueOf(menu.page()),
                "pages", String.valueOf(menu.pages())
            };
            case NEXT_PAGE -> new String[] {
                "page", String.valueOf(menu.page() + 2),
                "pages", String.valueOf(menu.pages())
            };
            default -> new String[0];
        };
    }
}
