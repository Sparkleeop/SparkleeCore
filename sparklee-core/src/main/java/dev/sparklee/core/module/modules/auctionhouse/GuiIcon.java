package dev.sparklee.core.module.modules.auctionhouse;

import java.util.Locale;
import java.util.Objects;
import org.bukkit.configuration.ConfigurationSection;

/**
 * One configurable GUI icon. It can be a vanilla material or a player head
 * whose skin comes from a base64 texture blob or a player name, without any
 * resource pack. Icons are pure configuration; Bukkit item construction is
 * kept in {@link GuiIcons}.
 */
public record GuiIcon(String material, String texture, String owner) {

    public static final String DEFAULT_MATERIAL = "STONE";

    public GuiIcon {
        Objects.requireNonNull(material, "material");
        material = material.trim().toUpperCase(Locale.ROOT);
        if (!material.matches("[A-Z][A-Z0-9_]*")) {
            throw new IllegalArgumentException("GUI icon material must look like GRASS_BLOCK");
        }
        texture = texture == null ? "" : texture.trim();
        owner = owner == null ? "" : owner.trim();
    }

    public static GuiIcon material(String material) {
        return new GuiIcon(material, "", "");
    }

    /** Parses either {@code GRASS_BLOCK} or a map with material/texture/owner. */
    public static GuiIcon parse(Object value, String what) {
        if (value instanceof String text) {
            if (text.isBlank()) {
                throw new IllegalArgumentException(what + " must not be blank");
            }
            return new GuiIcon(text, "", "");
        }
        if (value instanceof ConfigurationSection section) {
            String material = section.getString("material", DEFAULT_MATERIAL);
            return new GuiIcon(material, section.getString("texture", ""), section.getString("owner", ""));
        }
        throw new IllegalArgumentException(what + " must be a material name or a map of material/texture/owner");
    }

    public boolean isHead() {
        return material.equals("PLAYER_HEAD") || material.equals("PLAYER_WALL_HEAD");
    }
}
