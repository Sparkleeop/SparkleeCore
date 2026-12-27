package dev.sparklee.core.module.modules.auctionhouse;

import java.util.UUID;

/** Archived item snapshot kept for deleted/expired/sold recovery and admin inspection. */
public record AuctionArchive(
        String id,
        String listingId,
        UUID ownerId,
        String ownerName,
        String itemData,
        String currencyId,
        String reason,
        long archivedAt) {
}
