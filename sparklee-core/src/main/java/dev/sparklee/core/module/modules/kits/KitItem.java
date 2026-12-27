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
 * <p>Items created from an admin inventory through {@code /kit create} carry
 * the complete serialized {@link org.bukkit.inventory.ItemStack} in
 * {@code itemData} (enchantments, name, lore, unbreakable, custom model data,
 * persistent data container / NBT and every other meta value). The legacy
 * declarative fields remain for hand-written config items.
 *
 * @param material        item type
 * @param amount          stack amount
 * @param name            optional custom display name template
 * @param lore            optional lore line templates
 * @param enchantments    enchantment key to level, in config order
 * @param damage          optional durability damage (needs a damageable item)
 * @param unbreakable     whether the item is unbreakable
 * @param customModelData optional custom model data
 * @param offhand         auto-offhand places this item in the offhand when enabled
 * @param itemData        serialized full ItemStack for captured items, or null
 */
public record KitItem(
        Material material,
        int amount,
        String name,
        List<String> lore,
        Map<String, Integer> enchantments,
        Integer damage,
        boolean unbreakable,
        Integer customModelData,
        boolean offhand,
        Map<String, Object> itemData) {

    public KitItem {
        Objects.requireNonNull(material, "material");
        lore = lore == null ? List.of() : List.copyOf(lore);
        enchantments = enchantments == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(enchantments));
        itemData = itemData == null
                ? null
                : Collections.unmodifiableMap(new LinkedHashMap<>(itemData));
    }

    /** Legacy 8-argument constructor without offhand/captured data. */
    public KitItem(
            Material material,
            int amount,
            String name,
            List<String> lore,
            Map<String, Integer> enchantments,
            Integer damage,
            boolean unbreakable,
            Integer customModelData) {
        this(material, amount, name, lore, enchantments, damage, unbreakable, customModelData, false, null);
    }

    public boolean hasCapturedItem() {
        return itemData != null && !itemData.isEmpty();
    }
}
