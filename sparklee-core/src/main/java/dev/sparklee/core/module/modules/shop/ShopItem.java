package dev.sparklee.core.module.modules.shop;

import java.util.List;
import java.util.Objects;

/**
 * One purchasable/sellable item entry in a shop.
 *
 * <p>Prices are for one bundle of {@code product.amount()} items. A null price
 * means that direction is not offered. {@code buyCap}/{@code sellCap} limit the
 * number of bundles per transaction when present; {@code permission} is an
 * optional extra node checked on top of the shop and command permissions.
 */
public record ShopItem(
        String id,
        int page,
        int slot,
        ItemSpec display,
        ItemSpec product,
        Double buyPrice,
        Double sellPrice,
        String permission,
        List<String> commands,
        Integer buyCap,
        Integer sellCap) {

    public ShopItem {
        Objects.requireNonNull(id, "id");
        if (page < 1) {
            throw new IllegalArgumentException("item '" + id + "' page must be at least 1");
        }
        if (slot < 0 || slot >= 54) {
            throw new IllegalArgumentException("item '" + id + "' slot must be between 0 and 53");
        }
        Objects.requireNonNull(display, "display");
        Objects.requireNonNull(product, "product");
        if (buyPrice == null && sellPrice == null) {
            throw new IllegalArgumentException("item '" + id + "' needs a buy and/or sell price");
        }
        if (buyPrice != null && !(buyPrice > 0 && Double.isFinite(buyPrice))) {
            throw new IllegalArgumentException("item '" + id + "' buy price must be a positive number");
        }
        if (sellPrice != null && !(sellPrice > 0 && Double.isFinite(sellPrice))) {
            throw new IllegalArgumentException("item '" + id + "' sell price must be a positive number");
        }
        permission = permission == null ? "" : permission.trim();
        commands = commands == null ? List.of() : List.copyOf(commands);
        if (buyCap != null && buyCap < 1) {
            throw new IllegalArgumentException("item '" + id + "' buy-cap must be at least 1");
        }
        if (sellCap != null && sellCap < 1) {
            throw new IllegalArgumentException("item '" + id + "' sell-cap must be at least 1");
        }
    }

    public boolean hasBuy() {
        return buyPrice != null;
    }

    public boolean hasSell() {
        return sellPrice != null;
    }

    /** Number of items in one bundle; prices are per bundle. */
    public int bundleSize() {
        return product.amount();
    }

    public boolean requiresPermission() {
        return !permission.isEmpty();
    }
}
