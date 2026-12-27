package dev.sparklee.core.module.modules.kits;

import java.util.List;
import java.util.Objects;

/**
 * One configured kit.
 *
 * @param id              lowercase kit id used by commands and config
 * @param name            display name template
 * @param icon            menu icon
 * @param items           items granted on claim
 * @param commands        console commands run on claim (without a leading slash)
 * @param cooldownSeconds cooldown between claims, 0 for none
 * @param oneTime         whether the kit can be claimed only once
 * @param permission      required permission node, or empty for any player with the base use permission
 * @param order           menu/list ordering, lower first
 * @param slot            optional fixed chest slot (0-53)
 */
public record KitDefinition(
        String id,
        String name,
        KitIcon icon,
        List<KitItem> items,
        List<String> commands,
        long cooldownSeconds,
        boolean oneTime,
        String permission,
        int order,
        Integer slot) {

    public KitDefinition {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("kit id must not be blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("kit '" + id + "' name must not be blank");
        }
        Objects.requireNonNull(icon, "icon");
        Objects.requireNonNull(items, "items");
        if (items.isEmpty()) {
            throw new IllegalArgumentException("kit '" + id + "' must have at least one item");
        }
        commands = commands == null ? List.of() : List.copyOf(commands);
        if (cooldownSeconds < 0) {
            throw new IllegalArgumentException("kit '" + id + "' cooldown-seconds must not be negative");
        }
        permission = Objects.requireNonNull(permission, "permission");
        if (slot != null && (slot < 0 || slot >= KitsConfig.MAX_KITS)) {
            throw new IllegalArgumentException(
                    "kit '" + id + "' slot must be between 0 and " + (KitsConfig.MAX_KITS - 1));
        }
    }

    /** Cooldown in milliseconds. */
    public long cooldownMillis() {
        return cooldownSeconds * 1000L;
    }

    /** Whether a per-kit permission is required in addition to the base use permission. */
    public boolean requiresPermission() {
        return !permission.isEmpty();
    }
}
