package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionStoreV2Test {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.v2.store");
    private static final UUID SELLER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BUYER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final long START = 1_700_000_000_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private AuctionStore store;

    @BeforeEach
    void setUp() throws Exception {
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new AuctionStore(database);
        await(store.ready());
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    void v1SchemaUpgradesInPlacePreservingRowsAndDefaults() throws Exception {
        Path oldFolder = dataFolder.resolve("v1");
        DatabaseService oldDb = new DatabaseService(oldFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        oldDb.start();
        try {
            String listings = oldDb.table("auctionhouse", "listings");
            String claims = oldDb.table("auctionhouse", "claims");
            String payouts = oldDb.table("auctionhouse", "payouts");
            await(oldDb.migrate("auctionhouse", List.of(
                    "CREATE TABLE " + listings + " (id VARCHAR(36) NOT NULL PRIMARY KEY, "
                            + "seller_uuid VARCHAR(36) NOT NULL, seller_name VARCHAR(64) NOT NULL, "
                            + "item MEDIUMTEXT NOT NULL, price DOUBLE NOT NULL, fee DOUBLE NOT NULL, "
                            + "created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL, status VARCHAR(16) NOT NULL, "
                            + "buyer_uuid VARCHAR(36), buyer_name VARCHAR(64), sold_at BIGINT)",
                    "CREATE TABLE " + claims + " (id VARCHAR(36) NOT NULL PRIMARY KEY, "
                            + "owner_uuid VARCHAR(36) NOT NULL, owner_name VARCHAR(64) NOT NULL, "
                            + "item MEDIUMTEXT NOT NULL, reason VARCHAR(32) NOT NULL, created_at BIGINT NOT NULL)",
                    "CREATE TABLE " + payouts + " (id VARCHAR(64) NOT NULL PRIMARY KEY, "
                            + "owner_uuid VARCHAR(36) NOT NULL, owner_name VARCHAR(64) NOT NULL, "
                            + "amount DOUBLE NOT NULL, reason VARCHAR(32) NOT NULL, created_at BIGINT NOT NULL)")));
            String item = ItemCodec.encode(new dev.sparklee.core.testsupport.StubItem("legacy", 2));
            await(oldDb.update("INSERT INTO " + listings + " (id, seller_uuid, seller_name, item, price, fee, "
                            + "created_at, expires_at, status, buyer_uuid, buyer_name, sold_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    "legacy-listing", SELLER.toString(), "Seller", item, 100.0, 2.0, START, START + 1000,
                    "ACTIVE", null, null, null));
            await(oldDb.update("INSERT INTO " + claims + " (id, owner_uuid, owner_name, item, reason, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?)", "legacy-claim", SELLER.toString(), "Seller", item, "CANCELLED", START));
            await(oldDb.update("INSERT INTO " + payouts + " (id, owner_uuid, owner_name, amount, reason, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?)", "legacy-payout", BUYER.toString(), "Buyer", 12.5, "REFUND", START));

            AuctionStore upgraded = new AuctionStore(oldDb);
            await(upgraded.ready());

            AuctionListing listing = await(upgraded.findListing("legacy-listing")).orElseThrow();
            assertEquals(ListingStatus.ACTIVE, listing.status());
            assertEquals(100.0, listing.price(), 1e-9);
            assertEquals(AuctionListing.DEFAULT_CURRENCY, listing.currencyId());
            assertEquals(0.0, listing.tax(), 1e-9);
            assertEquals(AuctionListing.DEFAULT_CATEGORY, listing.category());
            assertEquals("", listing.searchText());
            assertNull(listing.previewData());
            assertEquals(0, listing.rarity());
            assertEquals(START, listing.updatedAt());

            List<AuctionClaim> ownerClaims = await(upgraded.claimsForOwner(SELLER));
            assertEquals(1, ownerClaims.size());
            assertEquals("legacy-claim", ownerClaims.get(0).id());
            List<AuctionPayout> ownerPayouts = await(upgraded.payoutsForOwner(BUYER));
            assertEquals(1, ownerPayouts.size());
            assertEquals(AuctionListing.DEFAULT_CURRENCY, ownerPayouts.get(0).currencyId());
            assertEquals(12.5, ownerPayouts.get(0).amount(), 1e-9);
            assertFalse(await(upgraded.isClaimSettled("legacy-listing")));
            assertTrue(await(upgraded.listClaimableWithoutClaim()).stream()
                    .noneMatch(row -> row.id().equals("legacy-listing")), "active legacy listing is not claimable");
            await(oldDb.update("UPDATE " + listings + " SET status = 'CANCELLED' WHERE id = ?", "legacy-listing"));
            assertTrue(await(upgraded.listClaimableWithoutClaim()).stream()
                    .anyMatch(row -> row.id().equals("legacy-listing")), "cancelled legacy listing can reconcile its claim");

            // Schema version row is 2 and later v2 tables exist.
            assertEquals(2, (int) await(oldDb.queryOne(
                    "SELECT v FROM " + upgraded.schemaTable() + " WHERE k = 'version'",
                    row -> Integer.parseInt(row.getString("v")))).orElseThrow());
            await(upgraded.insertLog(new AuctionLogEntry("log-1", SELLER, "Seller", "LISTING", "legacy-listing",
                    "price=100.0;currency=money", START)));
            assertEquals(1, await(upgraded.countLogs(null)));
            await(upgraded.insertArchiveIfAbsent(new AuctionArchive("deleted-legacy-listing", "legacy-listing",
                    SELLER, "Seller", item, "money", "DELETED", START)));
            assertEquals(1, await(upgraded.countArchive()));
            await(upgraded.addStats(SELLER, "Seller", "money", new AuctionStore.StatsDelta(1, 0, 0, 0, 0, 0, 0)));
            assertEquals(1, await(upgraded.statsForPlayer(SELLER)).size());

            // Running migration again is idempotent and keeps rows.
            AuctionStore again = new AuctionStore(oldDb);
            await(again.ready());
            assertTrue(await(again.findListing("legacy-listing")).isPresent());
        } finally {
            oldDb.close();
        }
    }

    @Test
    void claimsAreLeasedAtomicallyAndExpiredLeasesCanBeRecovered() throws Exception {
        AuctionClaim claim = new AuctionClaim("c1", SELLER, "Seller", "item", "EXPIRED", START);
        await(store.insertClaimIfAbsent(claim));
        assertEquals(1, await(store.claimsForOwner(SELLER)).size());

        assertFalse(await(store.leaseClaim("c1", BUYER, "server-a", START, START + 100)),
                "wrong owner cannot lease");
        assertTrue(await(store.leaseClaim("c1", SELLER, "server-a", START, START + 100)));
        assertFalse(await(store.leaseClaim("c1", SELLER, "server-b", START + 50, START + 150)),
                "an active lease blocks another server");
        assertTrue(await(store.releaseClaimLease("c1", "server-b")) == false,
                "only the lease owner can release");
        assertTrue(await(store.releaseClaimLease("c1", "server-a")));
        assertTrue(await(store.leaseClaim("c1", SELLER, "server-b", START + 60, START + 160)));
        await(store.clearExpiredLeases(START + 150));
        assertFalse(await(store.leaseClaim("c1", SELLER, "server-c", START + 150, START + 250)),
                "lease is still active before expiry");
        await(store.clearExpiredLeases(START + 160));
        assertTrue(await(store.leaseClaim("c1", SELLER, "server-c", START + 160, START + 260)),
                "expired lease is cleared and re-leasable");
        assertFalse(await(store.deleteClaimLeased("c1", "server-a")));
        assertTrue(await(store.deleteClaimLeased("c1", "server-c")));
        assertTrue(await(store.claimsForOwner(SELLER)).isEmpty());
    }

    @Test
    void lockedClaimLeaseIsHiddenAndNeverReleasable() throws Exception {
        await(store.insertListing(new AuctionListing("l1", SELLER, "Seller", "item", 10, 0,
                START, START + 1000, ListingStatus.CANCELLED, null, null, null)));
        await(store.insertClaimIfAbsent(new AuctionClaim("l1", SELLER, "Seller", "item", "CANCELLED", START)));
        assertTrue(await(store.leaseClaim("l1", SELLER, "server-a", START, START + 100)));
        assertTrue(await(store.lockClaimLease("l1", "server-a")));
        assertTrue(await(store.claimsForOwner(SELLER)).isEmpty(), "locked orphan claim is hidden from owner");
        assertTrue(await(store.findClaim("l1")).isPresent(), "row remains for admin inspection");
        await(store.clearExpiredLeases(Long.MAX_VALUE - 1));
        assertFalse(await(store.leaseClaim("l1", SELLER, "server-b", Long.MAX_VALUE - 1, Long.MAX_VALUE)),
                "locked claim can never be leased again");
        assertTrue(await(store.findClaim("l1")).isPresent());
    }

    @Test
    void payoutSettlementExcludesRowFromOwnerAndLeasesEvenIfDeleteFails() throws Exception {
        await(store.insertPayoutIfAbsent(new AuctionPayout("sale-1", SELLER, "Seller", 90.0, "SALE", START, "money")));
        assertEquals(1, await(store.payoutsForOwner(SELLER)).size());
        assertTrue(await(store.leasePayout("sale-1", SELLER, "server-a", START, START + 100)));
        assertFalse(await(store.leasePayout("sale-1", SELLER, "server-b", START + 10, START + 110)));
        assertTrue(await(store.markPayoutSettled("sale-1", "server-a", START)));
        assertTrue(await(store.payoutsForOwner(SELLER)).isEmpty(), "settled payout no longer shown/queued");
        assertFalse(await(store.leasePayout("sale-1", SELLER, "server-b", START + 1000, START + 2000)),
                "settled row can never be leased/payable again");
        assertTrue(await(store.deleteSettledPayout("sale-1")));
        assertTrue(await(store.findPayout("sale-1")).isEmpty());

        // Failed delete leaves a settled row; lease cleanup only deletes it, never resets it.
        await(store.insertPayoutIfAbsent(new AuctionPayout("sale-2", SELLER, "Seller", 50.0, "SALE", START, "money")));
        assertTrue(await(store.leasePayout("sale-2", SELLER, "server-a", START, START + 100)));
        assertTrue(await(store.markPayoutSettled("sale-2", "server-a", START)));
        assertTrue(await(store.payoutsForOwner(SELLER)).isEmpty());
        await(store.clearExpiredLeases(START + 10));
        assertFalse(await(store.leasePayout("sale-2", SELLER, "server-b", START + 10000, START + 20000)));
        assertTrue(await(store.findPayout("sale-2")).isEmpty(), "sweep removes settled row after expiry window");
    }

    @Test
    void lockedPayoutLeaseHidesPaymentForever() throws Exception {
        await(store.insertPayoutIfAbsent(new AuctionPayout("sale-lock", SELLER, "Seller", 75.0, "SALE", START, "money")));
        assertTrue(await(store.leasePayout("sale-lock", SELLER, "server-a", START, START + 100)));
        assertTrue(await(store.lockPayoutLease("sale-lock", "server-a")));
        assertTrue(await(store.payoutsForOwner(SELLER)).isEmpty());
        assertFalse(await(store.releasePayoutLease("sale-lock", "server-a")));
        await(store.clearExpiredLeases(Long.MAX_VALUE - 1));
        assertFalse(await(store.leasePayout("sale-lock", SELLER, "server-b", Long.MAX_VALUE - 1, Long.MAX_VALUE)),
                "locked payout can never be leased again");
        assertTrue(await(store.findPayout("sale-lock")).isPresent());
    }

    @Test
    void statsAggregatePerCurrencyAndArchiveLogsNotificationsRoundTrip() throws Exception {
        await(store.addStats(SELLER, "Seller", "money", new AuctionStore.StatsDelta(1, 0, 0, 0, 0, 0, 0)));
        await(store.addStats(SELLER, "SellerRenamed", "money", new AuctionStore.StatsDelta(0, 1, 0, 0, 0, 95, 0)));
        await(store.addStats(SELLER, "Seller", "gems", new AuctionStore.StatsDelta(0, 0, 1, 0, 0, 0, 10)));
        List<AuctionStatsRow> stats = await(store.statsForPlayer(SELLER));
        assertEquals(2, stats.size());
        AuctionStatsRow money = stats.stream().filter(row -> row.currencyId().equals("money")).findFirst().orElseThrow();
        // Row key is per currency: second delta updates listed=1, sold=1, earned=95.
        assertEquals(1, money.listed());
        assertEquals(1, money.sold());
        assertEquals(95.0, money.earned(), 1e-9);
        assertEquals("SellerRenamed", await(database.queryOne(
                "SELECT player_name FROM " + store.statsTable() + " WHERE player_uuid = ? AND currency_id = 'money'",
                row -> row.getString("player_name"), SELLER.toString())).orElseThrow());
        AuctionStatsRow gems = stats.stream().filter(row -> row.currencyId().equals("gems")).findFirst().orElseThrow();
        assertEquals(1, gems.bought());
        assertEquals(10.0, gems.spent(), 1e-9);

        await(store.insertLog(new AuctionLogEntry("log-a", SELLER, "Seller", "LISTING", "l1", "a", START)));
        await(store.insertLog(new AuctionLogEntry("log-b", BUYER, "Buyer", "BUY", "l1", "b", START + 1)));
        await(store.insertLog(new AuctionLogEntry("log-c", SELLER, "Seller", "CANCEL", "l2", "c", START + 2)));
        assertEquals(3, await(store.countLogs(null)));
        assertEquals(2, await(store.countLogs(SELLER)));
        assertEquals(List.of("log-c", "log-a"), await(store.listLogs(SELLER, 10, 0)).stream()
                .map(AuctionLogEntry::id).toList());
        assertEquals(List.of("log-b"), await(store.listLogs(null, 1, 1)).stream()
                .map(AuctionLogEntry::id).toList());

        AuctionArchive first = new AuctionArchive("deleted-l1", "l1", SELLER, "Seller", "item", "money", "DELETED", START);
        AuctionArchive second = new AuctionArchive("sold-l2", "l2", BUYER, "Buyer", "item2", "gems", "SOLD", START + 5);
        await(store.insertArchiveIfAbsent(first));
        await(store.insertArchiveIfAbsent(first));
        await(store.insertArchiveIfAbsent(second));
        assertEquals(2, await(store.countArchive()));
        assertEquals("sold-l2", await(store.listArchive(1, 0)).get(0).id());
        assertTrue(await(store.deleteArchivesForListing("l1")));
        assertEquals(1, await(store.countArchive()));
        assertTrue(await(store.deleteArchive("sold-l2")));

        AuctionNotification notification = new AuctionNotification("n1", SELLER, "Seller", "notify.expired",
                "item=x", START);
        await(store.insertNotificationIfAbsent(notification));
        await(store.insertNotificationIfAbsent(notification));
        assertEquals(List.of(notification), await(store.notificationsForOwner(SELLER)));
        assertTrue(await(store.deleteNotification("n1")));
        assertTrue(await(store.notificationsForOwner(SELLER)).isEmpty());
    }
}
