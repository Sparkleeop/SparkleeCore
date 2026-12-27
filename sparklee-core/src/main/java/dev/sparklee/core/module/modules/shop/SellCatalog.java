package dev.sparklee.core.module.modules.shop;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Maps player items to their configured sell prices. Prices are per shop
 * bundle; the unit value is {@code sellPrice / product.amount} so selling a
 * partial stack pays proportionally (rounded to cents at the total).
 */
public final class SellCatalog {

    /** Identity of a sellable item type: material plus optional custom model data. */
    public record ItemKey(Material material, Integer customModelData) {
        public ItemKey {
            Objects.requireNonNull(material, "material");
        }
    }

    /** One sellable entry found by a matching shop item. */
    public record Quote(ShopItem item, String shopId, double unitPrice) {
    }

    /** Resolves a live stack to its key; test seam avoids needing a server item registry. */
    @FunctionalInterface
    public interface KeyResolver {
        ItemKey keyOf(ItemStack stack);
    }

    private final List<Entry> entries;

    private record Entry(ShopItem item, String shopId, ItemKey key, double unitPrice) {
    }

    public SellCatalog(ShopRegistry registry) {
        this(registry, SellCatalog::bukkitKey);
    }

    public SellCatalog(ShopRegistry registry, KeyResolver resolver) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(resolver, "resolver");
        List<Entry> list = new java.util.ArrayList<>();
        for (ShopDefinition shop : registry.shops()) {
            for (ShopItem item : shop.items()) {
                if (!item.hasSell()) {
                    continue;
                }
                ItemKey key = new ItemKey(item.product().material(), item.product().customModelData());
                double unit = item.sellPrice() / item.bundleSize();
                list.add(new Entry(item, shop.id(), key, unit));
            }
        }
        this.entries = List.copyOf(list);
    }

    /** Production key resolver: material + custom model data from the stack meta. */
    public static ItemKey bukkitKey(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Material material = stack.getType();
        if (material == null || ShopIcon.isAir(material)) {
            return null;
        }
        Integer custom = null;
        try {
            ItemMeta meta = stack.getItemMeta();
            if (meta != null && meta.hasCustomModelData()) {
                custom = meta.getCustomModelData();
            }
        } catch (RuntimeException ignored) {
            // A headless/test item without meta still matches by material.
        }
        return new ItemKey(material, custom);
    }

    /** Finds the first configured sell quote matching {@code stack}. */
    public Optional<Quote> quote(ItemStack stack, KeyResolver resolver) {
        ItemKey key = resolver.keyOf(stack);
        if (key == null) {
            return Optional.empty();
        }
        for (Entry entry : entries) {
            if (entry.key.material() != key.material()) {
                continue;
            }
            // Configured custom model data must match; an entry without it accepts any variant.
            if (entry.key.customModelData() != null && !entry.key.customModelData().equals(key.customModelData())) {
                continue;
            }
            return Optional.of(new Quote(entry.item, entry.shopId, entry.unitPrice));
        }
        return Optional.empty();
    }

    public Optional<Quote> quote(ItemStack stack) {
        return quote(stack, SellCatalog::bukkitKey);
    }

    public int sellableCount() {
        return entries.size();
    }

    /** All configured sell entries in registry order. */
    public List<ShopItem> sellableItems() {
        return entries.stream().map(Entry::item).toList();
    }

    /** Convenience factory for tests that derive keys from stub item tags. */
    public static KeyResolver materialResolver(Function<String, Material> materialByTag) {
        return stack -> {
            String tag = null;
            try {
                var method = stack.getClass().getMethod("tag");
                Object value = method.invoke(stack);
                if (value instanceof String text) {
                    tag = text;
                }
            } catch (ReflectiveOperationException ignored) {
                return bukkitKey(stack);
            }
            if (tag == null) {
                return bukkitKey(stack);
            }
            Material material = materialByTag.apply(tag);
            return material == null ? null : new ItemKey(material, null);
        };
    }

    static String normalized(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** Unused player-aware hook kept for symmetry with future account-bound prices. */
    static boolean owns(Player player, ShopItem item) {
        return player != null && item != null;
    }
}
