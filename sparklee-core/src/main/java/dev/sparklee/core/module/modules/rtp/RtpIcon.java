package dev.sparklee.core.module.modules.rtp;

import java.util.List;
import java.util.Objects;
import org.bukkit.Material;

/**
 * One configured menu icon: material plus raw MiniMessage / legacy name and
 * lore templates. Templates are rendered per viewer by {@link RtpMenuRenderer}.
 */
public record RtpIcon(Material material, String name, List<String> lore) {

    public RtpIcon {
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(name, "name");
        lore = lore == null ? List.of() : List.copyOf(lore);
    }
}
