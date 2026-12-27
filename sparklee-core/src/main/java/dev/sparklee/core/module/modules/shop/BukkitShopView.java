package dev.sparklee.core.module.modules.shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Renders a {@link ShopMenuModel} into a real Bukkit chest inventory. */
public final class BukkitShopView implements ShopView {

    private final Supplier<ShopState> states;

    public BukkitShopView(Supplier<ShopState> states) {
        this.states = Objects.requireNonNull(states, "states");
    }

    private BukkitShopItemFactory factory(ShopState state) {
        return (BukkitShopItemFactory) state.items();
    }

    @Override
    public ShopGuiHolder open(Player player, ShopMenuModel model, ShopState state) {
        ShopGuiHolder holder = new ShopGuiHolder(model);
        net.kyori.adventure.text.Component title = model.type() == ShopGuiType.WORTH
                ? state.messages().renderTemplate(player, model.title(), "total", state.money().apply(model.grandTotal()))
                : state.messages().renderTemplate(player, model.title());
        Inventory inventory = Bukkit.createInventory(holder, model.size(), title);
        holder.setInventory(inventory);
        ShopConfig config = state.config();
        if (model.type() == ShopGuiType.SELL) {
            renderSell(player, model, state, inventory, config);
        } else {
            for (ShopMenuModel.Entry entry : model.entries()) {
                ItemStack icon = renderEntry(player, model, entry, state, config);
                if (icon != null) {
                    inventory.setItem(entry.slot(), icon);
                }
            }
        }
        player.openInventory(inventory);
        return holder;
    }

    private void renderSell(Player player, ShopMenuModel model, ShopState state, Inventory inventory,
            ShopConfig config) {
        ShopConfig.SellConfig sell = config.sell();
        for (int slot = model.storageSlots(); slot < model.size(); slot++) {
            if (slot == model.confirmSlot()) {
                inventory.setItem(slot, factory(state).icon(sell.confirmIcon(), player,
                        "sellgui.confirm-name", "sellgui.confirm-lore"));
            } else if (slot == model.cancelSlot()) {
                inventory.setItem(slot, factory(state).icon(sell.cancelIcon(), player,
                        "sellgui.cancel-name", "sellgui.cancel-lore"));
            } else {
                inventory.setItem(slot, factory(state).icon(sell.filler(), player, "menu.filler-name", null));
            }
        }
    }

    private ItemStack renderEntry(Player player, ShopMenuModel model, ShopMenuModel.Entry entry,
            ShopState state, ShopConfig config) {
        return switch (entry.kind()) {
            case FILLER -> filler(player, model, state, config, entry.slot());
            case SHOP -> shopIcon(player, entry, state);
            case ITEM -> shopItem(player, entry, state);
            case WORTH_ITEM -> worthItem(player, entry, state);
            case PREVIOUS -> factory(state).icon(navIcon(model, state, ShopMenuModel.Kind.PREVIOUS), player,
                    "menu.previous-page-name", "menu.previous-page-lore",
                    "page", String.valueOf(model.page()), "pages", String.valueOf(model.pages()));
            case NEXT -> factory(state).icon(navIcon(model, state, ShopMenuModel.Kind.NEXT), player,
                    "menu.next-page-name", "menu.next-page-lore",
                    "page", String.valueOf(model.page() + 2), "pages", String.valueOf(model.pages()));
            case BACK -> factory(state).icon(config.mainMenu().back(), player,
                    "menu.back-name", "menu.back-lore");
            case CLOSE -> factory(state).icon(config.mainMenu().close(), player,
                    "menu.close-name", "menu.close-lore");
            case PRESET -> factory(state).icon(config.amountMenu().presetIcon(), player,
                    "amount.preset-name", "amount.preset-lore",
                    "amount", String.valueOf(entry.value()));
            case PLUS -> factory(state).icon(config.amountMenu().plusIcon(), player,
                    "amount.plus-name", "amount.plus-lore", "amount", String.valueOf(entry.value()));
            case MINUS -> factory(state).icon(config.amountMenu().minusIcon(), player,
                    "amount.minus-name", "amount.minus-lore", "amount", String.valueOf(entry.value()));
            case CONFIRM -> confirmIcon(player, model, state, config);
            case CANCEL -> factory(state).icon(config.amountMenu().cancelIcon(), player,
                    "amount.cancel-name", "amount.cancel-lore");
            case DISPLAY -> amountDisplay(player, entry, state, model);
        };
    }

    private ShopIcon navIcon(ShopMenuModel model, ShopState state, ShopMenuModel.Kind kind) {
        return switch (model.type()) {
            case MAIN -> kind == ShopMenuModel.Kind.PREVIOUS
                    ? state.config().mainMenu().previousPage() : state.config().mainMenu().nextPage();
            default -> ShopIcon.of(Material.ARROW);
        };
    }

    private ItemStack filler(Player player, ShopMenuModel model, ShopState state, ShopConfig config, int slot) {
        ShopIcon filler;
        if (model.type() == ShopGuiType.MAIN) {
            filler = config.mainMenu().filler();
        } else if (model.type() == ShopGuiType.WORTH) {
            filler = config.worth().filler();
        } else if (model.type() == ShopGuiType.AMOUNT) {
            filler = config.amountMenu().filler();
        } else {
            ShopDefinition shop = state.registry().find(model.shopId()).orElse(null);
            filler = shop == null ? ShopIcon.of(Material.GRAY_STAINED_GLASS_PANE) : shop.filler();
        }
        return factory(state).icon(filler, player, "menu.filler-name", null);
    }

    private ItemStack shopIcon(Player player, ShopMenuModel.Entry entry, ShopState state) {
        ShopDefinition shop = state.registry().find(entry.shopId()).orElse(null);
        if (shop == null) {
            return new ItemStack(Material.BARRIER);
        }
        return factory(state).icon(shop.icon(), player, "menu.shop-entry-name", "menu.shop-entry-lore",
                "shop", shop.id(), "items", String.valueOf(shop.items().size()));
    }

    private ItemStack shopItem(Player player, ShopMenuModel.Entry entry, ShopState state) {
        ShopItem item = state.registry().findItem(entry.shopId(), entry.itemId()).orElse(null);
        if (item == null) {
            return new ItemStack(Material.BARRIER);
        }
        String[] placeholders = pricePlaceholders(item, state);
        ItemStack base = factory(state).create(item.display(), player, placeholders);
        if (item.display().lore().isEmpty()) {
            List<String> fallbackKeys = new ArrayList<>();
            if (item.hasBuy()) {
                fallbackKeys.add("item.lore-buy");
            }
            if (item.hasSell()) {
                fallbackKeys.add("item.lore-sell");
            }
            fallbackKeys.add("item.lore-amount");
            List<String> lore = new ArrayList<>();
            for (String key : fallbackKeys) {
                String raw = state.messages().raw(key);
                if (raw != null) {
                    lore.add(raw);
                }
            }
            return factory(state).decorate(base, player, null, lore, placeholders);
        }
        return base;
    }

    private ItemStack worthItem(Player player, ShopMenuModel.Entry entry, ShopState state) {
        ShopItem item = state.registry().findItem(entry.shopId(), entry.itemId()).orElse(null);
        if (item == null) {
            return new ItemStack(Material.BARRIER);
        }
        String[] placeholders = pricePlaceholders(item, state);
        ItemStack base = factory(state).create(item.display(), player, placeholders);
        List<String> lore = new ArrayList<>();
        String raw = state.messages().raw("worth.entry-lore");
        if (raw != null) {
            lore.add(raw.replace("<amount>", String.valueOf(entry.value()))
                    .replace("<value>", state.money().apply(entry.money()))
                    .replace("%amount%", String.valueOf(entry.value()))
                    .replace("%value%", state.money().apply(entry.money())));
        }
        return factory(state).decorate(base, player, null, lore, placeholders);
    }

    private ItemStack amountDisplay(Player player, ShopMenuModel.Entry entry, ShopState state,
            ShopMenuModel model) {
        ShopItem item = state.registry().findItem(entry.shopId(), entry.itemId()).orElse(null);
        if (item == null) {
            return new ItemStack(Material.BARRIER);
        }
        ItemStack base = factory(state).create(item.product(), player, pricePlaceholders(item, state));
        String[] placeholders = new String[] {
                "shop", entry.shopId(), "item", item.id(),
                "bundles", String.valueOf(model.bundles()),
                "amount", String.valueOf((long) item.bundleSize() * model.bundles()),
                "total_buy", state.money().apply(model.buyTotal()),
                "total_sell", state.money().apply(model.sellTotal()),
                "buy", state.money().apply(model.buyTotal()),
                "sell", state.money().apply(model.sellTotal())
        };
        List<String> lore = new ArrayList<>();
        String rawLore = state.messages().raw("amount.display-lore");
        if (rawLore != null) {
            lore.add(rawLore);
        }
        return factory(state).decorate(base, player, state.messages().raw("amount.display-name"), lore, placeholders);
    }

    private ItemStack confirmIcon(Player player, ShopMenuModel model, ShopState state, ShopConfig config) {
        String[] placeholders = new String[] {
                "shop", model.shopId(), "item", model.itemId(),
                "bundles", String.valueOf(model.bundles()),
                "buy", state.money().apply(model.buyTotal()),
                "sell", state.money().apply(model.sellTotal()),
                "total_buy", state.money().apply(model.buyTotal()),
                "total_sell", state.money().apply(model.sellTotal())
        };
        if (model.type() == ShopGuiType.SELL) {
            return factory(state).icon(config.sell().confirmIcon(), player,
                    "sellgui.confirm-name", "sellgui.confirm-lore");
        }
        return factory(state).icon(config.amountMenu().confirmIcon(), player,
                "amount.confirm-name", "amount.confirm-lore", placeholders);
    }

    private static String[] pricePlaceholders(ShopItem item, ShopState state) {
        return new String[] {
                "shop", state.registry().shops().stream()
                        .filter(s -> s.items().contains(item)).map(ShopDefinition::id).findFirst().orElse(""),
                "item", item.id(),
                "amount", String.valueOf(item.bundleSize()),
                "buy", item.hasBuy() ? state.money().apply(item.buyPrice()) : "-",
                "sell", item.hasSell() ? state.money().apply(item.sellPrice()) : "-"
        };
    }
}
