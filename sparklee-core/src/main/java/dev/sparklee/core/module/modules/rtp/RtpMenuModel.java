package dev.sparklee.core.module.modules.rtp;

import java.util.List;
import java.util.Objects;

/**
 * Immutable description of one RTP menu screen: type, raw title template, size
 * and the entry placed in each slot. Built by {@link RtpMenu} on the player's
 * entity thread and rendered by {@link RtpMenuRenderer}.
 */
public record RtpMenuModel(
        Type type,
        String title,
        int size,
        String destinationId,
        List<Entry> entries,
        java.util.Map<String, Long> cooldownLeftMillis) {

    public enum Type {
        MAIN,
        ADMIN_LIST,
        ADMIN_EDIT
    }

    public enum Kind {
        FILLER,
        DESTINATION,
        TOGGLE,
        MIN_RADIUS,
        MAX_RADIUS,
        COOLDOWN,
        BACK
    }

    public record Entry(int slot, Kind kind, String destinationId) {
    }

    public RtpMenuModel {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(title, "title");
        entries = entries == null ? List.of() : List.copyOf(entries);
        cooldownLeftMillis = cooldownLeftMillis == null ? java.util.Map.of() : java.util.Map.copyOf(cooldownLeftMillis);
    }

    /** Entry placed in {@code slot}, or {@code null} for an empty slot. */
    public Entry entryAt(int slot) {
        for (Entry entry : entries) {
            if (entry.slot() == slot) {
                return entry;
            }
        }
        return null;
    }
}
