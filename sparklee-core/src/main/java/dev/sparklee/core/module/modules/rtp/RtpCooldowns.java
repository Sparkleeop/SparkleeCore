package dev.sparklee.core.module.modules.rtp;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Cooldown persistence used by the RTP controller. The production
 * implementation is {@link RtpStore} on the shared {@code DatabaseService};
 * tests may wrap it to inject failures.
 */
public interface RtpCooldowns {

    /** One persisted cooldown: when it expires for a player and destination. */
    record Cooldown(UUID playerId, String destination, String playerName, long expiresAt) {
    }

    /** Prefixed table name, {@code sparklee_rtp_cooldowns} with the default prefix. */
    String table();

    /** Completes when the schema is ready. */
    CompletableFuture<Void> ready();

    /** Cooldown row for one player and destination. */
    CompletableFuture<Optional<Cooldown>> find(UUID playerId, String destination);

    /** All cooldown rows of one player keyed by destination id. */
    CompletableFuture<Map<String, Long>> findForPlayer(UUID playerId);

    /** Inserts or replaces the cooldown expiry for one player and destination. */
    CompletableFuture<Void> set(UUID playerId, String playerName, String destination, long expiresAt);
}
