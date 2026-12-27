package dev.sparklee.core.module.modules.shop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Immutable set of loaded shops, looked up by id and kept in menu order. */
public final class ShopRegistry {

    private final List<ShopDefinition> shops;
    private final Map<String, ShopDefinition> byId;
    private final int itemCount;

    public ShopRegistry(List<ShopDefinition> shops) {
        Map<String, ShopDefinition> map = new LinkedHashMap<>();
        List<ShopDefinition> list = new ArrayList<>(shops);
        list.sort((a, b) -> {
            int order = Integer.compare(a.order(), b.order());
            return order != 0 ? order : a.id().compareTo(b.id());
        });
        int count = 0;
        for (ShopDefinition shop : list) {
            if (map.put(shop.id(), shop) != null) {
                throw new IllegalArgumentException("duplicate shop id '" + shop.id() + "'");
            }
            count += shop.items().size();
        }
        this.shops = List.copyOf(list);
        this.byId = Map.copyOf(map);
        this.itemCount = count;
    }

    public List<ShopDefinition> shops() {
        return shops;
    }

    public Optional<ShopDefinition> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byId.get(id.trim().toLowerCase(Locale.ROOT)));
    }

    public Optional<ShopItem> findItem(String shopId, String itemId) {
        return find(shopId).flatMap(shop -> shop.findItem(itemId));
    }

    public int size() {
        return shops.size();
    }

    public int itemCount() {
        return itemCount;
    }
}
