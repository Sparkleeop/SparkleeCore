package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionV2FailureTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.v2.failure");
    private static final long START = 1_700_000_000_000L;
    private static final long HOUR = 3_600_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private TestScheduler scheduler;
    private AuctionStore store;
    private FakeEconomy money;
    private EconomyService economy;
    private AtomicLong clock;
    private List<Player> online;
    private AuctionHouseConfig config;
    private AuctionService service;

    @BeforeEach
    void setUp() throws Exception {
        scheduler = new TestScheduler();
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), scheduler);
        database.start();
        store = new AuctionStore(database);
        await(store.ready());
        money = new FakeEconomy();
        economy = new EconomyService();
        economy.publish(money);
        clock = new AtomicLong(START);
        online = new ArrayList<>();
        Map<String, CurrencySettings> currencies = new LinkedHashMap<>();
        currencies.put("money", new CurrencySettings("money", true, "shared", "Coins", "", 2, 1_000_000,
                48, 0, 0, 0, 0));
        config = new AuctionHouseConfig(1_000_000.0, 10, 0.0, 0.0, 48, 0.0, 0, Map.of(),
                "money", currencies, true, AuctionHouseConfig.defaultCategories(), BlacklistSettings.disabled(),
                WebhookSettings.defaults(), AnnouncementSettings.defaults(),
                AuctionHouseConfig.defaultGuiIcons(), FormattingSettings.defaults(), SyncSettings.defaults());
        service = new AuctionService(store, CurrencyRegistry.from(config, economy, database, LOGGER),
                scheduler, config, LOGGER, clock::get, () -> online, null, null, null);
        await(service.recover());
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private void trigger(String name, String body) throws Exception {
        await(database.update("CREATE TRIGGER " + name + " " + body));
    }

    private void dropTrigger(String name) throws Exception {
        await(database.update("DROP TRIGGER IF EXISTS " + name));
    }

    private AuctionListing insertClaimable(String id, UUID seller, String tag) throws Exception {
        String item = ItemCodec.encode(new StubItem(tag, 1));
        AuctionListing listing = new AuctionListing(id, seller, "Seller", item, 10, 0, START,
                START + HOUR, ListingStatus.CANCELLED, null, null, null, "money", 0, "other", tag,
                null, 0, START);
        await(store.insertListing(listing));
        await(store.insertClaimIfAbsent(new AuctionClaim(id, seller, "Seller", item, "CANCELLED", START)));
        return listing;
    }

    @Test
    void markSoldFailureRollsBackGrantedItemAndQueuesDeterministicRefund() throws Exception {
        FakePlayer seller = new FakePlayer("Seller");
        FakePlayer buyer = new FakePlayer("Buyer");
        money.set(seller.id(), 1000).set(buyer.id(), 10_000);
        seller.mainHand(new StubItem("sword", 1));
        AuctionListing listing = await(service.sell(seller.player(), 100)).listing();
        assertNotNull(listing);
        trigger("fail_mark_sold", "BEFORE UPDATE OF status ON " + store.listingsTable()
                + " WHEN NEW.status = 'SOLD' BEGIN SELECT RAISE(ABORT, 'forced mark sold failure'); END");

        AuctionService.BuyResult failed = await(service.buy(buyer.player(), listing.id()));

        assertEquals(AuctionService.BuyOutcome.ERROR, failed.outcome());
        assertEquals(0, buyer.countTag("sword"), "granted item rolled back");
        assertEquals(9900.0, money.balanceOf(buyer.id()), 1e-9,
                "withdraw happened, refund is queued rather than instantly deposited");
        assertEquals(1000.0, money.balanceOf(seller.id()), 1e-9, "seller never paid before SOLD persisted");
        AuctionListing reverted = await(store.findListing(listing.id())).orElseThrow();
        assertEquals(ListingStatus.ACTIVE, reverted.status());
        assertNull(reverted.buyerId());
        AuctionPayout refund = await(store.findPayout("refund-" + listing.id())).orElseThrow();
        assertEquals(100.0, refund.amount(), 1e-9);
        assertEquals(buyer.id(), refund.ownerId());
        assertEquals("REFUND", refund.reason());
        assertTrue(await(store.payoutsForOwner(seller.id())).isEmpty(), "no seller payout queued");

        dropTrigger("fail_mark_sold");
        AuctionService.ClaimResult claim = await(service.claims(buyer.player()));
        assertEquals(1, claim.payoutsPaid());
        assertEquals(100.0, claim.payoutTotal(), 1e-9);
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9, "buyer made whole exactly once");
        assertTrue(await(store.findPayout("refund-" + listing.id())).isEmpty());

        // The reverted listing can safely be bought again once persistence works.
        AuctionService.BuyResult retried = await(service.buy(buyer.player(), listing.id()));
        assertEquals(AuctionService.BuyOutcome.BOUGHT, retried.outcome(), retried.error());
        assertEquals(1, buyer.countTag("sword"));
        assertEquals(9900.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(1100.0, money.balanceOf(seller.id()), 1e-9);
        assertEquals(0, await(service.claims(buyer.player())).payoutsPaid());
        assertEquals(9900.0, money.balanceOf(buyer.id()), 1e-9);
    }

    @Test
    void payoutSettlementFailureReversesDepositAndRetriesOnNextClaim() throws Exception {
        FakePlayer owner = new FakePlayer("Owner");
        money.set(owner.id(), 0);
        await(store.insertPayoutIfAbsent(new AuctionPayout("sale-settle", owner.id(), "Owner", 75,
                "SALE", START, "money")));
        trigger("fail_payout_settle", "BEFORE UPDATE OF settled ON " + store.payoutsTable()
                + " WHEN NEW.settled = 1 BEGIN SELECT RAISE(ABORT, 'forced settlement failure'); END");

        AuctionService.ClaimResult first = await(service.claims(owner.player()));

        assertEquals(0, first.payoutsPaid());
        assertEquals(0.0, money.balanceOf(owner.id()), 1e-9, "deposit compensated by atomic withdraw");
        AuctionPayout stillQueued = await(store.findPayout("sale-settle")).orElseThrow();
        assertEquals(75.0, stillQueued.amount(), 1e-9);
        assertFalse(await(store.payoutsForOwner(owner.id())).isEmpty(), "payout remains queued for retry");

        dropTrigger("fail_payout_settle");
        AuctionService.ClaimResult second = await(service.claims(owner.player()));
        assertEquals(1, second.payoutsPaid());
        assertEquals(75.0, second.payoutTotal(), 1e-9);
        assertEquals(75.0, money.balanceOf(owner.id()), 1e-9);
        assertTrue(await(store.findPayout("sale-settle")).isEmpty());

        AuctionService.ClaimResult third = await(service.claims(owner.player()));
        assertEquals(0, third.payoutsPaid());
        assertEquals(75.0, money.balanceOf(owner.id()), 1e-9, "never paid twice");
    }

    @Test
    void payoutQuarantineWhenSettlementAndCompensationBothFailPreventsDoublePayment() throws Exception {
        FakePlayer owner = new FakePlayer("Owner");
        money.set(owner.id(), 0);
        await(store.insertPayoutIfAbsent(new AuctionPayout("sale-locked", owner.id(), "Owner", 60,
                "SALE", START, "money")));
        trigger("fail_payout_settle_lock", "BEFORE UPDATE OF settled ON " + store.payoutsTable()
                + " WHEN NEW.settled = 1 BEGIN SELECT RAISE(ABORT, 'forced settlement failure'); END");
        money.failAllWithdraws = true;

        AuctionService.ClaimResult first = await(service.claims(owner.player()));

        assertEquals(1, first.payoutsPaid(), "deposit succeeded, so it is reported once");
        assertEquals(60.0, first.payoutTotal(), 1e-9);
        assertEquals(60.0, money.balanceOf(owner.id()), 1e-9, "deposit succeeded once");
        assertTrue(await(store.payoutsForOwner(owner.id())).isEmpty(), "quarantined payout hidden from owner");
        assertNotNull(await(store.findPayout("sale-locked")).orElse(null));
        assertEquals(2, (int) await(database.queryOne(
                "SELECT settled FROM " + store.payoutsTable() + " WHERE id = 'sale-locked'",
                row -> row.getInt("settled"))).orElseThrow(), "quarantined row keeps state 2");
        await(service.sweep());
        assertNotNull(await(store.findPayout("sale-locked")).orElse(null),
                "settlement cleanup never removes quarantined rows");

        money.failAllWithdraws = false;
        dropTrigger("fail_payout_settle_lock");
        AuctionService.ClaimResult second = await(service.claims(owner.player()));

        assertEquals(0, second.payoutsPaid());
        assertEquals(60.0, money.balanceOf(owner.id()), 1e-9, "no second deposit after quarantine");
        assertTrue(await(store.claimsForOwner(owner.id())).isEmpty());
        assertTrue(await(store.payoutsForOwner(owner.id())).isEmpty(), "still hidden after DB recovers");
    }

    @Test
    void claimSettlementFailureRollsBackGrantedItemAndLeavesClaimQueued() throws Exception {
        FakePlayer seller = new FakePlayer("Seller");
        String id = "claim-settle-failure";
        insertClaimable(id, seller.id(), "sword");
        trigger("fail_claim_settle", "BEFORE UPDATE OF claim_settled ON " + store.listingsTable()
                + " WHEN NEW.claim_settled = 1 BEGIN SELECT RAISE(ABORT, 'forced claim settle failure'); END");

        AuctionService.ClaimResult first = await(service.claims(seller.player()));

        assertEquals(0, first.delivered());
        assertEquals(1, first.remaining());
        assertEquals(0, seller.countTag("sword"), "granted item rolled back when settlement failed");
        assertTrue(await(store.findClaim(id)).isPresent(), "claim stays stored");
        assertEquals(ListingStatus.CANCELLED, await(store.findListing(id)).orElseThrow().status());
        assertFalse(await(store.isClaimSettled(id)));

        dropTrigger("fail_claim_settle");
        AuctionService.ClaimResult second = await(service.claims(seller.player()));
        assertEquals(1, second.delivered());
        assertEquals(1, seller.countTag("sword"));
        assertTrue(await(store.findClaim(id)).isEmpty());
        assertTrue(await(store.isClaimSettled(id)));

        AuctionService.ClaimResult third = await(service.claims(seller.player()));
        assertEquals(0, third.delivered());
        assertEquals(1, seller.countTag("sword"), "settled claim can never grant a duplicate item");
    }

    @Test
    void claimDeleteFailureRollsBackItemUnmarksSettledAndRetainsClaim() throws Exception {
        FakePlayer seller = new FakePlayer("Seller");
        String id = "claim-delete-failure";
        insertClaimable(id, seller.id(), "helmet");
        trigger("fail_claim_delete", "BEFORE DELETE ON " + store.claimsTable()
                + " WHEN OLD.id = '" + id + "' BEGIN SELECT RAISE(ABORT, 'forced claim delete failure'); END");

        AuctionService.ClaimResult first = await(service.claims(seller.player()));

        assertEquals(0, first.delivered());
        assertEquals(1, first.remaining());
        assertEquals(0, seller.countTag("helmet"), "item rolled back after claim row could not be removed");
        assertTrue(await(store.findClaim(id)).isPresent());
        assertFalse(await(store.isClaimSettled(id)), "settled marker reverted so reconciliation is consistent");

        dropTrigger("fail_claim_delete");
        AuctionService.ClaimResult second = await(service.claims(seller.player()));
        assertEquals(1, second.delivered());
        assertEquals(1, seller.countTag("helmet"));
        assertTrue(await(store.findClaim(id)).isEmpty());

        AuctionService.ClaimResult third = await(service.claims(seller.player()));
        assertEquals(0, third.delivered());
        assertEquals(1, seller.countTag("helmet"));
    }

    @Test
    void concurrentClaimAndPayoutCollectionDeliversExactlyOnce() throws Exception {
        FakePlayer owner = new FakePlayer("Owner");
        money.set(owner.id(), 0);
        await(store.insertClaimIfAbsent(new AuctionClaim(
                "race-claim", owner.id(), "Owner", ItemCodec.encode(new StubItem("race-sword", 1)),
                "EXPIRED", START)));
        await(store.insertPayoutIfAbsent(new AuctionPayout(
                "race-payout", owner.id(), "Owner", 25.0, "SALE", START, "money")));

        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<AuctionService.ClaimResult> first = callers.submit(() -> {
                start.await();
                return service.claims(owner.player()).get(10, TimeUnit.SECONDS);
            });
            Future<AuctionService.ClaimResult> second = callers.submit(() -> {
                start.await();
                return service.claims(owner.player()).get(10, TimeUnit.SECONDS);
            });
            start.countDown();
            AuctionService.ClaimResult resultA = first.get(15, TimeUnit.SECONDS);
            AuctionService.ClaimResult resultB = second.get(15, TimeUnit.SECONDS);

            assertEquals(1, resultA.delivered() + resultB.delivered(), "claim item granted once");
            assertEquals(1, resultA.payoutsPaid() + resultB.payoutsPaid(), "payout deposited once");
            assertEquals(1, owner.countTag("race-sword"));
            assertEquals(25.0, money.balanceOf(owner.id()), 1e-9);
            assertTrue(await(store.findClaim("race-claim")).isEmpty());
            assertTrue(await(store.findPayout("race-payout")).isEmpty());
        } finally {
            callers.shutdownNow();
        }
    }
}
