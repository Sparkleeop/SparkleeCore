package dev.sparklee.core.module.modules.kits;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.bukkit.entity.Player;

/** Immutable chest menu state for one viewer, independent of Bukkit inventories. */
public final class KitMenu {

    public enum Status { AVAILABLE, COOLDOWN, CLAIMED }

    /**
     * One visible kit in the menu.
     *
     * @param kit                     configured kit
     * @param slot                    chest slot (0-53)
     * @param status                  availability for this player
     * @param cooldownRemainingMillis remaining cooldown, 0 unless status is COOLDOWN
     */
    public record Entry(KitDefinition kit, int slot, Status status, long cooldownRemainingMillis) {

        public Entry {
            Objects.requireNonNull(kit, "kit");
            Objects.requireNonNull(status, "status");
        }
    }

    public static final int SIZE = KitsConfig.MAX_KITS;

    private final List<Entry> entries;
    private final Map<Integer, Entry> bySlot;

    private KitMenu(List<Entry> entries, Map<Integer, Entry> bySlot) {
        this.entries = List.copyOf(entries);
        this.bySlot = Collections.unmodifiableMap(bySlot);
    }

    /**
     * Builds the menu for {@code player} from the loaded claim rows. Kits the
     * player lacks permission for are left out entirely.
     */
    public static KitMenu build(KitsConfig config, Player player, List<KitClaim> claims, long now) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(claims, "claims");
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            return new KitMenu(List.of(), Map.of());
        }
        Map<String, Long> claimedAt = new HashMap<>();
        for (KitClaim claim : claims) {
            if (claim.playerId().equals(player.getUniqueId())) {
                claimedAt.put(claim.kitId(), claim.claimedAt());
            }
        }
        Map<String, Integer> slots = config.slots();
        List<Entry> entries = new ArrayList<>();
        Map<Integer, Entry> bySlot = new HashMap<>();
        for (KitDefinition kit : config.ordered()) {
            if (kit.requiresPermission() && !player.hasPermission(kit.permission())) {
                continue;
            }
            Integer slot = slots.get(kit.id());
            if (slot == null) {
                continue;
            }
            Long at = claimedAt.get(kit.id());
            Status status;
            long remaining = 0;
            if (at == null) {
                status = Status.AVAILABLE;
            } else if (kit.oneTime()) {
                status = Status.CLAIMED;
            } else {
                remaining = remainingMillis(kit, at, now);
                status = remaining > 0 ? Status.COOLDOWN : Status.AVAILABLE;
            }
            Entry entry = new Entry(kit, slot, status, remaining);
            entries.add(entry);
            bySlot.put(slot, entry);
        }
        return new KitMenu(entries, bySlot);
    }

    /** Remaining cooldown in milliseconds for a previously claimed row. */
    public static long remainingMillis(KitDefinition kit, long claimedAt, long now) {
        if (kit.oneTime() || kit.cooldownMillis() <= 0) {
            return 0;
        }
        long expiresAt = claimedAt + kit.cooldownMillis();
        return Math.max(0, expiresAt - now);
    }

    public List<Entry> entries() {
        return entries;
    }

    /** Entry displayed in {@code slot}, or {@code null} for empty/decorative/outside slots. */
    public Entry entryAt(int slot) {
        return bySlot.get(slot);
    }

    public int size() {
        return SIZE;
    }
}
