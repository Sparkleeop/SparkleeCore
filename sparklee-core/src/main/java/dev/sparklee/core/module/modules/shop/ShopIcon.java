package dev.sparklee.core.module.modules.shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.bukkit.Material;

/**
 * A menu icon configured in {@code features/shop.yml}. Name and lore are
 * optional; when they are absent the menu view falls back to language keys.
 */
public record ShopIcon(Material material, String name, List<String> lore) {

    public ShopIcon {
        Objects.requireNonNull(material, "material");
        if (name != null) {
            name = name.isBlank() ? null : name;
        }
        lore = lore == null ? List.of() : List.copyOf(lore);
    }

    public static ShopIcon of(Material material) {
        return new ShopIcon(material, null, List.of());
    }

    public boolean hasName() {
        return name != null;
    }

    public boolean hasLore() {
        return !lore.isEmpty();
    }

    /** True when a material is an enum-level air block, checked before any server registry call. */
    public static boolean isAir(Material material) {
        String name = material.name();
        return name.equals("AIR") || name.endsWith("_AIR");
    }

    /** Copy with a name/lore supplied when the icon does not configure its own. */
    public ShopIcon withFallback(String fallbackName, List<String> fallbackLore) {
        String resolvedName = name != null ? name : fallbackName;
        List<String> resolvedLore = !lore.isEmpty() ? lore
                : (fallbackLore == null ? List.of() : fallbackLore);
        return new ShopIcon(material, resolvedName, new ArrayList<>(resolvedLore));
    }
}
