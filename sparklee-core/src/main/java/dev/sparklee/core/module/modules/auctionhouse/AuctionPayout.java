package dev.sparklee.core.module.modules.auctionhouse;

import java.util.UUID;

/**
 * Money owed to a player that could not be credited right away (a failed
 * seller credit, buyer refund or listing fee refund). Persisted in the
 * database and paid on the next join, claim request or sweep.
 */
public record AuctionPayout(
        String id,
        UUID ownerId,
        String ownerName,
        double amount,
        String reason,
        long createdAt) {
}
