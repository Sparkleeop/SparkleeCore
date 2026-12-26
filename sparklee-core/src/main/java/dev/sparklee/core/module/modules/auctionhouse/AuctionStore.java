package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.database.DatabaseService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Async database access for the auction house: listings, item claims and
 * queued payouts. Every method waits for the schema first so a command right
 * after startup cannot run before the tables exist.
 *
 * <p>State changes that decide an ownership race (buy, cancel, expire, paid,
 * sold) are single conditional UPDATE statements, so only one caller can win.
 */
public final class AuctionStore {

    private static final String STATUS_LIST = "('EXPIRED','CANCELLED','BROKEN')";

    private final DatabaseService database;
    private final String listingsTable;
    private final String claimsTable;
    private final String payoutsTable;
    private final CompletableFuture<Void> schema;

    public AuctionStore(DatabaseService database) {
        this.database = Objects.requireNonNull(database, "database");
        this.listingsTable = database.table("auctionhouse", "listings");
        this.claimsTable = database.table("auctionhouse", "claims");
        this.payoutsTable = database.table("auctionhouse", "payouts");
        this.schema = database.migrate("auctionhouse", List.of(
                "CREATE TABLE IF NOT EXISTS " + listingsTable + " ("
                        + "id VARCHAR(36) NOT NULL PRIMARY KEY, "
                        + "seller_uuid VARCHAR(36) NOT NULL, "
                        + "seller_name VARCHAR(64) NOT NULL, "
                        + "item MEDIUMTEXT NOT NULL, "
                        + "price DOUBLE NOT NULL, "
                        + "fee DOUBLE NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "expires_at BIGINT NOT NULL, "
                        + "status VARCHAR(16) NOT NULL, "
                        + "buyer_uuid VARCHAR(36), "
                        + "buyer_name VARCHAR(64), "
                        + "sold_at BIGINT)",
                "CREATE TABLE IF NOT EXISTS " + claimsTable + " ("
                        + "id VARCHAR(36) NOT NULL PRIMARY KEY, "
                        + "owner_uuid VARCHAR(36) NOT NULL, "
                        + "owner_name VARCHAR(64) NOT NULL, "
                        + "item MEDIUMTEXT NOT NULL, "
                        + "reason VARCHAR(32) NOT NULL, "
                        + "created_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + payoutsTable + " ("
                        + "id VARCHAR(64) NOT NULL PRIMARY KEY, "
                        + "owner_uuid VARCHAR(36) NOT NULL, "
                        + "owner_name VARCHAR(64) NOT NULL, "
                        + "amount DOUBLE NOT NULL, "
                        + "reason VARCHAR(32) NOT NULL, "
                        + "created_at BIGINT NOT NULL)"));
    }

    public String listingsTable() {
        return listingsTable;
    }

    public String claimsTable() {
        return claimsTable;
    }

    public String payoutsTable() {
        return payoutsTable;
    }

    public CompletableFuture<Void> ready() {
        return schema;
    }

    private <T> CompletableFuture<T> afterSchema(Supplier<CompletableFuture<T>> work) {
        return schema.thenCompose(ignored -> work.get());
    }

    // ---- listings -------------------------------------------------------

    public CompletableFuture<Integer> countActiveListings(UUID sellerId, long now) {
        Objects.requireNonNull(sellerId, "sellerId");
        return afterSchema(() -> database.queryOne(
                        "SELECT COUNT(*) AS total FROM " + listingsTable
                                + " WHERE seller_uuid = ? AND (status IN ('PENDING','RESERVED','PAID')"
                                + " OR (status = 'ACTIVE' AND expires_at > ?))",
                        row -> row.getInt("total"), sellerId.toString(), now)
                .thenApply(found -> found.orElse(0)));
    }

    public CompletableFuture<Void> insertListing(AuctionListing listing) {
        Objects.requireNonNull(listing, "listing");
        return afterSchema(() -> database.update(
                        "INSERT INTO " + listingsTable + " (id, seller_uuid, seller_name, item, price, fee, "
                                + "created_at, expires_at, status, buyer_uuid, buyer_name, sold_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        listing.id(),
                        listing.sellerId().toString(),
                        listing.sellerName(),
                        listing.itemData(),
                        listing.price(),
                        listing.fee(),
                        listing.createdAt(),
                        listing.expiresAt(),
                        listing.status().name(),
                        listing.buyerId() == null ? null : listing.buyerId().toString(),
                        listing.buyerName(),
                        listing.soldAt())
                .thenApply(changed -> null));
    }

    /** PENDING -> ACTIVE after the seller's hand item was removed. */
    public CompletableFuture<Boolean> activateListing(String id) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'ACTIVE' WHERE id = ? AND status = 'PENDING'", id);
    }

    /** Removes a PENDING row whose item never left the seller's hand. */
    public CompletableFuture<Boolean> deletePending(String id) {
        return updateBool("DELETE FROM " + listingsTable + " WHERE id = ? AND status = 'PENDING'", id);
    }

    public CompletableFuture<Optional<AuctionListing>> findListing(String id) {
        Objects.requireNonNull(id, "id");
        return afterSchema(() -> database.queryOne(
                "SELECT * FROM " + listingsTable + " WHERE id = ?", AuctionStore::mapListing, id));
    }

    public CompletableFuture<List<AuctionListing>> listActive(long now, int limit, int offset) {
        return afterSchema(() -> database.query(
                "SELECT * FROM " + listingsTable
                        + " WHERE status = 'ACTIVE' AND expires_at > ? "
                        + "ORDER BY created_at DESC, id ASC LIMIT ? OFFSET ?",
                AuctionStore::mapListing, now, limit, offset));
    }

    public CompletableFuture<Integer> countBuyable(long now) {
        return afterSchema(() -> database.queryOne(
                        "SELECT COUNT(*) AS total FROM " + listingsTable
                                + " WHERE status = 'ACTIVE' AND expires_at > ?",
                        row -> row.getInt("total"), now)
                .thenApply(found -> found.orElse(0)));
    }

    public CompletableFuture<List<AuctionListing>> listByStatus(ListingStatus status) {
        Objects.requireNonNull(status, "status");
        return afterSchema(() -> database.query(
                "SELECT * FROM " + listingsTable + " WHERE status = ? ORDER BY created_at ASC, id ASC",
                AuctionStore::mapListing, status.name()));
    }

    /** ACTIVE -> RESERVED, only for a buyable listing not owned by the buyer. */
    public CompletableFuture<Boolean> claimForBuyer(String id, UUID buyerId, String buyerName, long now) {
        Objects.requireNonNull(buyerId, "buyerId");
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'RESERVED', buyer_uuid = ?, buyer_name = ?, sold_at = NULL "
                        + "WHERE id = ? AND status = 'ACTIVE' AND expires_at > ? AND seller_uuid <> ?",
                buyerId.toString(), truncateName(buyerName, buyerId), id, now, buyerId.toString());
    }

    /** RESERVED -> ACTIVE when the buyer cannot pay. */
    public CompletableFuture<Boolean> revertReserved(String id, UUID buyerId) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'ACTIVE', buyer_uuid = NULL, buyer_name = NULL, sold_at = NULL "
                        + "WHERE id = ? AND status = 'RESERVED' AND buyer_uuid = ?",
                id, buyerId.toString());
    }

    /** RESERVED -> PAID after money was withdrawn. */
    public CompletableFuture<Boolean> markPaid(String id, UUID buyerId, long now) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'PAID', sold_at = ? "
                        + "WHERE id = ? AND status = 'RESERVED' AND buyer_uuid = ?",
                now, id, buyerId.toString());
    }

    /** PAID -> SOLD after the buyer received the item (seller paid/queued afterwards). */
    public CompletableFuture<Boolean> markSold(String id, UUID buyerId, long now) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'SOLD', sold_at = ? "
                        + "WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                now, id, buyerId.toString());
    }

    /** PAID -> ACTIVE when item delivery failed and the buyer was refunded. */
    public CompletableFuture<Boolean> revertPaid(String id, UUID buyerId) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'ACTIVE', buyer_uuid = NULL, buyer_name = NULL, sold_at = NULL "
                        + "WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                id, buyerId.toString());
    }

    /** PAID -> BROKEN when the stored item cannot be decoded. */
    public CompletableFuture<Boolean> markBrokenPaid(String id, UUID buyerId) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'BROKEN' WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                id, buyerId.toString());
    }

    /** ACTIVE -> BROKEN for an item that cannot be decoded before any claim. */
    public CompletableFuture<Boolean> markBrokenActive(String id) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'BROKEN' WHERE id = ? AND status = 'ACTIVE'", id);
    }

    /** ACTIVE -> CANCELLED, only by the seller. */
    public CompletableFuture<Boolean> cancelListing(String id, UUID sellerId) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'CANCELLED' WHERE id = ? AND status = 'ACTIVE' AND seller_uuid = ?",
                id, sellerId.toString());
    }

    /** ACTIVE -> EXPIRED, only when the deadline has passed. */
    public CompletableFuture<Boolean> expireListing(String id, long now) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'EXPIRED' WHERE id = ? AND status = 'ACTIVE' AND expires_at <= ?",
                id, now);
    }

    public CompletableFuture<List<AuctionListing>> listExpiredActive(long now, int limit) {
        return afterSchema(() -> database.query(
                "SELECT * FROM " + listingsTable
                        + " WHERE status = 'ACTIVE' AND expires_at <= ? ORDER BY created_at ASC, id ASC LIMIT ?",
                AuctionStore::mapListing, now, limit));
    }

    // ---- recovery transitions -------------------------------------------

    public CompletableFuture<Boolean> recoverPendingAsCancelled(String id) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'CANCELLED' WHERE id = ? AND status = 'PENDING'", id);
    }

    public CompletableFuture<Boolean> recoverReservedAsActive(String id) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'ACTIVE', buyer_uuid = NULL, buyer_name = NULL, sold_at = NULL "
                        + "WHERE id = ? AND status = 'RESERVED'", id);
    }

    public CompletableFuture<Boolean> recoverPaidAsActive(String id, UUID buyerId) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'ACTIVE', buyer_uuid = NULL, buyer_name = NULL, sold_at = NULL "
                        + "WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                id, buyerId.toString());
    }

    public CompletableFuture<Boolean> recoverPaidAsExpired(String id, UUID buyerId) {
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'EXPIRED' WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                id, buyerId.toString());
    }

    // ---- claims ---------------------------------------------------------

    public CompletableFuture<Void> insertClaimIfAbsent(AuctionClaim claim) {
        Objects.requireNonNull(claim, "claim");
        return afterSchema(() -> database.queryOne(
                        "SELECT id FROM " + claimsTable + " WHERE id = ?",
                        row -> row.getString("id"), claim.id())
                .thenCompose(found -> {
                    if (found.isPresent()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return database.update(
                                    "INSERT INTO " + claimsTable
                                            + " (id, owner_uuid, owner_name, item, reason, created_at) "
                                            + "VALUES (?, ?, ?, ?, ?, ?)",
                                    claim.id(), claim.ownerId().toString(), claim.ownerName(),
                                    claim.itemData(), claim.reason(), claim.createdAt())
                            .handle((changed, error) -> error)
                            .thenCompose(error -> {
                                if (error == null) {
                                    return CompletableFuture.completedFuture(null);
                                }
                                return database.queryOne("SELECT id FROM " + claimsTable + " WHERE id = ?",
                                                row -> row.getString("id"), claim.id())
                                        .thenCompose(existing -> existing.isPresent()
                                                ? CompletableFuture.completedFuture(null)
                                                : CompletableFuture.failedFuture(unwrap(error)));
                            });
                }));
    }

    public CompletableFuture<List<AuctionClaim>> claimsForOwner(UUID ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        return afterSchema(() -> database.query(
                "SELECT * FROM " + claimsTable + " WHERE owner_uuid = ? ORDER BY created_at ASC, id ASC",
                AuctionStore::mapClaim, ownerId.toString()));
    }

    public CompletableFuture<Boolean> deleteClaim(String id) {
        return updateBool("DELETE FROM " + claimsTable + " WHERE id = ?", id);
    }

    /** Claimable listings (expired/cancelled/broken) that have no claim row yet. */
    public CompletableFuture<List<AuctionListing>> listClaimableWithoutClaim() {
        return afterSchema(() -> database.query(
                "SELECT l.* FROM " + listingsTable + " l LEFT JOIN " + claimsTable + " c ON l.id = c.id "
                        + "WHERE l.status IN " + STATUS_LIST + " AND c.id IS NULL "
                        + "ORDER BY l.created_at ASC, l.id ASC",
                AuctionStore::mapListing));
    }

    // ---- payouts --------------------------------------------------------

    public CompletableFuture<Void> insertPayoutIfAbsent(AuctionPayout payout) {
        Objects.requireNonNull(payout, "payout");
        return afterSchema(() -> database.queryOne(
                        "SELECT id FROM " + payoutsTable + " WHERE id = ?",
                        row -> row.getString("id"), payout.id())
                .thenCompose(found -> {
                    if (found.isPresent()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return database.update(
                                    "INSERT INTO " + payoutsTable
                                            + " (id, owner_uuid, owner_name, amount, reason, created_at) "
                                            + "VALUES (?, ?, ?, ?, ?, ?)",
                                    payout.id(), payout.ownerId().toString(), payout.ownerName(),
                                    payout.amount(), payout.reason(), payout.createdAt())
                            .handle((changed, error) -> error)
                            .thenCompose(error -> {
                                if (error == null) {
                                    return CompletableFuture.completedFuture(null);
                                }
                                return database.queryOne("SELECT id FROM " + payoutsTable + " WHERE id = ?",
                                                row -> row.getString("id"), payout.id())
                                        .thenCompose(existing -> existing.isPresent()
                                                ? CompletableFuture.completedFuture(null)
                                                : CompletableFuture.failedFuture(unwrap(error)));
                            });
                }));
    }

    public CompletableFuture<List<AuctionPayout>> payoutsForOwner(UUID ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        return afterSchema(() -> database.query(
                "SELECT * FROM " + payoutsTable + " WHERE owner_uuid = ? ORDER BY created_at ASC, id ASC",
                AuctionStore::mapPayout, ownerId.toString()));
    }

    public CompletableFuture<Boolean> deletePayout(String id) {
        return updateBool("DELETE FROM " + payoutsTable + " WHERE id = ?", id);
    }

    // ---- helpers --------------------------------------------------------

    private CompletableFuture<Boolean> updateBool(String sql, Object... params) {
        return afterSchema(() -> database.update(sql, params).thenApply(changed -> changed == 1));
    }

    private static AuctionListing mapListing(ResultSet row) throws SQLException {
        String buyer = row.getString("buyer_uuid");
        long sold = row.getLong("sold_at");
        Long soldAt = row.wasNull() ? null : sold;
        return new AuctionListing(
                row.getString("id"),
                UUID.fromString(row.getString("seller_uuid")),
                row.getString("seller_name"),
                row.getString("item"),
                row.getDouble("price"),
                row.getDouble("fee"),
                row.getLong("created_at"),
                row.getLong("expires_at"),
                ListingStatus.valueOf(row.getString("status")),
                buyer == null ? null : UUID.fromString(buyer),
                row.getString("buyer_name"),
                soldAt);
    }

    private static AuctionClaim mapClaim(ResultSet row) throws SQLException {
        return new AuctionClaim(
                row.getString("id"),
                UUID.fromString(row.getString("owner_uuid")),
                row.getString("owner_name"),
                row.getString("item"),
                row.getString("reason"),
                row.getLong("created_at"));
    }

    private static AuctionPayout mapPayout(ResultSet row) throws SQLException {
        return new AuctionPayout(
                row.getString("id"),
                UUID.fromString(row.getString("owner_uuid")),
                row.getString("owner_name"),
                row.getDouble("amount"),
                row.getString("reason"),
                row.getLong("created_at"));
    }

    static String truncateName(String name, UUID fallback) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            value = fallback.toString();
        }
        return value.length() <= 64 ? value : value.substring(0, 64);
    }

    private static Throwable unwrap(Throwable error) {
        if (error instanceof CompletionException completion && completion.getCause() != null) {
            return completion.getCause();
        }
        return error;
    }
}
