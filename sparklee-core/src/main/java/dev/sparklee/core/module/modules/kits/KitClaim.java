package dev.sparklee.core.module.modules.kits;

import java.util.Objects;
import java.util.UUID;

/** Persisted claim state for one player and one kit. */
public record KitClaim(UUID playerId, String playerName, String kitId, long claimedAt) {

    public KitClaim {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(kitId, "kitId");
    }
}
