package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Renders and opens the Bukkit inventories for {@link AuctionMenu}. Must run
 * on the player's entity thread; the GUI controller schedules it that way.
 */
public final class AuctionMenuView implements MenuView {

    private final Messages messages;
    private final AuctionService service;

    public AuctionMenuView(Messages messages, AuctionService service) {
        this.messages = messages;
        this.service = service;
    }

    @Override
    public void open(Player player, AuctionMenu menu) {
        AuctionMenuHolder holder = new AuctionMenuHolder(menu);
        String titleKey = switch (menu.screen()) {
            case BROWSE -> "gui.browse-title";
            case CONFIRM_BUY -> "gui.confirm-buy-title";
            case CONFIRM_CANCEL -> "gui.confirm-cancel-title";
        };
        Inventory inventory = Bukkit.createInventory(holder, menu.size(), messages.get(player, titleKey));
        holder.setInventory(inventory);

        if (menu.screen() == AuctionMenu.Screen.BROWSE) {
            renderBrowse(player, menu, inventory);
        } else {
            renderConfirm(player, menu, inventory);
        }
        player.openInventory(inventory);
    }

    private void renderBrowse(Player player, AuctionMenu menu, Inventory inventory) {
        List<AuctionListing> listings = menu.listings();
        for (int slot = 0; slot < listings.size() && slot < AuctionMenu.PAGE_SIZE; slot++) {
            inventory.setItem(slot, listingIcon(player, listings.get(slot), menu.now()));
        }
        if (menu.page() > 0) {
            inventory.setItem(AuctionMenu.PREV_SLOT, icon(Material.ARROW, player, "gui.previous-button"));
        }
        if (menu.page() + 1 < menu.totalPages()) {
            inventory.setItem(AuctionMenu.NEXT_SLOT, icon(Material.ARROW, player, "gui.next-button"));
        }
        inventory.setItem(AuctionMenu.CLAIMS_SLOT, icon(Material.CHEST, player, "gui.claims-button"));
        inventory.setItem(AuctionMenu.PAGE_SLOT, icon(Material.PAPER, player, "gui.page-info",
                "page", String.valueOf(menu.page() + 1),
                "total_pages", String.valueOf(menu.totalPages())));
    }

    private void renderConfirm(Player player, AuctionMenu menu, Inventory inventory) {
        AuctionListing selected = menu.selected();
        inventory.setItem(AuctionMenu.CONFIRM_ITEM_SLOT, listingIcon(player, selected, menu.now()));
        String confirmKey = menu.screen() == AuctionMenu.Screen.CONFIRM_BUY
                ? "gui.confirm-buy-button" : "gui.confirm-cancel-button";
        inventory.setItem(AuctionMenu.CONFIRM_BUTTON_SLOT, icon(Material.LIME_WOOL, player, confirmKey));
        inventory.setItem(AuctionMenu.CANCEL_BUTTON_SLOT, icon(Material.RED_WOOL, player, "gui.cancel-button"));
    }

    private ItemStack listingIcon(Player player, AuctionListing listing, long now) {
        ItemStack item;
        try {
            item = ItemCodec.decode(listing.itemData());
        } catch (RuntimeException ex) {
            item = new ItemStack(Material.BARRIER);
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String itemName = item.getType() == null
                    ? "item"
                    : item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
            meta.displayName(messages.get(player, "gui.listing-name",
                    "amount", String.valueOf(item.getAmount()), "item", itemName));
            List<Component> lore = new ArrayList<>();
            lore.add(messages.get(player, "gui.price-line", "price", service.format(listing.price())));
            lore.add(messages.get(player, "gui.seller-line", "seller", listing.sellerName()));
            lore.add(messages.get(player, "gui.time-line",
                    "time", AuctionMenu.formatTimeLeft(listing.expiresAt() - now)));
            lore.add(messages.get(player, listing.sellerId().equals(player.getUniqueId())
                    ? "gui.click-cancel" : "gui.click-buy"));
            meta.lore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack icon(Material material, Player player, String nameKey, String... placeholders) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.get(player, nameKey, placeholders));
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
