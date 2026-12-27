package dev.sparklee.core.module.modules.kits;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.bukkit.Material;

/**
 * One item granted by a kit. Enchantment keys are normalized vanilla keys
 * without the {@code minecraft:} namespace.
 *
 * @param material        item type
 * @param amount          stack amount
 * @param name            optional custom display name template
 * @param lore            optional lore line templates
 * @param enchantments    enchantment key to level, in config order
 * @param damage          optional durability damage (needs a damageable item)
 * @param unbreakable     whether the item is unbreakable
 * @param customModelData optional custom model data
 */
public record KitItem(
        Material material,
        int amount,
        String name,
        List<String> lore,
        Map<String, Integer> enchantments,
        Integer damage,
        boolean unbreakable,
        Integer customModelData) {

    public KitItem {
        Objects.requireNonNull(material, "material");
        lore = lore == null ? List.of() : List.copyOf(lore);
        enchantments = enchantments == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(enchantments));
    }
}
