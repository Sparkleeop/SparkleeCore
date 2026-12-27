package dev.sparklee.core.module.modules.auctionhouse;

import java.util.UUID;

/**
 * One auction listing row, including its serialized item, searchable index,
 * category, currency, tax and lifecycle state. The 12-argument constructor is
 * the v1-compatible form; missing v2 data gets safe defaults so existing code
 * and databases keep working.
 */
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
        Long soldAt,
        String currencyId,
        double tax,
        String category,
        String searchText,
        String previewData,
        int rarity,
        long updatedAt) {

    public static final String DEFAULT_CURRENCY = "money";
    public static final String DEFAULT_CATEGORY = "other";

    public AuctionListing(
            String id, UUID sellerId, String sellerName, String itemData, double price, double fee,
            long createdAt, long expiresAt, ListingStatus status, UUID buyerId, String buyerName, Long soldAt) {
        this(id, sellerId, sellerName, itemData, price, fee, createdAt, expiresAt, status, buyerId, buyerName, soldAt,
                DEFAULT_CURRENCY, 0.0, DEFAULT_CATEGORY, "", null, 0, createdAt);
    }

    public AuctionListing withStatus(ListingStatus newStatus, long now) {
        return new AuctionListing(id, sellerId, sellerName, itemData, price, fee, createdAt, expiresAt,
                newStatus, buyerId, buyerName, soldAt, currencyId, tax, category, searchText, previewData, rarity, now);
    }

    public AuctionListing withActivated(long now) {
        return new AuctionListing(id, sellerId, sellerName, itemData, price, fee, createdAt, expiresAt,
                ListingStatus.ACTIVE, null, null, null, currencyId, tax, category, searchText, previewData, rarity, now);
    }

    public AuctionListing withBuyer(UUID id, String name, long now) {
        return new AuctionListing(id == null ? null : this.id, sellerId, sellerName, itemData, price, fee,
                createdAt, expiresAt, status, id, name, soldAt, currencyId, tax, category, searchText, previewData,
                rarity, now);
    }
}
