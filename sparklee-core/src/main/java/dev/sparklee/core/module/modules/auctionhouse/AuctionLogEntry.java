package dev.sparklee.core.module.modules.auctionhouse;

import java.util.UUID;

/** Append-only audit log row for player and staff auctionhouse actions. */
public record AuctionLogEntry(
        String id,
        UUID actorId,
        String actorName,
        String action,
        String targetId,
        String details,
        long createdAt) {
}
