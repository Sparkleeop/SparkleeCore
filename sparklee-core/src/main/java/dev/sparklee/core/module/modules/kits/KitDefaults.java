package dev.sparklee.core.module.modules.kits;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Default values applied to kits that omit an optional property and used when
 * {@code /kit create} creates a new kit.
 */
public record KitDefaults(
        long cooldownSeconds,
        boolean oneTime,
        String permissionTemplate,
        boolean autoArmor,
        boolean autoOffhand,
        Boolean dropOnFull,
        double price,
        List<KitRequirement> requirements,
        List<KitAction> claimActions,
        List<KitAction> errorActions,
        Map<KitDisplayState, KitDisplay> displays) {

    public static final String KIT_TOKEN = "<kit>";

    public KitDefaults {
        permissionTemplate = Objects.requireNonNull(permissionTemplate, "permissionTemplate");
        requirements = requirements == null ? List.of() : List.copyOf(requirements);
        claimActions = claimActions == null ? List.of() : List.copyOf(claimActions);
        errorActions = errorActions == null ? List.of() : List.copyOf(errorActions);
        if (displays == null || displays.isEmpty()) {
            displays = Map.of();
        } else {
            EnumMap<KitDisplayState, KitDisplay> copy = new EnumMap<>(KitDisplayState.class);
            copy.putAll(displays);
            displays = Collections.unmodifiableMap(copy);
        }
        if (cooldownSeconds < 0) {
            throw new IllegalArgumentException("default cooldown must not be negative");
        }
        if (!Double.isFinite(price) || price < 0d) {
            throw new IllegalArgumentException("default price must be zero or positive");
        }
    }

    /** Built-in defaults: identical to the historical v1 kit defaults. */
    public static KitDefaults builtIn() {
        return new KitDefaults(0L, false, KitsConfig.PERMISSION_PREFIX + KIT_TOKEN, false, false, null,
                0d, List.of(), List.of(), List.of(), Map.of());
    }

    /** Resolves the permission template for one kit id. */
    public String resolvePermission(String kitId) {
        return permissionTemplate.replace(KIT_TOKEN, kitId);
    }
}
