package dev.sparklee.core.module.modules.auctionhouse;

/**
 * Lifecycle of an auction listing.
 *
 * <ul>
 *   <li>{@link #PENDING} - row saved, waiting for the seller's item to be
 *       removed from the hand and the listing to be activated.</li>
 *   <li>{@link #ACTIVE} - buyable until {@code expiresAt}.</li>
 *   <li>{@link #RESERVED} - one buyer claimed the listing; money is being
 *       withdrawn next.</li>
 *   <li>{@link #PAID} - buyer money taken; item delivery is in progress.</li>
 *   <li>{@link #SOLD} - item granted to the buyer and seller paid/queued.</li>
 *   <li>{@link #EXPIRED}, {@link #CANCELLED}, {@link #BROKEN} - no longer
 *       sellable; the item is returned to the seller through a claim.</li>
 * </ul>
 */
public enum ListingStatus {
    PENDING,
    ACTIVE,
    RESERVED,
    PAID,
    SOLD,
    EXPIRED,
    CANCELLED,
    BROKEN;

    /** Whether a listing in this state must end up as a claim for the seller. */
    public boolean claimable() {
        return this == EXPIRED || this == CANCELLED || this == BROKEN;
    }
}
