package dev.sparklee.core.module.modules.kits;

import java.util.List;
import java.util.Objects;
import org.bukkit.Material;

/**
 * Full display item definition for one kit state: icon material, display name,
 * lore lines and an optional status line. All text supports MiniMessage, legacy
 * codes, hex and PlaceholderAPI through the shared text service.
 */
public record KitDisplay(Material material, String name, List<String> lore, String status) {

    public KitDisplay {
        Objects.requireNonNull(material, "material");
        lore = lore == null ? List.of() : List.copyOf(lore);
    }

    public static KitDisplay fromIcon(KitIcon icon) {
        Objects.requireNonNull(icon, "icon");
        return new KitDisplay(icon.material(), icon.name(), icon.lore(), null);
    }

    public KitDisplay withMaterial(Material other) {
        return new KitDisplay(other, name, lore, status);
    }

    public KitDisplay withStatus(String other) {
        return new KitDisplay(material, name, lore, other);
    }
}
