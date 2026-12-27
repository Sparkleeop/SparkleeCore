package dev.sparklee.core.module.modules.shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of one shop screen. Entries are placed by slot; the view
 * renders them, and controllers route clicks from the same model.
 */
public record ShopMenuModel(
        ShopGuiType type,
        String title,
        int size,
        List<Entry> entries,
        int page,
        int pages,
        String shopId,
        String itemId,
        int bundles,
        boolean canBuy,
        boolean canSell,
        double buyTotal,
        double sellTotal,
        int confirmSlot,
        int cancelSlot,
        int storageSlots,
        double grandTotal) {

    public enum Kind {
        FILLER,
        SHOP,
        ITEM,
        PREVIOUS,
        NEXT,
        BACK,
        CLOSE,
        PRESET,
        PLUS,
        MINUS,
        CONFIRM,
        CANCEL,
        DISPLAY,
        WORTH_ITEM
    }

    /**
     * @param kind   what the slot represents
     * @param slot   chest slot
     * @param shopId shop id for SHOP/ITEM/WORTH_ITEM entries
     * @param itemId item id for ITEM/WORTH_ITEM entries
     * @param value  preset bundle count or plus/minus target
     * @param money  total money value for WORTH_ITEM entries
     */
    public record Entry(Kind kind, int slot, String shopId, String itemId, int value, double money) {
        public Entry {
            Objects.requireNonNull(kind, "kind");
        }
    }

    public ShopMenuModel {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(title, "title");
        entries = entries == null ? List.of() : List.copyOf(entries);
        shopId = shopId == null ? "" : shopId;
        itemId = itemId == null ? "" : itemId;
    }

    public Entry entryAt(int slot) {
        for (Entry entry : entries) {
            if (entry.slot() == slot) {
                return entry;
            }
        }
        return null;
    }

    // ---- builders ----------------------------------------------------------

    public static ShopMenuModel main(ShopConfig config, ShopRegistry registry, int requestedPage) {
        ShopConfig.MainMenuConfig menu = config.mainMenu();
        MenuLayout layout = menu.layout();
        List<ShopDefinition> shops = registry.shops();
        List<Integer> itemSlots = layout.slots(MenuLayout.ITEM);
        int capacity = Math.max(1, itemSlots.size());
        int pages = Math.max(1, (shops.size() + capacity - 1) / capacity);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        List<Entry> entries = new ArrayList<>();
        int shopIndex = 0;
        for (int slot = 0; slot < menu.size(); slot++) {
            char token = layout.rows().get(slot / 9).charAt(slot % 9);
            Entry entry;
            switch (token) {
                case MenuLayout.PREVIOUS -> entry = page > 0
                        ? new Entry(Kind.PREVIOUS, slot, "", "", page - 1, 0) : filler(slot);
                case MenuLayout.NEXT -> entry = page < pages - 1
                        ? new Entry(Kind.NEXT, slot, "", "", page + 1, 0) : filler(slot);
                case MenuLayout.BACK -> entry = new Entry(Kind.CLOSE, slot, "", "", 0, 0);
                case MenuLayout.CLOSE -> entry = new Entry(Kind.CLOSE, slot, "", "", 0, 0);
                case MenuLayout.ITEM -> {
                    int capacityIndex = itemSlots.indexOf(slot);
                    int index = page * capacity + capacityIndex;
                    entry = index < shops.size()
                            ? new Entry(Kind.SHOP, slot, shops.get(index).id(), "", 0, 0) : filler(slot);
                }
                default -> entry = filler(slot);
            }
            entries.add(entry);
        }
        return new ShopMenuModel(ShopGuiType.MAIN, menu.title(), menu.size(), entries, page, pages,
                "", "", 0, false, false, 0, 0, 0, 0, 0, 0);
    }

    public static ShopMenuModel shop(ShopConfig config, ShopDefinition shop, int requestedPage) {
        MenuLayout layout = shop.layout();
        int pages = shop.pages();
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        List<Entry> entries = new ArrayList<>();
        for (int slot = 0; slot < shop.size(); slot++) {
            char token = layout.rows().get(slot / 9).charAt(slot % 9);
            Entry entry;
            switch (token) {
                case MenuLayout.PREVIOUS -> entry = page > 0
                        ? new Entry(Kind.PREVIOUS, slot, shop.id(), "", page - 1, 0) : filler(slot);
                case MenuLayout.NEXT -> entry = page < pages - 1
                        ? new Entry(Kind.NEXT, slot, shop.id(), "", page + 1, 0) : filler(slot);
                case MenuLayout.BACK -> entry = new Entry(Kind.BACK, slot, shop.id(), "", 0, 0);
                case MenuLayout.CLOSE -> entry = new Entry(Kind.CLOSE, slot, shop.id(), "", 0, 0);
                case MenuLayout.ITEM -> {
                    ShopItem found = null;
                    for (ShopItem item : shop.itemsOnPage(page)) {
                        if (item.slot() == slot) {
                            found = item;
                            break;
                        }
                    }
                    entry = found != null
                            ? new Entry(Kind.ITEM, slot, shop.id(), found.id(), 0, 0) : filler(slot);
                }
                default -> entry = filler(slot);
            }
            entries.add(entry);
        }
        return new ShopMenuModel(ShopGuiType.SHOP, shop.title(), shop.size(), entries, page, pages,
                shop.id(), "", 0, false, false, 0, 0, 0, 0, 0, 0);
    }

    public static ShopMenuModel amount(ShopConfig config, String shopId, String itemId, int bundles,
            boolean canBuy, boolean canSell, double buyTotal, double sellTotal) {
        ShopConfig.AmountMenuConfig menu = config.amountMenu();
        int chosen = Math.max(1, bundles);
        List<Entry> entries = new ArrayList<>();
        List<Integer> used = new ArrayList<>(List.of(menu.displaySlot(), menu.confirmSlot(), menu.cancelSlot(),
                menu.plusSlot(), menu.minusSlot()));
        used.addAll(menu.presets().keySet());
        for (int slot = 0; slot < menu.size(); slot++) {
            if (slot == menu.displaySlot()) {
                entries.add(new Entry(Kind.DISPLAY, slot, shopId, itemId, chosen, 0));
            } else if (slot == menu.confirmSlot()) {
                entries.add(new Entry(Kind.CONFIRM, slot, shopId, itemId, chosen, 0));
            } else if (slot == menu.cancelSlot()) {
                entries.add(new Entry(Kind.CANCEL, slot, shopId, itemId, chosen, 0));
            } else if (slot == menu.plusSlot()) {
                entries.add(new Entry(Kind.PLUS, slot, shopId, itemId, chosen + 1, 0));
            } else if (slot == menu.minusSlot()) {
                entries.add(new Entry(Kind.MINUS, slot, shopId, itemId, Math.max(1, chosen - 1), 0));
            } else if (menu.presets().containsKey(slot)) {
                entries.add(new Entry(Kind.PRESET, slot, shopId, itemId, menu.presets().get(slot), 0));
            } else {
                entries.add(filler(slot));
            }
        }
        return new ShopMenuModel(ShopGuiType.AMOUNT, menu.title(), menu.size(), entries,
                Math.max(0, Math.min(1, chosen)), 1, shopId, itemId, chosen, canBuy, canSell,
                buyTotal, sellTotal, menu.confirmSlot(), menu.cancelSlot(), 0, 0);
    }

    public static ShopMenuModel sell(ShopConfig.SellConfig sell) {
        int size = sell.size();
        int cancelSlot = (sell.rows() - 1) * 9;
        List<Entry> entries = new ArrayList<>();
        for (int slot = sell.storageSlotCount(); slot < size; slot++) {
            if (slot == sell.confirmSlot()) {
                entries.add(new Entry(Kind.CONFIRM, slot, "", "", 0, 0));
            } else if (slot == cancelSlot) {
                entries.add(new Entry(Kind.CANCEL, slot, "", "", 0, 0));
            } else {
                entries.add(filler(slot));
            }
        }
        return new ShopMenuModel(ShopGuiType.SELL, sell.title(), size, entries, 0, 1,
                "", "", 0, false, false, 0, 0, sell.confirmSlot(), cancelSlot, sell.storageSlotCount(), 0);
    }

    public static ShopMenuModel worth(ShopConfig.WorthConfig worth, List<Entry> itemEntries, int requestedPage,
            double grandTotal) {
        int capacity = Math.max(1, worth.layout().slots(MenuLayout.ITEM).size());
        int pages = Math.max(1, (itemEntries.size() + capacity - 1) / capacity);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        List<Integer> itemSlots = worth.layout().slots(MenuLayout.ITEM);
        List<Entry> entries = new ArrayList<>();
        int nextItem = page * capacity;
        for (int slot = 0; slot < worth.size(); slot++) {
            char token = worth.layout().rows().get(slot / 9).charAt(slot % 9);
            Entry entry;
            switch (token) {
                case MenuLayout.PREVIOUS -> entry = page > 0
                        ? new Entry(Kind.PREVIOUS, slot, "", "", page - 1, 0) : filler(slot);
                case MenuLayout.NEXT -> entry = page < pages - 1
                        ? new Entry(Kind.NEXT, slot, "", "", page + 1, 0) : filler(slot);
                case MenuLayout.BACK, MenuLayout.CLOSE -> entry = new Entry(Kind.CLOSE, slot, "", "", 0, 0);
                case MenuLayout.ITEM -> {
                    int capacityIndex = itemSlots.indexOf(slot);
                    int index = nextItem + capacityIndex;
                    if (index < itemEntries.size()) {
                        Entry source = itemEntries.get(index);
                        entry = new Entry(Kind.WORTH_ITEM, slot, source.shopId(), source.itemId(),
                                source.value(), source.money());
                    } else {
                        entry = filler(slot);
                    }
                }
                default -> entry = filler(slot);
            }
            entries.add(entry);
        }
        return new ShopMenuModel(ShopGuiType.WORTH, worth.title(), worth.size(), entries, page, pages,
                "", "", 0, false, false, 0, 0, 0, 0, 0, grandTotal);
    }

    private static Entry filler(int slot) {
        return new Entry(Kind.FILLER, slot, "", "", 0, 0);
    }
}
