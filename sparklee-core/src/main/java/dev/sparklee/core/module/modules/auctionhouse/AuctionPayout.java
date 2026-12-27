package dev.sparklee.core.module.modules.auctionhouse;

import java.util.UUID;

/**
 * Money owed to a player that could not be credited right away (a failed
 * seller credit, buyer refund or listing fee refund), tagged with the currency
 * so multi-currency payouts never mix balances.
 */
public record AuctionPayout(
        String id,
        UUID ownerId,
        String ownerName,
        double amount,
        String reason,
        long createdAt,
        String currencyId) {

    public AuctionPayout(
            String id, UUID ownerId, String ownerName, double amount, String reason, long createdAt) {
        this(id, ownerId, ownerName, amount, reason, createdAt, AuctionListing.DEFAULT_CURRENCY);
    }
}
