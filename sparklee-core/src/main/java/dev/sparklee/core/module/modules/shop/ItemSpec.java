package dev.sparklee.core.module.modules.shop;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.bukkit.Material;

/**
 * Item description shared by shop icons and delivered products. Name and lore
 * are message templates with placeholders such as {@code <buy>} or
 * {@code <sell>}; {@code colorRgb} is only for leather armor.
 */
public record ItemSpec(
        Material material,
        int amount,
        String name,
        List<String> lore,
        Map<String, Integer> enchantments,
        Integer damage,
        boolean unbreakable,
        Integer customModelData,
        Integer colorRgb) {

    public ItemSpec {
        Objects.requireNonNull(material, "material");
        if (amount < 1 || amount > 64) {
            throw new IllegalArgumentException("item amount must be between 1 and 64, was " + amount);
        }
        if (name != null && name.isBlank()) {
            name = null;
        }
        lore = lore == null ? List.of() : List.copyOf(lore);
        enchantments = enchantments == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(enchantments));
        if (damage != null && damage < 0) {
            throw new IllegalArgumentException("item damage must not be negative");
        }
        if (customModelData != null && customModelData < 0) {
            throw new IllegalArgumentException("item custom-model-data must not be negative");
        }
        if (colorRgb != null && (colorRgb < 0 || colorRgb > 0xFFFFFF)) {
            throw new IllegalArgumentException("item color must be a #RRGGBB value");
        }
    }

    public static ItemSpec simple(Material material, int amount) {
        return new ItemSpec(material, amount, null, List.of(), Map.of(), null, false, null, null);
    }

    /** Converts a configured icon into an item description for the production item builder. */
    public static ItemSpec fromIcon(ShopIcon icon) {
        return new ItemSpec(icon.material(), 1, icon.name(), icon.lore(),
                Map.of(), null, false, null, null);
    }
}
