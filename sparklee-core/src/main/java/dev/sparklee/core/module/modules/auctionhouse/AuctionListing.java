package dev.sparklee.core.module.modules.auctionhouse;

import java.util.UUID;

/** One auction listing row, including its serialized item and lifecycle state. */
public record AuctionListing(
        String id,
        UUID sellerId,
        String sellerName,
        String itemData,
        double price,
        double fee,
        long createdAt,
        long expiresAt,
        ListingStatus status,
        UUID buyerId,
        String buyerName,
        Long soldAt) {
}
