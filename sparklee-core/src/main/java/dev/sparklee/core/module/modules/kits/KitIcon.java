package dev.sparklee.core.module.modules.kits;

import java.util.List;
import java.util.Objects;
import org.bukkit.Material;

/**
 * Icon shown for a kit in the chest menu.
 *
 * @param material item shown in the slot
 * @param name     optional custom display name template; the kit name is used when absent
 * @param lore     optional extra lore lines shown before the status lines
 */
public record KitIcon(Material material, String name, List<String> lore) {

    public KitIcon {
        Objects.requireNonNull(material, "material");
        lore = lore == null ? List.of() : List.copyOf(lore);
    }
}
