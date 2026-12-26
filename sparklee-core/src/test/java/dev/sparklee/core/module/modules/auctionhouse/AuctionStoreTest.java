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

class AuctionStoreTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.store");
    private static final UUID SELLER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BUYER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private AuctionStore store;

    @BeforeEach
    void setUp() throws Exception {
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new AuctionStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private static AuctionListing listing(String id, ListingStatus status, long createdAt, long expiresAt) {
        return new AuctionListing(id, SELLER, "Seller", "item-data", 100.0, 2.0, createdAt, expiresAt,
                status, null, null, null);
    }

    @Test
    void usesPrefixedTablesAndRoundTripsListings() throws Exception {
        assertEquals("sparklee_auctionhouse_listings", store.listingsTable());
        assertEquals("sparklee_auctionhouse_claims", store.claimsTable());
        assertEquals("sparklee_auctionhouse_payouts", store.payoutsTable());

        AuctionListing active = listing("a", ListingStatus.ACTIVE, 1000, 5000);
        await(store.insertListing(active));
        assertEquals(active, await(store.findListing("a")).orElseThrow());
        assertTrue(await(store.findListing("missing")).isEmpty());

        AuctionListing expiredAt = listing("b", ListingStatus.ACTIVE, 2000, 500);
        await(store.insertListing(expiredAt));
        await(store.insertListing(listing("c", ListingStatus.PENDING, 1500, 5000)));

        assertEquals(List.of("a"), await(store.listActive(1001, 10, 0)).stream().map(AuctionListing::id).toList());
        assertEquals(1, await(store.countBuyable(1001)));
        assertEquals(0, await(store.countBuyable(5000)), "expires_at is exclusive");
        assertEquals(2, await(store.countActiveListings(SELLER, 1001)));
        assertEquals(1, await(store.countActiveListings(SELLER, 6000)),
                "expired ACTIVE rows do not count, non-ACTIVE in-flight rows do");
        assertEquals(0, await(store.countActiveListings(OTHER, 1000)));
    }

    @Test
    void paginatesNewestFirst() throws Exception {
        await(store.insertListing(listing("old", ListingStatus.ACTIVE, 100, 9000)));
        await(store.insertListing(listing("mid", ListingStatus.ACTIVE, 200, 9000)));
        await(store.insertListing(listing("new", ListingStatus.ACTIVE, 300, 9000)));

        assertEquals(3, await(store.countBuyable(500)));
        assertEquals(List.of("new", "mid"), await(store.listActive(500, 2, 0)).stream()
                .map(AuctionListing::id).toList());
        assertEquals(List.of("old"), await(store.listActive(500, 2, 2)).stream()
                .map(AuctionListing::id).toList());
    }

    @Test
    void purchaseClaimIsConditionalAndExclusive() throws Exception {
        await(store.insertListing(listing("a", ListingStatus.ACTIVE, 1000, 5000)));

        assertFalse(await(store.claimForBuyer("a", BUYER, "Buyer", 6000)), "expired listing cannot be claimed");
        assertFalse(await(store.claimForBuyer("a", SELLER, "Seller", 2000)), "seller cannot buy own listing");
        assertTrue(await(store.claimForBuyer("a", BUYER, "Buyer", 2000)));
        assertFalse(await(store.claimForBuyer("a", OTHER, "Other", 2000)),
                "only the first buyer may claim the row");

        AuctionListing reserved = await(store.findListing("a")).orElseThrow();
        assertEquals(ListingStatus.RESERVED, reserved.status());
        assertEquals(BUYER, reserved.buyerId());
        assertEquals("Buyer", reserved.buyerName());
        assertNull(reserved.soldAt());

        assertTrue(await(store.markPaid("a", BUYER, 2100)));
        assertFalse(await(store.markPaid("a", BUYER, 2200)), "PAID cannot be marked paid again");
        AuctionListing paid = await(store.findListing("a")).orElseThrow();
        assertEquals(ListingStatus.PAID, paid.status());
        assertEquals(2100L, paid.soldAt());

        assertTrue(await(store.markSold("a", BUYER, 2300)));
        assertFalse(await(store.cancelListing("a", SELLER)), "a sold listing cannot be cancelled");
        assertFalse(await(store.claimForBuyer("a", OTHER, "Other", 2400)));
        AuctionListing sold = await(store.findListing("a")).orElseThrow();
        assertEquals(ListingStatus.SOLD, sold.status());
        assertEquals(2300L, sold.soldAt());
    }

    @Test
    void failuresRevertReservationsAndPaidRows() throws Exception {
        await(store.insertListing(listing("r", ListingStatus.ACTIVE, 1000, 5000)));
        assertTrue(await(store.claimForBuyer("r", BUYER, "Buyer", 2000)));
        assertFalse(await(store.revertReserved("r", OTHER)));
        assertTrue(await(store.revertReserved("r", BUYER)));
        AuctionListing reverted = await(store.findListing("r")).orElseThrow();
        assertEquals(ListingStatus.ACTIVE, reverted.status());
        assertNull(reverted.buyerId());
        assertNull(reverted.buyerName());

        assertTrue(await(store.claimForBuyer("r", BUYER, "Buyer", 2000)));
        assertTrue(await(store.markPaid("r", BUYER, 2100)));
        assertTrue(await(store.revertPaid("r", BUYER)));
        assertEquals(ListingStatus.ACTIVE, await(store.findListing("r")).orElseThrow().status());
        assertEquals(1, await(store.countActiveListings(SELLER, 2200)));

        // Paid row with a broken item becomes BROKEN via a conditional update.
        assertTrue(await(store.claimForBuyer("r", BUYER, "Buyer", 2000)));
        assertTrue(await(store.markPaid("r", BUYER, 2100)));
        assertTrue(await(store.markBrokenPaid("r", BUYER)));
        assertEquals(ListingStatus.BROKEN, await(store.findListing("r")).orElseThrow().status());
    }

    @Test
    void cancelAndExpiryAreConditionalOnSellerAndDeadline() throws Exception {
        await(store.insertListing(listing("c", ListingStatus.ACTIVE, 1000, 5000)));

        assertFalse(await(store.cancelListing("c", OTHER)), "non-owner cannot cancel");
        assertTrue(await(store.cancelListing("c", SELLER)));
        assertFalse(await(store.cancelListing("c", SELLER)), "cancelling twice is rejected");
        assertFalse(await(store.expireListing("c", 9000)), "cancelled row cannot expire");
        assertEquals(ListingStatus.CANCELLED, await(store.findListing("c")).orElseThrow().status());

        await(store.insertListing(listing("e", ListingStatus.ACTIVE, 1000, 5000)));
        assertTrue(await(store.listExpiredActive(4999, 10)).isEmpty(), "not due before expires_at");
        assertFalse(await(store.expireListing("e", 4999)), "not due yet");
        assertEquals(List.of("e"), await(store.listExpiredActive(5000, 10)).stream()
                .map(AuctionListing::id).toList());
        assertTrue(await(store.expireListing("e", 5000)));
        assertEquals(ListingStatus.EXPIRED, await(store.findListing("e")).orElseThrow().status());
        assertFalse(await(store.expireListing("e", 6000)));
    }

    @Test
    void pendingAndRecoveryTransitionsAreAtomic() throws Exception {
        await(store.insertListing(listing("p", ListingStatus.PENDING, 1000, 5000)));
        assertTrue(await(store.activateListing("p")));
        assertFalse(await(store.activateListing("p")));
        assertEquals(ListingStatus.ACTIVE, await(store.findListing("p")).orElseThrow().status());
        assertFalse(await(store.deletePending("p")));

        await(store.insertListing(listing("p2", ListingStatus.PENDING, 1000, 5000)));
        assertTrue(await(store.deletePending("p2")));
        assertTrue(await(store.findListing("p2")).isEmpty());

        await(store.insertListing(listing("rp", ListingStatus.PENDING, 1000, 5000)));
        assertTrue(await(store.recoverPendingAsCancelled("rp")));
        assertFalse(await(store.recoverPendingAsCancelled("rp")));
        assertEquals(ListingStatus.CANCELLED, await(store.findListing("rp")).orElseThrow().status());

        await(store.insertListing(listing("rr", ListingStatus.ACTIVE, 1000, 5000)));
        assertTrue(await(store.claimForBuyer("rr", BUYER, "Buyer", 2000)));
        assertTrue(await(store.recoverReservedAsActive("rr")));
        assertFalse(await(store.recoverReservedAsActive("rr")));
        assertEquals(ListingStatus.ACTIVE, await(store.findListing("rr")).orElseThrow().status());
        assertNull(await(store.findListing("rr")).orElseThrow().buyerId());

        await(store.insertListing(listing("paidA", ListingStatus.ACTIVE, 1000, 5000)));
        assertTrue(await(store.claimForBuyer("paidA", BUYER, "Buyer", 2000)));
        assertTrue(await(store.markPaid("paidA", BUYER, 2100)));
        assertTrue(await(store.recoverPaidAsActive("paidA", BUYER)));
        assertEquals(ListingStatus.ACTIVE, await(store.findListing("paidA")).orElseThrow().status());

        await(store.insertListing(listing("paidB", ListingStatus.ACTIVE, 1000, 5000)));
        assertTrue(await(store.claimForBuyer("paidB", BUYER, "Buyer", 2000)));
        assertTrue(await(store.markPaid("paidB", BUYER, 2100)));
        assertTrue(await(store.recoverPaidAsExpired("paidB", BUYER)));
        assertEquals(ListingStatus.EXPIRED, await(store.findListing("paidB")).orElseThrow().status());
    }

    @Test
    void claimsAndPayoutsAreIdempotentAndReconcileMissingClaims() throws Exception {
        AuctionClaim claim = new AuctionClaim("l1", SELLER, "Seller", "item", "EXPIRED", 1234);
        await(store.insertClaimIfAbsent(claim));
        await(store.insertClaimIfAbsent(claim));
        assertEquals(List.of(claim), await(store.claimsForOwner(SELLER)));
        assertTrue(await(store.claimsForOwner(BUYER)).isEmpty());
        assertTrue(await(store.deleteClaim("l1")));
        assertFalse(await(store.deleteClaim("l1")));

        AuctionPayout payout = new AuctionPayout("sale-l1", SELLER, "Seller", 90.5, "SALE", 1234);
        await(store.insertPayoutIfAbsent(payout));
        await(store.insertPayoutIfAbsent(payout));
        assertEquals(List.of(payout), await(store.payoutsForOwner(SELLER)));
        assertTrue(await(store.deletePayout("sale-l1")));
        assertFalse(await(store.deletePayout("sale-l1")));

        await(store.insertListing(listing("expired", ListingStatus.EXPIRED, 1000, 2000)));
        await(store.insertListing(listing("cancelled", ListingStatus.CANCELLED, 1000, 2000)));
        await(store.insertListing(listing("broken", ListingStatus.BROKEN, 1000, 2000)));
        await(store.insertListing(listing("active", ListingStatus.ACTIVE, 1000, 9000)));
        await(store.insertListing(listing("sold", ListingStatus.SOLD, 1000, 9000)));
        List<String> missing = await(store.listClaimableWithoutClaim()).stream()
                .map(AuctionListing::id).toList();
        assertEquals(List.of("broken", "cancelled", "expired"), missing);

        await(store.insertClaimIfAbsent(new AuctionClaim("expired", SELLER, "Seller", "item", "EXPIRED", 1)));
        assertEquals(List.of("broken", "cancelled"), await(store.listClaimableWithoutClaim()).stream()
                .map(AuctionListing::id).toList());
    }
}
