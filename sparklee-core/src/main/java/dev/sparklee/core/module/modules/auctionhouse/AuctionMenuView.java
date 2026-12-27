package dev.sparklee.core.module.modules.auctionhouse;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.sparklee.core.text.Messages;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * Renders and opens the Bukkit inventories for {@link AuctionMenu}. Must run
 * on the player's entity thread; the GUI controller schedules it that way.
 * Icons come from configuration: vanilla materials or player heads with a
 * base64 texture or skull owner, without any resource pack.
 */
public final class AuctionMenuView implements MenuView {

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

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
            case BROWSE, CONFIRM_BUY, CONFIRM_CANCEL, PREVIEW -> switch (menu.screen()) {
                case CONFIRM_BUY -> "gui.confirm-buy-title";
                case CONFIRM_CANCEL -> "gui.confirm-cancel-title";
                case PREVIEW -> "gui.preview-title";
                default -> "gui.browse-title";
            };
            case MY_ITEMS -> "gui.my-items-title";
            case CLAIMS -> "gui.claims-title";
            case STATS -> "gui.stats-title";
            case HISTORY -> "gui.history-title";
            case LOGS -> "gui.logs-title";
            case ARCHIVE -> "gui.archive-title";
            case ADMIN -> "gui.admin-title";
            case CATEGORY -> "gui.category-title";
            case CURRENCY -> "gui.currency-title";
            case SORT -> "gui.sort-title";
            case MORE -> "gui.more-title";
        };
        Inventory inventory = Bukkit.createInventory(holder, menu.size(), messages.get(player, titleKey));
        holder.setInventory(inventory);

        switch (menu.screen()) {
            case BROWSE -> renderBrowse(player, menu, inventory);
            case CONFIRM_BUY, CONFIRM_CANCEL -> renderConfirm(player, menu, inventory);
            case MY_ITEMS, HISTORY -> renderListings(player, menu, inventory);
            case CLAIMS -> renderClaims(player, menu, inventory);
            case STATS -> renderStats(player, menu, inventory);
            case LOGS -> renderLogs(player, menu, inventory);
            case ARCHIVE, ADMIN -> renderArchive(player, menu, inventory);
            case CATEGORY, CURRENCY, SORT -> renderSelector(player, menu, inventory);
            case MORE -> renderMore(player, menu, inventory);
            case PREVIEW -> renderPreview(player, menu, inventory);
        }
        player.openInventory(inventory);
    }

    private void renderBrowse(Player player, AuctionMenu menu, Inventory inventory) {
        List<AuctionListing> listings = menu.listings();
        for (int slot = 0; slot < listings.size() && slot < AuctionMenu.PAGE_SIZE; slot++) {
            inventory.setItem(slot, listingIcon(player, listings.get(slot), menu.now()));
        }
        renderPaging(player, menu, inventory);
        inventory.setItem(AuctionMenu.CATEGORY_SLOT, icon(player, "categories", "BOOKSHELF",
                "gui.category-button", "category", menu.query().category()));
        inventory.setItem(AuctionMenu.SORT_SLOT, icon(player, "sort", "HOPPER",
                "gui.sort-button", "sort", menu.query().sort().key()));
        inventory.setItem(AuctionMenu.CLAIMS_SLOT, icon(player, "claims", "CHEST", "gui.claims-button"));
        InventoryIconHelper.set(inventory, AuctionMenu.CURRENCY_SLOT, icon(player, "currency", "EMERALD",
                "gui.currency-button", "currency", menu.query().currencyId().isEmpty()
                        ? plain(messages.get(player, "gui.filter-all")) : menu.query().currencyId()));
        inventory.setItem(AuctionMenu.MY_ITEMS_SLOT, icon(player, "my-items", "CHEST", "gui.my-items-button"));
        inventory.setItem(AuctionMenu.MORE_SLOT, icon(player, "filter", "COMPASS", "gui.more-button"));
    }

    private void renderPaging(Player player, AuctionMenu menu, Inventory inventory) {
        if (menu.page() > 0) {
            inventory.setItem(AuctionMenu.PREV_SLOT, icon(player, "previous", "ARROW", "gui.previous-button"));
        }
        if (menu.page() + 1 < menu.totalPages()) {
            inventory.setItem(AuctionMenu.NEXT_SLOT, icon(player, "next", "ARROW", "gui.next-button"));
        }
        inventory.setItem(AuctionMenu.PAGE_SLOT, icon(player, "page", "PAPER", "gui.page-info",
                "page", String.valueOf(menu.page() + 1),
                "total_pages", String.valueOf(menu.totalPages())));
    }

    private void renderConfirm(Player player, AuctionMenu menu, Inventory inventory) {
        AuctionListing selected = menu.selected();
        inventory.setItem(AuctionMenu.CONFIRM_ITEM_SLOT, listingIcon(player, selected, menu.now()));
        String confirmKey = menu.screen() == AuctionMenu.Screen.CONFIRM_BUY
                ? "gui.confirm-buy-button" : "gui.confirm-cancel-button";
        inventory.setItem(AuctionMenu.CONFIRM_BUTTON_SLOT, icon(player,
                menu.screen() == AuctionMenu.Screen.CONFIRM_BUY ? "confirm" : "claim-item",
                menu.screen() == AuctionMenu.Screen.CONFIRM_BUY ? "LIME_WOOL" : "LIME_WOOL", confirmKey));
        inventory.setItem(AuctionMenu.CANCEL_BUTTON_SLOT, icon(player, "cancel", "RED_WOOL", "gui.cancel-button"));
    }

    private void renderListings(Player player, AuctionMenu menu, Inventory inventory) {
        List<AuctionListing> listings = menu.listings();
        for (int slot = 0; slot < listings.size() && slot < AuctionMenu.PAGE_SIZE; slot++) {
            inventory.setItem(slot, listingIcon(player, listings.get(slot), menu.now()));
        }
        renderPaging(player, menu, inventory);
        inventory.setItem(AuctionMenu.BACK_SLOT, icon(player, "back", "ARROW", "gui.back-button"));
    }

    private void renderClaims(Player player, AuctionMenu menu, Inventory inventory) {
        int slot = 0;
        for (AuctionClaim claim : menu.claims()) {
            if (slot >= AuctionMenu.PAGE_SIZE) {
                break;
            }
            ItemStack item = decodeOrBarrier(claim.itemData());
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.displayName(messages.get(player, "gui.claim-entry",
                        "item", itemName(item), "reason", claim.reason()));
                meta.lore(List.of(messages.get(player, "gui.claim-reason-line", "reason", claim.reason())));
                item.setItemMeta(meta);
            }
            inventory.setItem(slot++, item);
        }
        for (AuctionPayout payout : menu.payouts()) {
            if (slot >= AuctionMenu.PAGE_SIZE) {
                break;
            }
            CurrencyWallet wallet = service.currencies().walletOrDefault(payout.currencyId());
            ItemStack icon = icon(player, "currency", "GOLD_INGOT", "gui.payout-entry",
                    "amount", wallet.format(payout.amount()),
                    "reason", payout.reason());
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                meta.lore(List.of(messages.get(player, "gui.payout-currency-line",
                        "currency", wallet.settings().displayName())));
                icon.setItemMeta(meta);
            }
            inventory.setItem(slot++, icon);
        }
        if (menu.claims().isEmpty() && menu.payouts().isEmpty()) {
            inventory.setItem(22, icon(player, "claims", "CHEST", "gui.claims-empty"));
        }
        renderPaging(player, menu, inventory);
        inventory.setItem(AuctionMenu.BACK_SLOT, icon(player, "back", "ARROW", "gui.back-button"));
        inventory.setItem(AuctionMenu.PAGE_ACTION_SLOT,
                icon(player, "confirm", "LIME_WOOL", "gui.claim-all-button"));
    }

    private void renderStats(Player player, AuctionMenu menu, Inventory inventory) {
        int slot = 0;
        for (AuctionStatsRow row : menu.stats()) {
            if (slot >= AuctionMenu.PAGE_SIZE) {
                break;
            }
            CurrencyWallet wallet = service.currencies().walletOrDefault(row.currencyId());
            ItemStack icon = icon(player, "stats", "PLAYER_HEAD", "gui.stats-entry",
                    "currency", wallet.settings().displayName());
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                List<Component> lore = new ArrayList<>();
                lore.add(messages.get(player, "gui.stats-listed", "count", String.valueOf(row.listed())));
                lore.add(messages.get(player, "gui.stats-sold", "count", String.valueOf(row.sold())));
                lore.add(messages.get(player, "gui.stats-bought", "count", String.valueOf(row.bought())));
                lore.add(messages.get(player, "gui.stats-cancelled", "count", String.valueOf(row.cancelled())));
                lore.add(messages.get(player, "gui.stats-expired", "count", String.valueOf(row.expired())));
                lore.add(messages.get(player, "gui.stats-earned", "amount", wallet.format(row.earned())));
                lore.add(messages.get(player, "gui.stats-spent", "amount", wallet.format(row.spent())));
                meta.lore(lore);
                icon.setItemMeta(meta);
            }
            inventory.setItem(slot++, icon);
        }
        if (menu.stats().isEmpty()) {
            inventory.setItem(22, icon(player, "stats", "PLAYER_HEAD", "gui.stats-empty"));
        }
        renderPaging(player, menu, inventory);
        inventory.setItem(AuctionMenu.BACK_SLOT, icon(player, "back", "ARROW", "gui.back-button"));
    }

    private void renderLogs(Player player, AuctionMenu menu, Inventory inventory) {
        int slot = 0;
        for (AuctionLogEntry entry : menu.logs()) {
            if (slot >= AuctionMenu.PAGE_SIZE) {
                break;
            }
            ItemStack icon = icon(player, "logs", "PAPER", "gui.log-entry",
                    "action", entry.action(), "actor", entry.actorName());
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                meta.lore(List.of(
                        messages.get(player, "gui.log-target-line",
                                "target", entry.targetId() == null ? "-" : entry.targetId()),
                        messages.get(player, "gui.log-details-line",
                                "details", entry.details() == null ? "" : entry.details()),
                        messages.get(player, "gui.log-time-line", "time", formatTime(entry.createdAt()))));
                icon.setItemMeta(meta);
            }
            inventory.setItem(slot++, icon);
        }
        if (menu.logs().isEmpty()) {
            inventory.setItem(22, icon(player, "logs", "PAPER", "gui.logs-empty"));
        }
        renderPaging(player, menu, inventory);
        inventory.setItem(AuctionMenu.BACK_SLOT, icon(player, "back", "ARROW", "gui.back-button"));
    }

    private void renderArchive(Player player, AuctionMenu menu, Inventory inventory) {
        int slot = 0;
        for (AuctionArchive archive : menu.archives()) {
            if (slot >= AuctionMenu.PAGE_SIZE) {
                break;
            }
            ItemStack icon = decodeOrBarrier(archive.itemData());
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                meta.displayName(messages.get(player, "gui.archive-entry",
                        "item", itemName(icon), "reason", archive.reason()));
                meta.lore(List.of(
                        messages.get(player, "gui.archive-owner-line", "owner", archive.ownerName()),
                        messages.get(player, "gui.archive-time-line", "time", formatTime(archive.archivedAt())),
                        messages.get(player, "gui.click-recover")));
                icon.setItemMeta(meta);
            }
            inventory.setItem(slot++, icon);
        }
        if (menu.archives().isEmpty()) {
            inventory.setItem(22, icon(player, "admin", "CHEST", "gui.archive-empty"));
        }
        renderPaging(player, menu, inventory);
        inventory.setItem(AuctionMenu.BACK_SLOT, icon(player, "back", "ARROW", "gui.back-button"));
    }

    private void renderSelector(Player player, AuctionMenu menu, Inventory inventory) {
        List<AuctionMenu.Option> options = menu.options();
        for (int slot = 0; slot < options.size() && slot < AuctionMenu.PAGE_SIZE; slot++) {
            AuctionMenu.Option option = options.get(slot);
            ItemStack icon;
            if (menu.screen() == AuctionMenu.Screen.CATEGORY) {
                CategorySettings category = service.config().categories().get(option.id());
                GuiIcon categoryIcon = category == null ? GuiIcon.material("CHEST") : category.icon();
                icon = iconFrom(player, categoryIcon, "gui.category-option", "category", option.displayName());
            } else if (menu.screen() == AuctionMenu.Screen.CURRENCY) {
                String key = service.config().guiIcons().containsKey("currency-" + option.id())
                        ? "currency-" + option.id() : "currency";
                String fallback = service.config().guiIcons().containsKey("currency-" + option.id())
                        ? "EMERALD" : "EMERALD";
                icon = icon(player, key, fallback, "gui.currency-option",
                        "currency", option.displayName(), "detail", option.detail());
            } else {
                icon = icon(player, "sort", "HOPPER", "gui.sort-option",
                        "sort", option.displayName(), "detail", option.detail());
            }
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                List<Component> lore = new ArrayList<>();
                if (!option.detail().isEmpty()) {
                    lore.add(messages.get(player, "gui.option-detail", "detail", option.detail()));
                }
                lore.add(messages.get(player, option.selected() ? "gui.option-selected" : "gui.option-click"));
                meta.lore(lore);
                icon.setItemMeta(meta);
            }
            inventory.setItem(slot, icon);
        }
        inventory.setItem(AuctionMenu.BACK_SLOT, icon(player, "back", "ARROW", "gui.back-button"));
    }

    private void renderMore(Player player, AuctionMenu menu, Inventory inventory) {
        inventory.setItem(AuctionMenu.SEARCH_CHAT_SLOT, icon(player, "search", "COMPASS", "gui.search-chat-button"));
        inventory.setItem(AuctionMenu.SEARCH_SIGN_SLOT, icon(player, "search", "OAK_SIGN", "gui.search-sign-button"));
        inventory.setItem(AuctionMenu.SEARCH_ANVIL_SLOT, icon(player, "search", "ANVIL", "gui.search-anvil-button"));
        inventory.setItem(AuctionMenu.STATS_SLOT, icon(player, "stats", "PLAYER_HEAD", "gui.stats-button"));
        inventory.setItem(AuctionMenu.HISTORY_SLOT, icon(player, "history", "WRITABLE_BOOK", "gui.history-button"));
        inventory.setItem(AuctionMenu.LOGS_SLOT, icon(player, "logs", "PAPER", "gui.logs-button"));
        inventory.setItem(AuctionMenu.ARCHIVE_SLOT, icon(player, "admin", "CHEST", "gui.archive-button"));
        inventory.setItem(AuctionMenu.ADMIN_SLOT, icon(player, "admin", "COMMAND_BLOCK", "gui.admin-button"));
        inventory.setItem(AuctionMenu.CATEGORY_MORE_SLOT, icon(player, "categories", "BOOKSHELF", "gui.category-button",
                "category", menu.query().category()));
        inventory.setItem(AuctionMenu.CURRENCY_MORE_SLOT, icon(player, "currency", "EMERALD", "gui.currency-button",
                "currency", menu.query().currencyId().isEmpty()
                        ? plain(messages.get(player, "gui.filter-all")) : menu.query().currencyId()));
        CurrencyWallet defaultWallet = service.currencies().defaultWallet();
        inventory.setItem(AuctionMenu.SELL_SLOT, icon(player, "sell", "GOLD_INGOT", "gui.sell-button",
                "currency", defaultWallet.settings().displayName()));
        inventory.setItem(AuctionMenu.MORE_BACK_SLOT, icon(player, "back", "ARROW", "gui.back-button"));
    }

    private void renderPreview(Player player, AuctionMenu menu, Inventory inventory) {
        AuctionListing listing = menu.selected();
        List<ItemStack> items = ContainerPreview.decode(listing.previewData());
        if (items.isEmpty()) {
            try {
                items = AuctionItemInfo.inspect(ItemCodec.decode(listing.itemData()), service.config()).previewItems();
            } catch (RuntimeException ignored) {
                items = List.of();
            }
        }
        for (int slot = 0; slot < items.size() && slot < AuctionMenu.PAGE_SIZE; slot++) {
            ItemStack item = items.get(slot);
            if (item != null && !item.isEmpty()) {
                inventory.setItem(slot, item.clone());
            }
        }
        if (items.isEmpty()) {
            inventory.setItem(22, icon(player, "preview", "CHEST", "gui.preview-empty"));
        }
        inventory.setItem(AuctionMenu.BACK_SLOT, icon(player, "back", "ARROW", "gui.back-button"));
    }

    private ItemStack listingIcon(Player player, AuctionListing listing, long now) {
        ItemStack item = decodeOrBarrier(listing.itemData());
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.get(player, "gui.listing-name",
                    "amount", String.valueOf(item.getAmount()), "item", itemName(item)));
            List<Component> lore = new ArrayList<>();
            lore.add(messages.get(player, "gui.price-line",
                    "price", service.format(listing.price(), listing.currencyId())));
            lore.add(messages.get(player, "gui.seller-line", "seller", listing.sellerName()));
            lore.add(messages.get(player, "gui.currency-line",
                    "currency", service.currencies().walletOrDefault(listing.currencyId()).settings().displayName()));
            lore.add(messages.get(player, "gui.category-line", "category", listing.category()));
            lore.add(messages.get(player, "gui.time-line",
                    "time", AuctionMenu.formatTimeLeft(listing.expiresAt() - now)));
            boolean own = listing.sellerId().equals(player.getUniqueId());
            if (listing.status() == ListingStatus.SOLD) {
                lore.add(messages.get(player, "gui.history-buyer-line",
                        "buyer", listing.buyerName() == null ? "-" : listing.buyerName()));
            } else {
                lore.add(messages.get(player, own ? "gui.click-cancel" : "gui.click-buy"));
            }
            if (listing.previewData() != null) {
                lore.add(messages.get(player, "gui.preview-hint"));
            }
            meta.lore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack decodeOrBarrier(String data) {
        try {
            return ItemCodec.decode(data);
        } catch (RuntimeException ex) {
            return new ItemStack(Material.BARRIER);
        }
    }

    private static String itemName(ItemStack item) {
        try {
            return item.getType() == null
                    ? "item"
                    : item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        } catch (RuntimeException ex) {
            return "item";
        }
    }

    private ItemStack icon(Player player, String iconKey, String fallbackMaterial, String nameKey, String... placeholders) {
        GuiIcon configured = service.config().guiIcon(iconKey, fallbackMaterial);
        return iconFrom(player, configured, nameKey, placeholders);
    }

    private ItemStack iconFrom(Player player, GuiIcon configured, String nameKey, String... placeholders) {
        ItemStack stack = createBase(configured);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.get(player, nameKey, placeholders));
            applyHead(meta, configured);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private ItemStack createBase(GuiIcon configured) {
        Material material = Material.matchMaterial(configured.material());
        if (material == null || material.isAir()) {
            material = Material.matchMaterial(GuiIcon.DEFAULT_MATERIAL);
        }
        if (material == null || material.isAir()) {
            material = Material.STONE;
        }
        return new ItemStack(material);
    }

    private void applyHead(ItemMeta meta, GuiIcon configured) {
        if (!(meta instanceof SkullMeta skull) || !configured.isHead()) {
            return;
        }
        if (configured.texture().isEmpty() && configured.owner().isEmpty()) {
            return;
        }
        try {
            PlayerProfile profile = configured.owner().isEmpty()
                    ? Bukkit.createProfile(UUID.randomUUID())
                    : Bukkit.createProfile(configured.owner());
            if (!configured.texture().isEmpty()) {
                profile.setProperty(new ProfileProperty("textures", configured.texture()));
            }
            skull.setPlayerProfile(profile);
        } catch (Throwable ignored) {
            // A malformed texture/owner falls back to the plain configured material.
        }
    }

    private static String plain(Component component) {
        return component == null ? "" : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                .plainText().serialize(component);
    }

    private static String formatTime(long epochMillis) {
        return TIME_FORMAT.format(Instant.ofEpochMilli(epochMillis));
    }

    /** Small helper kept separate so view code stays readable. */
    private static final class InventoryIconHelper {
        private InventoryIconHelper() {
        }

        static void set(Inventory inventory, int slot, ItemStack item) {
            inventory.setItem(slot, item);
        }
    }
}
