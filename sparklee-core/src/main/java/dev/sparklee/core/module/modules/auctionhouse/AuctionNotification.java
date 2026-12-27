package dev.sparklee.core.module.modules.auctionhouse;

import java.util.UUID;

/** Chat notification delivered when its owner is next online. */
public record AuctionNotification(
        String id,
        UUID ownerId,
        String ownerName,
        String messageKey,
        String placeholders,
        long createdAt) {
}
