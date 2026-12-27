package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.database.DatabaseService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Async database access for the auction house: listings, item claims, queued
 * payouts, archives, stats, logs and notifications. Every method waits for the
 * schema first. Schema creation is idempotent and upgrades v1 tables in place:
 * new columns are appended with safe defaults, so existing rows survive with
 * currency {@code money}, zero tax and category {@code other}.
 *
 * <p>State changes that decide an ownership race (buy, cancel, expire, paid,
 * sold, claim/payout leases) are single conditional UPDATE statements, so
 * only one caller or server can win.
 */
public final class AuctionStore {

    public static final int SCHEMA_VERSION = 2;
    private static final String STATUS_LIST = "('EXPIRED','CANCELLED','BROKEN')";

    /** Additive stat change applied atomically per player and currency. */
    public record StatsDelta(int listed, int sold, int bought, int cancelled, int expired, double earned, double spent) {
    }

    private final DatabaseService database;
    private final String listingsTable;
    private final String claimsTable;
    private final String payoutsTable;
    private final String schemaTable;
    private final String archiveTable;
    private final String logsTable;
    private final String statsTable;
    private final String notificationsTable;
    private final CompletableFuture<Void> schema;

    public AuctionStore(DatabaseService database) {
        this.database = Objects.requireNonNull(database, "database");
        this.listingsTable = database.table("auctionhouse", "listings");
        this.claimsTable = database.table("auctionhouse", "claims");
        this.payoutsTable = database.table("auctionhouse", "payouts");
        this.schemaTable = database.table("auctionhouse", "schema");
        this.archiveTable = database.table("auctionhouse", "archive");
        this.logsTable = database.table("auctionhouse", "logs");
        this.statsTable = database.table("auctionhouse", "stats");
        this.notificationsTable = database.table("auctionhouse", "notifications");
        this.schema = migrate();
    }

    public String listingsTable() { return listingsTable; }
    public String claimsTable() { return claimsTable; }
    public String payoutsTable() { return payoutsTable; }
    public String schemaTable() { return schemaTable; }
    public String archiveTable() { return archiveTable; }
    public String logsTable() { return logsTable; }
    public String statsTable() { return statsTable; }
    public String notificationsTable() { return notificationsTable; }

    public CompletableFuture<Void> ready() {
        return schema;
    }

    private CompletableFuture<Void> migrate() {
        List<String> creates = List.of(
                "CREATE TABLE IF NOT EXISTS " + schemaTable + " ("
                        + "k VARCHAR(64) NOT NULL PRIMARY KEY, v VARCHAR(128) NOT NULL)",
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
                        + "sold_at BIGINT, "
                        + "currency_id VARCHAR(32) NOT NULL DEFAULT 'money', "
                        + "tax DOUBLE NOT NULL DEFAULT 0, "
                        + "category VARCHAR(32) NOT NULL DEFAULT 'other', "
                        + "search_text MEDIUMTEXT, "
                        + "preview_data MEDIUMTEXT, "
                        + "rarity INT NOT NULL DEFAULT 0, "
                        + "updated_at BIGINT NOT NULL DEFAULT 0, "
                        + "claim_settled INT NOT NULL DEFAULT 0)",
                "CREATE TABLE IF NOT EXISTS " + claimsTable + " ("
                        + "id VARCHAR(36) NOT NULL PRIMARY KEY, "
                        + "owner_uuid VARCHAR(36) NOT NULL, "
                        + "owner_name VARCHAR(64) NOT NULL, "
                        + "item MEDIUMTEXT NOT NULL, "
                        + "reason VARCHAR(32) NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "claimed_by VARCHAR(64), "
                        + "claim_expires_at BIGINT)",
                "CREATE TABLE IF NOT EXISTS " + payoutsTable + " ("
                        + "id VARCHAR(64) NOT NULL PRIMARY KEY, "
                        + "owner_uuid VARCHAR(36) NOT NULL, "
                        + "owner_name VARCHAR(64) NOT NULL, "
                        + "amount DOUBLE NOT NULL, "
                        + "reason VARCHAR(32) NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "currency_id VARCHAR(32) NOT NULL DEFAULT 'money', "
                        + "claimed_by VARCHAR(64), "
                        + "claim_expires_at BIGINT, "
                        + "settled INT NOT NULL DEFAULT 0)",
                "CREATE TABLE IF NOT EXISTS " + archiveTable + " ("
                        + "id VARCHAR(96) NOT NULL PRIMARY KEY, "
                        + "listing_id VARCHAR(64) NOT NULL, "
                        + "owner_uuid VARCHAR(36) NOT NULL, "
                        + "owner_name VARCHAR(64) NOT NULL, "
                        + "item MEDIUMTEXT NOT NULL, "
                        + "currency_id VARCHAR(32) NOT NULL DEFAULT 'money', "
                        + "reason VARCHAR(32) NOT NULL, "
                        + "archived_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + logsTable + " ("
                        + "id VARCHAR(64) NOT NULL PRIMARY KEY, "
                        + "actor_uuid VARCHAR(36) NOT NULL, "
                        + "actor_name VARCHAR(64) NOT NULL, "
                        + "action VARCHAR(32) NOT NULL, "
                        + "target_id VARCHAR(64), "
                        + "details MEDIUMTEXT, "
                        + "created_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + statsTable + " ("
                        + "player_uuid VARCHAR(36) NOT NULL, "
                        + "currency_id VARCHAR(32) NOT NULL, "
                        + "player_name VARCHAR(64) NOT NULL, "
                        + "listed INT NOT NULL DEFAULT 0, "
                        + "sold INT NOT NULL DEFAULT 0, "
                        + "bought INT NOT NULL DEFAULT 0, "
                        + "cancelled INT NOT NULL DEFAULT 0, "
                        + "expired INT NOT NULL DEFAULT 0, "
                        + "earned DOUBLE NOT NULL DEFAULT 0, "
                        + "spent DOUBLE NOT NULL DEFAULT 0, "
                        + "PRIMARY KEY (player_uuid, currency_id))",
                "CREATE TABLE IF NOT EXISTS " + notificationsTable + " ("
                        + "id VARCHAR(96) NOT NULL PRIMARY KEY, "
                        + "owner_uuid VARCHAR(36) NOT NULL, "
                        + "owner_name VARCHAR(64) NOT NULL, "
                        + "message_key VARCHAR(64) NOT NULL, "
                        + "placeholders MEDIUMTEXT, "
                        + "created_at BIGINT NOT NULL)");

        CompletableFuture<Void> chain = database.migrate("auctionhouse", creates);
        // Upgrade v1 tables in place. Fresh tables already contain the columns,
        // so duplicate-column errors are expected and ignored on both SQLite and MySQL.
        List<String> additions = List.of(
                "ALTER TABLE " + listingsTable + " ADD COLUMN currency_id VARCHAR(32) NOT NULL DEFAULT 'money'",
                "ALTER TABLE " + listingsTable + " ADD COLUMN tax DOUBLE NOT NULL DEFAULT 0",
                "ALTER TABLE " + listingsTable + " ADD COLUMN category VARCHAR(32) NOT NULL DEFAULT 'other'",
                "ALTER TABLE " + listingsTable + " ADD COLUMN search_text MEDIUMTEXT",
                "ALTER TABLE " + listingsTable + " ADD COLUMN preview_data MEDIUMTEXT",
                "ALTER TABLE " + listingsTable + " ADD COLUMN rarity INT NOT NULL DEFAULT 0",
                "ALTER TABLE " + listingsTable + " ADD COLUMN updated_at BIGINT NOT NULL DEFAULT 0",
                "ALTER TABLE " + listingsTable + " ADD COLUMN claim_settled INT NOT NULL DEFAULT 0",
                "ALTER TABLE " + claimsTable + " ADD COLUMN claimed_by VARCHAR(64)",
                "ALTER TABLE " + claimsTable + " ADD COLUMN claim_expires_at BIGINT",
                "ALTER TABLE " + payoutsTable + " ADD COLUMN currency_id VARCHAR(32) NOT NULL DEFAULT 'money'",
                "ALTER TABLE " + payoutsTable + " ADD COLUMN claimed_by VARCHAR(64)",
                "ALTER TABLE " + payoutsTable + " ADD COLUMN claim_expires_at BIGINT",
                "ALTER TABLE " + payoutsTable + " ADD COLUMN settled INT NOT NULL DEFAULT 0");
        for (String ddl : additions) {
            chain = chain.thenCompose(ignored -> database.update(ddl)
                    .handle((changed, error) -> {
                        if (error != null && !isDuplicateColumn(error)) {
                            throw new CompletionException(unwrap(error));
                        }
                        return null;
                    }));
        }
        return chain.thenCompose(ignored -> database.queryOne(
                        "SELECT v FROM " + schemaTable + " WHERE k = 'version'", row -> row.getString("v"))
                .thenCompose(existing -> {
                    String version = String.valueOf(SCHEMA_VERSION);
                    if (existing.isPresent()) {
                        if (existing.get().equals(version)) {
                            return CompletableFuture.completedFuture(null);
                        }
                        return database.update("UPDATE " + schemaTable + " SET v = ? WHERE k = 'version'", version)
                                .thenApply(changed -> null);
                    }
                    return database.update("INSERT INTO " + schemaTable + " (k, v) VALUES ('version', ?)", version)
                            .handle((changed, error) -> {
                                if (error != null) {
                                    // Another server may have inserted the version row first.
                                    return null;
                                }
                                return null;
                            });
                }));
    }

    private static boolean isDuplicateColumn(Throwable error) {
        Throwable cause = unwrap(error);
        String message = cause == null || cause.getMessage() == null ? "" : cause.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("duplicate column") || message.contains("already exists") || message.contains("duplicate column name");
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

    public CompletableFuture<Integer> countAllListings(long now) {
        return afterSchema(() -> database.queryOne(
                        "SELECT COUNT(*) AS total FROM " + listingsTable
                                + " WHERE status IN ('PENDING','RESERVED','PAID')"
                                + " OR (status = 'ACTIVE' AND expires_at > ?)",
                        row -> row.getInt("total"), now)
                .thenApply(found -> found.orElse(0)));
    }

    public CompletableFuture<Void> insertListing(AuctionListing listing) {
        Objects.requireNonNull(listing, "listing");
        return afterSchema(() -> database.update(
                        "INSERT INTO " + listingsTable + " (id, seller_uuid, seller_name, item, price, fee, "
                                + "created_at, expires_at, status, buyer_uuid, buyer_name, sold_at, "
                                + "currency_id, tax, category, search_text, preview_data, rarity, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        listing.id(), listing.sellerId().toString(), listing.sellerName(), listing.itemData(),
                        listing.price(), listing.fee(), listing.createdAt(), listing.expiresAt(), listing.status().name(),
                        listing.buyerId() == null ? null : listing.buyerId().toString(), listing.buyerName(), listing.soldAt(),
                        normalizeCurrency(listing.currencyId()), listing.tax(),
                        listing.category() == null ? AuctionListing.DEFAULT_CATEGORY : listing.category(),
                        listing.searchText(), listing.previewData(), listing.rarity(), listing.updatedAt())
                .thenApply(changed -> null));
    }

    public CompletableFuture<Boolean> activateListing(String id) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'ACTIVE', updated_at = created_at WHERE id = ? AND status = 'PENDING'", id);
    }

    public CompletableFuture<Boolean> activateListing(String id, long now) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'ACTIVE', updated_at = ? WHERE id = ? AND status = 'PENDING'", now, id);
    }

    public CompletableFuture<Boolean> deletePending(String id) {
        return updateBool("DELETE FROM " + listingsTable + " WHERE id = ? AND status = 'PENDING'", id);
    }

    /** Cancels a pending listing whose item never left the seller's hand; no claim is needed or reconciled. */
    public CompletableFuture<Boolean> cancelPendingWithoutClaim(String id) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'CANCELLED', claim_settled = 1 WHERE id = ? AND status = 'PENDING'", id);
    }

    public CompletableFuture<Optional<AuctionListing>> findListing(String id) {
        Objects.requireNonNull(id, "id");
        return afterSchema(() -> database.queryOne(
                "SELECT * FROM " + listingsTable + " WHERE id = ?", AuctionStore::mapListing, id));
    }

    public CompletableFuture<List<AuctionListing>> listActive(long now, int limit, int offset) {
        return listActive(AuctionQuery.defaults(), now, limit, offset);
    }

    public CompletableFuture<List<AuctionListing>> listActive(
            AuctionQuery query, long now, int limit, int offset) {
        Filter filter = browseFilter(query, now);
        String order = orderBy(query.sort());
        List<Object> params = new ArrayList<>(filter.params());
        params.add(limit);
        params.add(offset);
        return afterSchema(() -> database.query(
                "SELECT * FROM " + listingsTable + filter.where() + " ORDER BY " + order + " LIMIT ? OFFSET ?",
                AuctionStore::mapListing, params.toArray()));
    }

    public CompletableFuture<Integer> countBuyable(long now) {
        return countBuyable(AuctionQuery.defaults(), now);
    }

    public CompletableFuture<Integer> countBuyable(AuctionQuery query, long now) {
        Filter filter = browseFilter(query, now);
        return afterSchema(() -> database.queryOne(
                        "SELECT COUNT(*) AS total FROM " + listingsTable + filter.where(),
                        row -> row.getInt("total"), filter.params().toArray())
                .thenApply(found -> found.orElse(0)));
    }

    private Filter browseFilter(AuctionQuery query, long now) {
        AuctionQuery normalized = query == null ? AuctionQuery.defaults() : query;
        StringBuilder where = new StringBuilder(" WHERE status = 'ACTIVE' AND expires_at > ?");
        List<Object> params = new ArrayList<>();
        params.add(now);
        if (!normalized.category().equals("all")) {
            where.append(" AND category = ?");
            params.add(normalized.category());
        }
        if (!normalized.currencyId().isEmpty()) {
            where.append(" AND currency_id = ?");
            params.add(normalized.currencyId());
        }
        if (!normalized.search().isEmpty()) {
            where.append(" AND (LOWER(COALESCE(search_text, '')) LIKE ? OR LOWER(seller_name) LIKE ?)");
            String like = "%" + normalized.search().toLowerCase(Locale.ROOT) + "%";
            params.add(like);
            params.add(like);
        }
        return new Filter(where.toString(), params);
    }

    private static String orderBy(AuctionSort sort) {
        return switch (sort == null ? AuctionSort.NEWEST : sort) {
            case NEWEST -> "created_at DESC, id ASC";
            case OLDEST -> "created_at ASC, id ASC";
            case PRICE_LOW -> "price ASC, created_at DESC, id ASC";
            case PRICE_HIGH -> "price DESC, created_at DESC, id ASC";
            case RARITY -> "rarity DESC, price DESC, created_at DESC, id ASC";
        };
    }

    private record Filter(String where, List<Object> params) {
    }

    public CompletableFuture<List<AuctionListing>> listBySellerActive(UUID sellerId, long now) {
        Objects.requireNonNull(sellerId, "sellerId");
        return afterSchema(() -> database.query(
                "SELECT * FROM " + listingsTable
                        + " WHERE seller_uuid = ? AND (status IN ('PENDING','RESERVED','PAID')"
                        + " OR (status = 'ACTIVE' AND expires_at > ?)) ORDER BY created_at DESC, id ASC",
                AuctionStore::mapListing, sellerId.toString(), now));
    }

    public CompletableFuture<List<AuctionListing>> listSoldForPlayer(UUID playerId, int limit, int offset) {
        Objects.requireNonNull(playerId, "playerId");
        return afterSchema(() -> database.query(
                "SELECT * FROM " + listingsTable
                        + " WHERE status = 'SOLD' AND (seller_uuid = ? OR buyer_uuid = ?)"
                        + " ORDER BY COALESCE(sold_at, created_at) DESC, id DESC LIMIT ? OFFSET ?",
                AuctionStore::mapListing, playerId.toString(), playerId.toString(), limit, offset));
    }

    public CompletableFuture<Integer> countSoldForPlayer(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return afterSchema(() -> database.queryOne(
                        "SELECT COUNT(*) AS total FROM " + listingsTable
                                + " WHERE status = 'SOLD' AND (seller_uuid = ? OR buyer_uuid = ?)",
                        row -> row.getInt("total"), playerId.toString(), playerId.toString())
                .thenApply(found -> found.orElse(0)));
    }

    public CompletableFuture<List<AuctionListing>> listByStatus(ListingStatus status) {
        Objects.requireNonNull(status, "status");
        return afterSchema(() -> database.query(
                "SELECT * FROM " + listingsTable + " WHERE status = ? ORDER BY created_at ASC, id ASC",
                AuctionStore::mapListing, status.name()));
    }

    public CompletableFuture<Boolean> claimForBuyer(String id, UUID buyerId, String buyerName, long now) {
        Objects.requireNonNull(buyerId, "buyerId");
        return updateBool("UPDATE " + listingsTable
                        + " SET status = 'RESERVED', buyer_uuid = ?, buyer_name = ?, sold_at = NULL, updated_at = ? "
                        + "WHERE id = ? AND status = 'ACTIVE' AND expires_at > ? AND seller_uuid <> ?",
                buyerId.toString(), truncateName(buyerName, buyerId), now, id, now, buyerId.toString());
    }

    public CompletableFuture<Boolean> revertReserved(String id, UUID buyerId) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'ACTIVE', buyer_uuid = NULL, buyer_name = NULL, sold_at = NULL "
                + "WHERE id = ? AND status = 'RESERVED' AND buyer_uuid = ?",
                id, buyerId.toString());
    }

    public CompletableFuture<Boolean> revertReserved(String id, UUID buyerId, long now) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'ACTIVE', buyer_uuid = NULL, buyer_name = NULL, sold_at = NULL, updated_at = ? "
                + "WHERE id = ? AND status = 'RESERVED' AND buyer_uuid = ?",
                now, id, buyerId.toString());
    }

    public CompletableFuture<Boolean> markPaid(String id, UUID buyerId, long now) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'PAID', sold_at = ?, updated_at = ? "
                + "WHERE id = ? AND status = 'RESERVED' AND buyer_uuid = ?",
                now, now, id, buyerId.toString());
    }

    public CompletableFuture<Boolean> markSold(String id, UUID buyerId, long now) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'SOLD', sold_at = ?, updated_at = ? "
                + "WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                now, now, id, buyerId.toString());
    }

    public CompletableFuture<Boolean> revertPaid(String id, UUID buyerId) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'ACTIVE', buyer_uuid = NULL, buyer_name = NULL, sold_at = NULL "
                + "WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                id, buyerId.toString());
    }

    public CompletableFuture<Boolean> revertPaid(String id, UUID buyerId, long now) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'ACTIVE', buyer_uuid = NULL, buyer_name = NULL, sold_at = NULL, updated_at = ? "
                + "WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                now, id, buyerId.toString());
    }

    public CompletableFuture<Boolean> markBrokenPaid(String id, UUID buyerId) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'BROKEN' WHERE id = ? AND status = 'PAID' AND buyer_uuid = ?",
                id, buyerId.toString());
    }

    public CompletableFuture<Boolean> markBrokenActive(String id) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'BROKEN' WHERE id = ? AND status = 'ACTIVE'", id);
    }

    public CompletableFuture<Boolean> cancelListing(String id, UUID sellerId) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'CANCELLED' WHERE id = ? AND status = 'ACTIVE' AND seller_uuid = ?",
                id, sellerId.toString());
    }

    public CompletableFuture<Boolean> cancelListing(String id, UUID sellerId, long now) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'CANCELLED', updated_at = ? WHERE id = ? AND status = 'ACTIVE' AND seller_uuid = ?",
                now, id, sellerId.toString());
    }

    public CompletableFuture<Boolean> adminCancelListing(String id, long now) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'CANCELLED', updated_at = ? WHERE id = ? AND status = 'ACTIVE'",
                now, id);
    }

    public CompletableFuture<Boolean> expireListing(String id, long now) {
        return updateBool("UPDATE " + listingsTable
                + " SET status = 'EXPIRED', updated_at = ? WHERE id = ? AND status = 'ACTIVE' AND expires_at <= ?",
                now, id, now);
    }

    public CompletableFuture<List<AuctionListing>> listExpiredActive(long now, int limit) {
        return afterSchema(() -> database.query(
                "SELECT * FROM " + listingsTable
                        + " WHERE status = 'ACTIVE' AND expires_at <= ? ORDER BY created_at ASC, id ASC LIMIT ?",
                AuctionStore::mapListing, now, limit));
    }

    /** Deletes a listing row for an explicit admin delete; archive/claim happens in the service. */
    public CompletableFuture<Boolean> deleteListing(String id) {
        return updateBool("DELETE FROM " + listingsTable + " WHERE id = ?", id);
    }

    /**
     * Deletes a listing only after it is no longer PENDING/RESERVED/PAID, so an
     * admin delete can never pull a row out from under an in-flight purchase.
     */
    public CompletableFuture<Boolean> deleteListingIfSettled(String id) {
        return updateBool("DELETE FROM " + listingsTable
                + " WHERE id = ? AND status NOT IN ('PENDING','RESERVED','PAID')", id);
    }

    /** Whether the item claim for a listing has already been handed to its owner. */
    public CompletableFuture<Boolean> isClaimSettled(String listingId) {
        return afterSchema(() -> database.queryOne(
                        "SELECT claim_settled FROM " + listingsTable + " WHERE id = ?",
                        row -> row.getInt("claim_settled") != 0, listingId)
                .thenApply(found -> found.orElse(false)));
    }

    /**
     * Marks a claimable listing's item as handed over so reconciliation never
     * recreates its claim. Already-settled rows are idempotent successes, and
     * drivers that report only changed rows still count as success.
     */
    public CompletableFuture<Boolean> markClaimSettled(String listingId) {
        return afterSchema(() -> database.update(
                        "UPDATE " + listingsTable + " SET claim_settled = 1 WHERE id = ?", listingId)
                .thenCompose(changed -> {
                    if (changed == 1) {
                        return CompletableFuture.completedFuture(true);
                    }
                    return database.queryOne(
                            "SELECT claim_settled FROM " + listingsTable + " WHERE id = ?",
                            row -> row.getInt("claim_settled") != 0, listingId)
                            // Orphan claims (seeded or legacy rows whose listing was
                            // removed) have nothing for reconciliation to recreate.
                            .thenApply(found -> found.orElse(true));
                }));
    }

    /** Clears the settled marker after a claim row deletion failed and the granted item was rolled back. */
    public CompletableFuture<Boolean> unmarkClaimSettled(String listingId) {
        return updateBool("UPDATE " + listingsTable + " SET claim_settled = 0 WHERE id = ? AND claim_settled = 1", listingId);
    }

    /** Whether the backing database is shared across servers (MySQL/MariaDB). */
    public boolean sharedDatabase() {
        return database.type() != dev.sparklee.core.database.DatabaseType.SQLITE;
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
                "SELECT * FROM " + claimsTable + " WHERE owner_uuid = ? "
                        + "AND (claim_expires_at IS NULL OR claim_expires_at <> ?) "
                        + "ORDER BY created_at ASC, id ASC",
                AuctionStore::mapClaim, ownerId.toString(), Long.MAX_VALUE));
    }

    public CompletableFuture<Optional<AuctionClaim>> findClaim(String id) {
        return afterSchema(() -> database.queryOne(
                "SELECT * FROM " + claimsTable + " WHERE id = ?", AuctionStore::mapClaim, id));
    }

    public CompletableFuture<Boolean> deleteClaim(String id) {
        return updateBool("DELETE FROM " + claimsTable + " WHERE id = ?", id);
    }

    /** Atomically leases one claim to this server; a second server cannot deliver it concurrently. */
    public CompletableFuture<Boolean> leaseClaim(String id, UUID ownerId, String leaseOwner, long now, long until) {
        return updateBool("UPDATE " + claimsTable
                        + " SET claimed_by = ?, claim_expires_at = ? "
                        + "WHERE id = ? AND owner_uuid = ? AND (claimed_by IS NULL OR claim_expires_at <= ?)",
                leaseOwner, until, id, ownerId.toString(), now);
    }

    public CompletableFuture<Boolean> releaseClaimLease(String id, String leaseOwner) {
        return updateBool("UPDATE " + claimsTable
                + " SET claimed_by = NULL, claim_expires_at = NULL WHERE id = ? AND claimed_by = ?",
                id, leaseOwner);
    }

    public CompletableFuture<Boolean> deleteClaimLeased(String id, String leaseOwner) {
        return updateBool("DELETE FROM " + claimsTable + " WHERE id = ? AND claimed_by = ?", id, leaseOwner);
    }

    /**
     * Holds a claim lease forever when its item was granted but the claim row
     * could not be consumed or rolled back, so it can never be granted twice.
     */
    public CompletableFuture<Boolean> lockClaimLease(String id, String leaseOwner) {
        return updateBool("UPDATE " + claimsTable
                        + " SET claim_expires_at = ? WHERE id = ? AND claimed_by = ?",
                Long.MAX_VALUE, id, leaseOwner);
    }

    public CompletableFuture<List<AuctionListing>> listClaimableWithoutClaim() {
        return afterSchema(() -> database.query(
                "SELECT l.* FROM " + listingsTable + " l LEFT JOIN " + claimsTable + " c ON l.id = c.id "
                        + "WHERE l.status IN " + STATUS_LIST + " AND l.claim_settled = 0 AND c.id IS NULL "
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
                                            + " (id, owner_uuid, owner_name, amount, reason, created_at, currency_id) "
                                            + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                                    payout.id(), payout.ownerId().toString(), payout.ownerName(),
                                    payout.amount(), payout.reason(), payout.createdAt(),
                                    normalizeCurrency(payout.currencyId()))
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
                "SELECT * FROM " + payoutsTable + " WHERE owner_uuid = ? AND settled = 0 "
                        + "AND (claim_expires_at IS NULL OR claim_expires_at <> ?) "
                        + "ORDER BY created_at ASC, id ASC",
                AuctionStore::mapPayout, ownerId.toString(), Long.MAX_VALUE));
    }

    public CompletableFuture<Optional<AuctionPayout>> findPayout(String id) {
        return afterSchema(() -> database.queryOne(
                "SELECT * FROM " + payoutsTable + " WHERE id = ?", AuctionStore::mapPayout, id));
    }

    public CompletableFuture<Boolean> deletePayout(String id) {
        return updateBool("DELETE FROM " + payoutsTable + " WHERE id = ?", id);
    }

    public CompletableFuture<Boolean> leasePayout(String id, UUID ownerId, String leaseOwner, long now, long until) {
        return updateBool("UPDATE " + payoutsTable
                        + " SET claimed_by = ?, claim_expires_at = ? "
                        + "WHERE id = ? AND owner_uuid = ? AND settled = 0 "
                        + "AND (claimed_by IS NULL OR claim_expires_at <= ?) "
                        + "AND (claim_expires_at IS NULL OR claim_expires_at <> ?)",
                leaseOwner, until, id, ownerId.toString(), now, Long.MAX_VALUE);
    }

    /**
     * Marks a payout settled after its deposit succeeded. Settled rows never
     * appear in owner queries or lease updates again, so a failed delete can
     * never lead to a second payment when the lease expires.
     */
    public CompletableFuture<Boolean> markPayoutSettled(String id, String leaseOwner, long now) {
        return updateBool("UPDATE " + payoutsTable
                        + " SET settled = 1, claim_expires_at = ? "
                        + "WHERE id = ? AND claimed_by = ? AND settled = 0",
                now + 1, id, leaseOwner);
    }

    public CompletableFuture<Boolean> releasePayoutLease(String id, String leaseOwner) {
        return updateBool("UPDATE " + payoutsTable
                        + " SET claimed_by = NULL, claim_expires_at = NULL "
                        + "WHERE id = ? AND claimed_by = ? AND settled = 0 "
                        + "AND (claim_expires_at IS NULL OR claim_expires_at <> ?)",
                id, leaseOwner, Long.MAX_VALUE);
    }

    public CompletableFuture<Boolean> deletePayoutLeased(String id, String leaseOwner) {
        return updateBool("DELETE FROM " + payoutsTable + " WHERE id = ? AND claimed_by = ?", id, leaseOwner);
    }

    public CompletableFuture<Boolean> deleteSettledPayout(String id) {
        return updateBool("DELETE FROM " + payoutsTable + " WHERE id = ? AND settled = 1", id);
    }

    /**
     * Holds a lease forever for a payout that was paid but whose settled flag
     * could not be persisted. It stays out of owner queries and expired-lease
     * cleanup so the same payout can never be deposited twice.
     */
    public CompletableFuture<Boolean> lockPayoutLease(String id, String leaseOwner) {
        return updateBool("UPDATE " + payoutsTable
                        + " SET claim_expires_at = ? WHERE id = ? AND claimed_by = ? AND settled = 0",
                Long.MAX_VALUE, id, leaseOwner);
    }

    public CompletableFuture<Void> clearExpiredLeases(long now) {
        return afterSchema(() -> database.update(
                        "UPDATE " + claimsTable + " SET claimed_by = NULL, claim_expires_at = NULL "
                                + "WHERE claim_expires_at IS NOT NULL AND claim_expires_at <= ?", now)
                .thenCompose(ignored -> database.update(
                        "DELETE FROM " + payoutsTable
                                + " WHERE settled = 1 AND claim_expires_at IS NOT NULL AND claim_expires_at <= ?",
                        now))
                .thenCompose(ignored -> database.update(
                        "UPDATE " + payoutsTable + " SET claimed_by = NULL, claim_expires_at = NULL "
                                + "WHERE settled = 0 AND claim_expires_at IS NOT NULL AND claim_expires_at <= ?",
                        now))
                .thenApply(changed -> null));
    }

    // ---- archive --------------------------------------------------------

    public CompletableFuture<Void> insertArchiveIfAbsent(AuctionArchive archive) {
        Objects.requireNonNull(archive, "archive");
        return afterSchema(() -> database.queryOne(
                        "SELECT id FROM " + archiveTable + " WHERE id = ?", row -> row.getString("id"), archive.id())
                .thenCompose(found -> {
                    if (found.isPresent()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return database.update(
                                    "INSERT INTO " + archiveTable
                                            + " (id, listing_id, owner_uuid, owner_name, item, currency_id, reason, archived_at)"
                                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                                    archive.id(), archive.listingId(), archive.ownerId().toString(),
                                    archive.ownerName(), archive.itemData(), normalizeCurrency(archive.currencyId()),
                                    archive.reason(), archive.archivedAt())
                            .handle((changed, error) -> error)
                            .thenCompose(error -> error == null ? CompletableFuture.completedFuture(null)
                                    : database.queryOne("SELECT id FROM " + archiveTable + " WHERE id = ?",
                                                    row -> row.getString("id"), archive.id())
                                            .thenCompose(existing -> existing.isPresent()
                                                    ? CompletableFuture.completedFuture(null)
                                                    : CompletableFuture.failedFuture(unwrap(error))));
                }));
    }

    public CompletableFuture<List<AuctionArchive>> listArchive(int limit, int offset) {
        return afterSchema(() -> database.query(
                "SELECT * FROM " + archiveTable + " ORDER BY archived_at DESC, id ASC LIMIT ? OFFSET ?",
                AuctionStore::mapArchive, limit, offset));
    }

    public CompletableFuture<Integer> countArchive() {
        return afterSchema(() -> database.queryOne(
                        "SELECT COUNT(*) AS total FROM " + archiveTable, row -> row.getInt("total"))
                .thenApply(found -> found.orElse(0)));
    }

    public CompletableFuture<Optional<AuctionArchive>> findArchive(String id) {
        return afterSchema(() -> database.queryOne(
                "SELECT * FROM " + archiveTable + " WHERE id = ?", AuctionStore::mapArchive, id));
    }

    public CompletableFuture<Boolean> deleteArchive(String id) {
        return updateBool("DELETE FROM " + archiveTable + " WHERE id = ?", id);
    }

    /** Removes all recovery snapshots for a listing once its item claim has been delivered. */
    public CompletableFuture<Boolean> deleteArchivesForListing(String listingId) {
        return afterSchema(() -> database.update(
                "DELETE FROM " + archiveTable + " WHERE listing_id = ?", listingId)
                .thenApply(changed -> changed > 0));
    }

    // ---- audit logs -----------------------------------------------------

    public CompletableFuture<Void> insertLog(AuctionLogEntry entry) {
        Objects.requireNonNull(entry, "entry");
        return afterSchema(() -> database.update(
                        "INSERT INTO " + logsTable
                                + " (id, actor_uuid, actor_name, action, target_id, details, created_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                        entry.id(), entry.actorId().toString(), entry.actorName(), entry.action(),
                        entry.targetId(), entry.details(), entry.createdAt())
                .thenApply(changed -> null));
    }

    public CompletableFuture<List<AuctionLogEntry>> listLogs(UUID actorFilter, int limit, int offset) {
        if (actorFilter == null) {
            return afterSchema(() -> database.query(
                    "SELECT * FROM " + logsTable + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                    AuctionStore::mapLog, limit, offset));
        }
        return afterSchema(() -> database.query(
                "SELECT * FROM " + logsTable + " WHERE actor_uuid = ? ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                AuctionStore::mapLog, actorFilter.toString(), limit, offset));
    }

    public CompletableFuture<Integer> countLogs(UUID actorFilter) {
        if (actorFilter == null) {
            return afterSchema(() -> database.queryOne(
                            "SELECT COUNT(*) AS total FROM " + logsTable, row -> row.getInt("total"))
                    .thenApply(found -> found.orElse(0)));
        }
        return afterSchema(() -> database.queryOne(
                        "SELECT COUNT(*) AS total FROM " + logsTable + " WHERE actor_uuid = ?",
                        row -> row.getInt("total"), actorFilter.toString())
                .thenApply(found -> found.orElse(0)));
    }

    // ---- stats ----------------------------------------------------------

    public CompletableFuture<List<AuctionStatsRow>> statsForPlayer(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return afterSchema(() -> database.query(
                "SELECT * FROM " + statsTable + " WHERE player_uuid = ? ORDER BY currency_id ASC",
                AuctionStore::mapStats, playerId.toString()));
    }

    public CompletableFuture<Void> addStats(UUID playerId, String playerName, String currencyId, StatsDelta delta) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(delta, "delta");
        String currency = normalizeCurrency(currencyId);
        String name = truncateName(playerName, playerId);
        String updateSql = "UPDATE " + statsTable + " SET player_name = ?, listed = listed + ?, sold = sold + ?, "
                + "bought = bought + ?, cancelled = cancelled + ?, expired = expired + ?, "
                + "earned = earned + ?, spent = spent + ? WHERE player_uuid = ? AND currency_id = ?";
        Object[] updateParams = {name, delta.listed(), delta.sold(), delta.bought(), delta.cancelled(),
                delta.expired(), delta.earned(), delta.spent(), playerId.toString(), currency};
        return afterSchema(() -> database.update(updateSql, updateParams)
                .thenCompose(changed -> {
                    if (changed > 0) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return database.update(
                                    "INSERT INTO " + statsTable
                                            + " (player_uuid, currency_id, player_name, listed, sold, bought, cancelled, expired, earned, spent) "
                                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                                    playerId.toString(), currency, name, delta.listed(), delta.sold(),
                                    delta.bought(), delta.cancelled(), delta.expired(), delta.earned(), delta.spent())
                            .handle((inserted, error) -> error)
                            .thenCompose(error -> error == null ? CompletableFuture.completedFuture(null)
                                    : database.update(updateSql, updateParams).thenApply(rows -> null));
                }));
    }

    // ---- notifications --------------------------------------------------

    public CompletableFuture<Void> insertNotificationIfAbsent(AuctionNotification notification) {
        Objects.requireNonNull(notification, "notification");
        return afterSchema(() -> database.queryOne(
                        "SELECT id FROM " + notificationsTable + " WHERE id = ?",
                        row -> row.getString("id"), notification.id())
                .thenCompose(found -> {
                    if (found.isPresent()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return database.update(
                                    "INSERT INTO " + notificationsTable
                                            + " (id, owner_uuid, owner_name, message_key, placeholders, created_at) "
                                            + "VALUES (?, ?, ?, ?, ?, ?)",
                                    notification.id(), notification.ownerId().toString(), notification.ownerName(),
                                    notification.messageKey(), notification.placeholders(), notification.createdAt())
                            .handle((changed, error) -> null)
                            .thenApply(ignored -> null);
                }));
    }

    public CompletableFuture<List<AuctionNotification>> notificationsForOwner(UUID ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        return afterSchema(() -> database.query(
                "SELECT * FROM " + notificationsTable
                        + " WHERE owner_uuid = ? ORDER BY created_at ASC, id ASC",
                AuctionStore::mapNotification, ownerId.toString()));
    }

    public CompletableFuture<Boolean> deleteNotification(String id) {
        return updateBool("DELETE FROM " + notificationsTable + " WHERE id = ?", id);
    }

    // ---- helpers --------------------------------------------------------

    private CompletableFuture<Boolean> updateBool(String sql, Object... params) {
        return afterSchema(() -> database.update(sql, params).thenApply(changed -> changed == 1));
    }

    private static String normalizeCurrency(String currencyId) {
        return currencyId == null || currencyId.isBlank() ? AuctionListing.DEFAULT_CURRENCY
                : currencyId.trim().toLowerCase(Locale.ROOT);
    }

    private static AuctionListing mapListing(ResultSet row) throws SQLException {
        String buyer = row.getString("buyer_uuid");
        long sold = row.getLong("sold_at");
        Long soldAt = row.wasNull() ? null : sold;
        String currency = row.getString("currency_id");
        String category = row.getString("category");
        long updated = row.getLong("updated_at");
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
                soldAt,
                currency == null ? AuctionListing.DEFAULT_CURRENCY : currency,
                row.getDouble("tax"),
                category == null ? AuctionListing.DEFAULT_CATEGORY : category,
                row.getString("search_text") == null ? "" : row.getString("search_text"),
                row.getString("preview_data"),
                row.getInt("rarity"),
                updated == 0 ? row.getLong("created_at") : updated);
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
        String currency = row.getString("currency_id");
        return new AuctionPayout(
                row.getString("id"),
                UUID.fromString(row.getString("owner_uuid")),
                row.getString("owner_name"),
                row.getDouble("amount"),
                row.getString("reason"),
                row.getLong("created_at"),
                currency == null ? AuctionListing.DEFAULT_CURRENCY : currency);
    }

    private static AuctionArchive mapArchive(ResultSet row) throws SQLException {
        return new AuctionArchive(
                row.getString("id"),
                row.getString("listing_id"),
                UUID.fromString(row.getString("owner_uuid")),
                row.getString("owner_name"),
                row.getString("item"),
                row.getString("currency_id"),
                row.getString("reason"),
                row.getLong("archived_at"));
    }

    private static AuctionLogEntry mapLog(ResultSet row) throws SQLException {
        return new AuctionLogEntry(
                row.getString("id"),
                UUID.fromString(row.getString("actor_uuid")),
                row.getString("actor_name"),
                row.getString("action"),
                row.getString("target_id"),
                row.getString("details"),
                row.getLong("created_at"));
    }

    private static AuctionStatsRow mapStats(ResultSet row) throws SQLException {
        return new AuctionStatsRow(
                row.getString("currency_id"),
                row.getInt("listed"),
                row.getInt("sold"),
                row.getInt("bought"),
                row.getInt("cancelled"),
                row.getInt("expired"),
                row.getDouble("earned"),
                row.getDouble("spent"));
    }

    private static AuctionNotification mapNotification(ResultSet row) throws SQLException {
        return new AuctionNotification(
                row.getString("id"),
                UUID.fromString(row.getString("owner_uuid")),
                row.getString("owner_name"),
                row.getString("message_key"),
                row.getString("placeholders") == null ? "" : row.getString("placeholders"),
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
