package dev.sparklee.core.module.modules.auctionhouse;

import java.util.UUID;

/**
 * An item claim persisted in the database. The claim id equals the listing id
 * that produced it, so expiry, cancellation and crash recovery can create the
 * same claim idempotently and an item can never vanish in a status-change
 * window.
 */
public record AuctionClaim(
        String id,
        UUID ownerId,
        String ownerName,
        String itemData,
        String reason,
        long createdAt) {
}
