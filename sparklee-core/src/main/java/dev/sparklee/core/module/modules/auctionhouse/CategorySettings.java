package dev.sparklee.core.module.modules.auctionhouse;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Configurable auction category with its display name, icon and optional explicit materials. */
public record CategorySettings(
        String id,
        boolean enabled,
        String displayName,
        List<String> materials,
        GuiIcon icon) {

    public CategorySettings {
        Objects.requireNonNull(id, "id");
        id = id.trim().toLowerCase(Locale.ROOT);
        Objects.requireNonNull(displayName, "displayName");
        displayName = displayName.trim().isEmpty() ? id : displayName.trim();
        materials = materials == null ? List.of() : materials.stream()
                .filter(Objects::nonNull)
                .map(value -> value.trim().toUpperCase(Locale.ROOT))
                .filter(value -> !value.isEmpty())
                .distinct()
                .toList();
        icon = icon == null ? GuiIcon.material("CHEST") : icon;
    }
}
