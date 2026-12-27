package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.auctionhouse.AuctionService.BrowsePage;
import dev.sparklee.core.module.modules.auctionhouse.AuctionService.BuyOutcome;
import dev.sparklee.core.module.modules.auctionhouse.AuctionService.BuyResult;
import dev.sparklee.core.module.modules.auctionhouse.AuctionService.CancelOutcome;
import dev.sparklee.core.module.modules.auctionhouse.AuctionService.ClaimResult;
import dev.sparklee.core.module.modules.auctionhouse.AuctionService.SellOutcome;
import dev.sparklee.core.module.modules.auctionhouse.AuctionService.SellResult;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

class AuctionServiceTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.service");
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
    private AtomicLong clock;
    private List<Player> online;
    private AuctionHouseConfig config;
    private AuctionService service;
    private FakePlayer seller;
    private FakePlayer buyer;

    @BeforeEach
    void setUp() throws Exception {
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), scheduler = new TestScheduler());
        database.start();
        store = new AuctionStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
        money = new FakeEconomy();
        clock = new AtomicLong(START);
        online = new ArrayList<>();
        config = new AuctionHouseConfig(1_000_000.0, 10, 2.0, 0.0, 48);
        service = new AuctionService(store, money, scheduler, config, LOGGER, clock::get, () -> online);
        await(service.recover());
        seller = new FakePlayer("Seller");
        buyer = new FakePlayer("Buyer");
        money.set(seller.id(), 1000.0).set(buyer.id(), 10_000.0);
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private SellResult list(FakePlayer player, String tag, int amount, double price) throws Exception {
        player.mainHand(new StubItem(tag, amount));
        return await(service.sell(player.player(), price));
    }

    private AuctionListing listed(FakePlayer player, String tag, int amount, double price) throws Exception {
        SellResult result = list(player, tag, amount, price);
        assertEquals(SellOutcome.LISTED, result.outcome(), result.error());
        return result.listing();
    }

    // ---- listing ----------------------------------------------------------

    @Test
    void sellChargesFeeSavesActiveListingAndRemovesHeldItem() throws Exception {
        seller.mainHand(new StubItem("sword", 3));
        SellResult result = await(service.sell(seller.player(), 100.0));

        assertEquals(SellOutcome.LISTED, result.outcome());
        assertEquals(2.0, result.fee(), 1e-9);
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9);
        assertNull(seller.mainHand(), "listed item leaves the hand only after the row is saved");
        AuctionListing listing = result.listing();
        assertEquals(ListingStatus.ACTIVE, listing.status());
        assertEquals(seller.id(), listing.sellerId());
        assertEquals("Seller", listing.sellerName());
        assertEquals(100.0, listing.price());
        assertEquals(2.0, listing.fee());
        assertEquals(START, listing.createdAt());
        assertEquals(START + 48 * HOUR, listing.expiresAt());
        assertEquals(3, ItemCodec.decode(listing.itemData()).getAmount());

        AuctionListing stored = await(store.findListing(listing.id())).orElseThrow();
        assertEquals(ListingStatus.ACTIVE, stored.status());
        assertEquals(listing.itemData(), stored.itemData());
        assertEquals(1, await(store.countActiveListings(seller.id(), START)));

        BrowsePage page = await(service.browse(0));
        assertEquals(1, page.totalListings());
        assertEquals(1, page.listings().size());
        assertEquals(listing.id(), page.listings().get(0).id());
    }

    @Test
    void flatPlusPercentListingFeeIsUsed() throws Exception {
        service = new AuctionService(store, money, scheduler,
                new AuctionHouseConfig(1_000_000.0, 10, 5.0, 1.5, 12), LOGGER, clock::get, () -> online);
        SellResult result = list(seller, "sword", 1, 100.0);
        assertEquals(SellOutcome.LISTED, result.outcome());
        assertEquals(6.5, result.fee(), 1e-9);
        assertEquals(993.5, money.balanceOf(seller.id()), 1e-9);
        assertEquals(START + 12 * HOUR, result.listing().expiresAt());
    }

    @Test
    void sellValidatesPriceItemFeeAndListingLimit() throws Exception {
        seller.mainHand(new StubItem("sword", 1));
        for (double bad : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, 1_000_000.01}) {
            SellResult rejected = await(service.sell(seller.player(), bad));
            assertEquals(SellOutcome.INVALID_PRICE, rejected.outcome(), "price " + bad);
        }
        assertNotNull(seller.mainHand());
        assertEquals(1000.0, money.balanceOf(seller.id()), 1e-9);
        assertEquals(0, await(store.countActiveListings(seller.id(), START)));

        FakePlayer empty = new FakePlayer("Empty");
        assertEquals(SellOutcome.NO_ITEM, await(service.sell(empty.player(), 10.0)).outcome());

        // Fee is 2% of 100 = 2.00; a seller with 1.99 cannot list.
        money.set(seller.id(), 1.99);
        SellResult poor = await(service.sell(seller.player(), 100.0));
        assertEquals(SellOutcome.INSUFFICIENT_FEE, poor.outcome());
        assertEquals(2.0, poor.fee(), 1e-9);
        assertEquals(1.99, money.balanceOf(seller.id()), 1e-9);
        assertNotNull(seller.mainHand());
        assertEquals(0, await(store.countActiveListings(seller.id(), START)));

        // With a limit of one active listing, a second listing is refused.
        money.set(seller.id(), 1000.0);
        AuctionHouseConfig one = new AuctionHouseConfig(1_000_000.0, 1, 2.0, 0.0, 48);
        service = new AuctionService(store, money, scheduler, one, LOGGER, clock::get, () -> online);
        listed(seller, "sword", 1, 100.0);
        double afterFirst = money.balanceOf(seller.id());
        seller.mainHand(new StubItem("shield", 1));
        SellResult full = await(service.sell(seller.player(), 200.0));
        assertEquals(SellOutcome.MAX_LISTINGS, full.outcome());
        assertNotNull(seller.mainHand(), "refused listing keeps the item in hand");
        assertEquals(afterFirst, money.balanceOf(seller.id()), 1e-9);
        assertEquals(1, await(store.countActiveListings(seller.id(), START)));
    }

    @Test
    void expiredListingDoesNotCountAgainstTheListingLimit() throws Exception {
        service = new AuctionService(store, money, scheduler,
                new AuctionHouseConfig(1_000_000.0, 1, 2.0, 0.0, 1), LOGGER, clock::get, () -> online);
        AuctionListing first = listed(seller, "sword", 1, 100.0);
        clock.addAndGet(HOUR + 1);
        // A browse or sweep expires the due row first; it no longer counts or shows.
        await(service.browse(0));
        assertEquals(ListingStatus.EXPIRED, await(store.findListing(first.id())).orElseThrow().status());
        seller.mainHand(new StubItem("shield", 1));
        SellResult second = await(service.sell(seller.player(), 50.0));
        assertEquals(SellOutcome.LISTED, second.outcome(), "expired listing no longer blocks a new one");
        assertEquals(ListingStatus.ACTIVE, await(store.findListing(second.listing().id())).orElseThrow().status());
        assertEquals(1, await(store.countActiveListings(seller.id(), clock.get())));
    }

    // ---- buying -----------------------------------------------------------

    @Test
    void buyMovesExactItemMoneyAndPaysSellerImmediately() throws Exception {
        AuctionListing listing = listed(seller, "sword", 3, 100.0);

        BuyResult result = await(service.buy(buyer.player(), listing.id()));

        assertEquals(BuyOutcome.BOUGHT, result.outcome());
        assertEquals(100.0, result.price(), 1e-9);
        assertEquals(3, buyer.countTag("sword"));
        assertNull(buyer.mainHand(), "purchased item goes to inventory storage");
        assertEquals(9_900.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(1_098.0, money.balanceOf(seller.id()), 1e-9, "seller receives full price after fee");
        AuctionListing sold = await(store.findListing(listing.id())).orElseThrow();
        assertEquals(ListingStatus.SOLD, sold.status());
        assertEquals(buyer.id(), sold.buyerId());
        assertEquals("Buyer", sold.buyerName());
        assertEquals(START, sold.soldAt());
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());
        assertTrue(await(store.payoutsForOwner(seller.id())).isEmpty());
        assertTrue(await(store.payoutsForOwner(buyer.id())).isEmpty());
        assertEquals(0, await(service.browse(0)).totalListings());
        assertEquals(2, money.withdrawCalls.get(), "fee withdraw + price withdraw");
        assertEquals(1, money.depositCalls.get(), "only the seller payout is deposited");
    }

    @Test
    void buyUsesExistingPartialStackOfTheSameItem() throws Exception {
        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        buyer.fillInventory(new StubItem("junk"));
        buyer.storage()[0] = new StubItem("sword", 63);

        BuyResult result = await(service.buy(buyer.player(), listing.id()));

        assertEquals(BuyOutcome.BOUGHT, result.outcome());
        assertEquals(64, buyer.countTag("sword"));
    }

    @Test
    void buyRejectsMissingOwnInsufficientAndExpiredListings() throws Exception {
        assertEquals(BuyOutcome.NOT_FOUND, await(service.buy(buyer.player(), "missing")).outcome());

        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        assertEquals(BuyOutcome.OWN_LISTING, await(service.buy(seller.player(), listing.id())).outcome());
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9);

        money.set(buyer.id(), 50.0);
        BuyResult poor = await(service.buy(buyer.player(), listing.id()));
        assertEquals(BuyOutcome.INSUFFICIENT_FUNDS, poor.outcome());
        assertEquals(50.0, money.balanceOf(buyer.id()), 1e-9);
        AuctionListing stillActive = await(store.findListing(listing.id())).orElseThrow();
        assertEquals(ListingStatus.ACTIVE, stillActive.status());
        assertNull(stillActive.buyerId());
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());

        // Buyer now has enough money; a second attempt succeeds.
        money.set(buyer.id(), 150.0);
        assertEquals(BuyOutcome.BOUGHT, await(service.buy(buyer.player(), listing.id())).outcome());
        assertEquals(50.0, money.balanceOf(buyer.id()), 1e-9);

        // An expired listing cannot be bought and turns into a seller claim instead.
        AuctionListing expiring = listed(seller, "shield", 1, 200.0);
        clock.addAndGet(48 * HOUR + 1);
        BrowsePage page = await(service.browse(0));
        assertEquals(0, page.totalListings(), "expired listings are never shown as buyable");
        assertEquals(ListingStatus.EXPIRED, await(store.findListing(expiring.id())).orElseThrow().status());
        assertEquals(expiring.id(), await(store.claimsForOwner(seller.id())).get(0).id());
        BuyResult expired = await(service.buy(buyer.player(), expiring.id()));
        assertEquals(BuyOutcome.EXPIRED, expired.outcome());
        assertEquals(50.0, money.balanceOf(buyer.id()), 1e-9);
    }

    @Test
    void fullInventoryBeforePurchaseRejectsWithoutTakingMoney() throws Exception {
        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        buyer.fillInventory(new StubItem("junk"));

        BuyResult result = await(service.buy(buyer.player(), listing.id()));

        assertEquals(BuyOutcome.INVENTORY_FULL, result.outcome());
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9);
        assertEquals(0, buyer.countTag("sword"));
        assertEquals(ListingStatus.ACTIVE, await(store.findListing(listing.id())).orElseThrow().status());
    }

    @Test
    void inventoryFullAfterWithdrawRefundsAndReopensTheListing() throws Exception {
        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        money.afterWithdraw = account -> {
            if (account.equals(buyer.id())) {
                buyer.fillInventory(new StubItem("junk"));
            }
        };

        BuyResult failed = await(service.buy(buyer.player(), listing.id()));

        assertEquals(BuyOutcome.INVENTORY_FULL, failed.outcome());
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9, "buyer refunded in full");
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9, "seller not paid for a failed delivery");
        assertEquals(0, buyer.countTag("sword"));
        assertTrue(await(store.payoutsForOwner(buyer.id())).isEmpty(), "refund succeeded immediately");
        AuctionListing reopened = await(store.findListing(listing.id())).orElseThrow();
        assertEquals(ListingStatus.ACTIVE, reopened.status());
        assertNull(reopened.buyerId());
        assertNull(reopened.buyerName());
        assertNull(reopened.soldAt());

        // The same listing can be bought by someone with room later.
        money.afterWithdraw = account -> {
        };
        buyer.clearInventory();
        BuyResult bought = await(service.buy(buyer.player(), listing.id()));
        assertEquals(BuyOutcome.BOUGHT, bought.outcome());
        assertEquals(9_900.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(1_098.0, money.balanceOf(seller.id()), 1e-9);
        assertEquals(1, buyer.countTag("sword"));
    }

    @Test
    void failedRefundIsQueuedAndPaidOnNextClaim() throws Exception {
        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        money.afterWithdraw = account -> {
            if (account.equals(buyer.id())) {
                buyer.fillInventory(new StubItem("junk"));
            }
        };
        money.failDepositsFor(buyer.id());

        BuyResult failed = await(service.buy(buyer.player(), listing.id()));
        assertEquals(BuyOutcome.INVENTORY_FULL, failed.outcome());
        assertEquals(9_900.0, money.balanceOf(buyer.id()), 1e-9, "money left the buyer");
        List<AuctionPayout> queued = await(store.payoutsForOwner(buyer.id()));
        assertEquals(1, queued.size());
        assertEquals("refund-" + listing.id(), queued.get(0).id());
        assertEquals(100.0, queued.get(0).amount(), 1e-9);
        assertEquals("REFUND", queued.get(0).reason());
        assertEquals(ListingStatus.ACTIVE, await(store.findListing(listing.id())).orElseThrow().status());

        money.allowDepositsFor(buyer.id());
        ClaimResult claimed = await(service.claims(buyer.player()));
        assertEquals(1, claimed.payoutsPaid());
        assertEquals(100.0, claimed.payoutTotal(), 1e-9);
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9);
        assertTrue(await(store.payoutsForOwner(buyer.id())).isEmpty());
    }

    @Test
    void concurrentBuyersHaveExactlyOneWinner() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        Path raceFolder = dataFolder.resolve("race");
        DatabaseService raceDb = new DatabaseService(raceFolder, LOGGER, DatabaseConfig.defaults(),
                new TestScheduler(pool));
        try {
            raceDb.start();
            AuctionStore raceStore = new AuctionStore(raceDb);
            await(raceStore.ready());
            FakeEconomy raceMoney = new FakeEconomy();
            AuctionService race = new AuctionService(raceStore, raceMoney, new TestScheduler(pool),
                    new AuctionHouseConfig(1_000_000.0, 100, 2.0, 0.0, 48), LOGGER,
                    () -> START, () -> List.of());
            FakePlayer raceSeller = new FakePlayer("RaceSeller");
            raceMoney.set(raceSeller.id(), 10_000.0);

            for (int round = 0; round < 5; round++) {
                FakePlayer buyerA = new FakePlayer("BuyerA" + round);
                FakePlayer buyerB = new FakePlayer("BuyerB" + round);
                raceMoney.set(buyerA.id(), 10_000.0).set(buyerB.id(), 10_000.0);
                raceSeller.mainHand(new StubItem("sword-" + round, 1));
                SellResult sell = await(race.sell(raceSeller.player(), 100.0));
                assertEquals(SellOutcome.LISTED, sell.outcome(), sell.error());
                String listingId = sell.listing().id();

                ExecutorService callers = Executors.newFixedThreadPool(2);
                try {
                    CountDownLatch start = new CountDownLatch(1);
                    Future<BuyResult> first = callers.submit(() -> {
                        start.await();
                        return race.buy(buyerA.player(), listingId).get(10, TimeUnit.SECONDS);
                    });
                    Future<BuyResult> second = callers.submit(() -> {
                        start.await();
                        return race.buy(buyerB.player(), listingId).get(10, TimeUnit.SECONDS);
                    });
                    start.countDown();
                    BuyResult resultA = first.get(15, TimeUnit.SECONDS);
                    BuyResult resultB = second.get(15, TimeUnit.SECONDS);

                    int bought = (resultA.outcome() == BuyOutcome.BOUGHT ? 1 : 0)
                            + (resultB.outcome() == BuyOutcome.BOUGHT ? 1 : 0);
                    assertEquals(1, bought, "round " + round + ": A=" + resultA.outcome()
                            + " B=" + resultB.outcome());
                    BuyOutcome loser = resultA.outcome() == BuyOutcome.BOUGHT
                            ? resultB.outcome() : resultA.outcome();
                    assertEquals(BuyOutcome.UNAVAILABLE, loser, "round " + round);

                    AuctionListing row = await(raceStore.findListing(listingId)).orElseThrow();
                    assertEquals(ListingStatus.SOLD, row.status());
                    assertEquals(1, buyerA.countTag("sword-" + round) + buyerB.countTag("sword-" + round),
                            "exactly one item stack was granted");
                    double spentA = 10_000.0 - raceMoney.balanceOf(buyerA.id());
                    double spentB = 10_000.0 - raceMoney.balanceOf(buyerB.id());
                    assertEquals(100.0, spentA + spentB, 1e-9, "price charged exactly once");
                    assertTrue(await(raceStore.payoutsForOwner(raceSeller.id())).isEmpty());
                    assertTrue(await(raceStore.claimsForOwner(raceSeller.id())).isEmpty());
                    if (row.buyerId().equals(buyerA.id())) {
                        assertEquals(100.0, spentA, 1e-9);
                        assertEquals(0.0, spentB, 1e-9);
                    } else {
                        assertEquals(100.0, spentB, 1e-9);
                        assertEquals(0.0, spentA, 1e-9);
                        assertEquals(buyerB.id(), row.buyerId());
                    }
                } finally {
                    callers.shutdownNow();
                }
            }
            // Seller started with 10_000, paid 2.00 fee and earned 100.00 on each of 5 sales.
            assertEquals(10_000.0 - 5 * 2.0 + 5 * 100.0, raceMoney.balanceOf(raceSeller.id()), 1e-9);
        } finally {
            raceDb.close();
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentBuyerAndSellerCancelHaveExactlyOneWinner() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        Path raceFolder = dataFolder.resolve("race-cancel");
        DatabaseService raceDb = new DatabaseService(raceFolder, LOGGER, DatabaseConfig.defaults(),
                new TestScheduler(pool));
        try {
            raceDb.start();
            AuctionStore raceStore = new AuctionStore(raceDb);
            await(raceStore.ready());
            FakeEconomy raceMoney = new FakeEconomy();
            AuctionService race = new AuctionService(raceStore, raceMoney, new TestScheduler(pool),
                    new AuctionHouseConfig(1_000_000.0, 100, 2.0, 0.0, 48), LOGGER,
                    () -> START, () -> List.of());

            for (int round = 0; round < 5; round++) {
                FakePlayer raceSeller = new FakePlayer("RaceSeller" + round);
                FakePlayer raceBuyer = new FakePlayer("RaceBuyer" + round);
                raceMoney.set(raceSeller.id(), 10_000.0).set(raceBuyer.id(), 10_000.0);
                raceSeller.mainHand(new StubItem("cancel-sword-" + round, 1));
                SellResult sell = await(race.sell(raceSeller.player(), 100.0));
                assertEquals(SellOutcome.LISTED, sell.outcome(), sell.error());
                String listingId = sell.listing().id();

                ExecutorService callers = Executors.newFixedThreadPool(2);
                try {
                    CountDownLatch start = new CountDownLatch(1);
                    Future<BuyResult> buy = callers.submit(() -> {
                        start.await();
                        return race.buy(raceBuyer.player(), listingId).get(10, TimeUnit.SECONDS);
                    });
                    Future<AuctionService.CancelResult> cancel = callers.submit(() -> {
                        start.await();
                        return race.cancel(raceSeller.player(), listingId).get(10, TimeUnit.SECONDS);
                    });
                    start.countDown();
                    BuyResult buyResult = buy.get(15, TimeUnit.SECONDS);
                    AuctionService.CancelResult cancelResult = cancel.get(15, TimeUnit.SECONDS);

                    boolean bought = buyResult.outcome() == BuyOutcome.BOUGHT;
                    boolean cancelled = cancelResult.outcome() == CancelOutcome.CANCELLED;
                    assertEquals(1, (bought ? 1 : 0) + (cancelled ? 1 : 0),
                            "round " + round + ": buy=" + buyResult.outcome()
                                    + " cancel=" + cancelResult.outcome());
                    AuctionListing row = await(raceStore.findListing(listingId)).orElseThrow();
                    assertEquals(1, raceSeller.countTag("cancel-sword-" + round)
                                    + raceBuyer.countTag("cancel-sword-" + round),
                            "exactly one item stack survived the race");
                    if (bought) {
                        assertEquals(CancelOutcome.NOT_ACTIVE, cancelResult.outcome());
                        assertEquals(ListingStatus.SOLD, row.status());
                        assertEquals(9_900.0, raceMoney.balanceOf(raceBuyer.id()), 1e-9);
                        assertEquals(10_098.0, raceMoney.balanceOf(raceSeller.id()), 1e-9);
                    } else {
                        assertEquals(BuyOutcome.UNAVAILABLE, buyResult.outcome(),
                                "cancel won before the buyer claimed the listing");
                        assertEquals(ListingStatus.CANCELLED, row.status());
                        assertTrue(cancelResult.delivered());
                        assertEquals(10_000.0, raceMoney.balanceOf(raceBuyer.id()), 1e-9);
                        assertEquals(9_998.0, raceMoney.balanceOf(raceSeller.id()), 1e-9);
                    }
                    assertTrue(await(raceStore.claimsForOwner(raceSeller.id())).isEmpty());
                    assertTrue(await(raceStore.payoutsForOwner(raceBuyer.id())).isEmpty());
                    assertTrue(await(raceStore.payoutsForOwner(raceSeller.id())).isEmpty());
                } finally {
                    callers.shutdownNow();
                }
            }
        } finally {
            raceDb.close();
            pool.shutdownNow();
        }
    }

    @Test
    void corruptItemClosesListingAndCreatesSellerClaimWithoutChargingBuyer() throws Exception {
        long now = clock.get();
        AuctionListing broken = new AuctionListing(
                UUID.randomUUID().toString(), seller.id(), "Seller", "!!!not-base64!!!",
                100.0, 2.0, now, now + 48 * HOUR, ListingStatus.ACTIVE, null, null, null);
        await(store.insertListing(broken));

        BuyResult result = await(service.buy(buyer.player(), broken.id()));

        assertEquals(BuyOutcome.ITEM_CORRUPT, result.outcome());
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(1000.0, money.balanceOf(seller.id()), 1e-9, "no listing fee was charged for this seeded row");
        assertEquals(ListingStatus.BROKEN, await(store.findListing(broken.id())).orElseThrow().status());
        List<AuctionClaim> claims = await(store.claimsForOwner(seller.id()));
        assertEquals(1, claims.size());
        assertEquals(broken.id(), claims.get(0).id());
        assertEquals("BROKEN", claims.get(0).reason());
        assertEquals(0, await(service.browse(0)).totalListings());
    }

    // ---- expiry, claims and payouts ---------------------------------------

    @Test
    void expiryStoresClaimWhenSellerHasNoSpaceAndClaimsDeliversIt() throws Exception {
        AuctionListing listing = listed(seller, "sword", 3, 100.0);
        clock.addAndGet(48 * HOUR + 1);

        // Expired listing is never shown as buyable, even before a sweep ran.
        assertEquals(0, await(service.browse(0)).totalListings());
        assertEquals(ListingStatus.EXPIRED, await(store.findListing(listing.id())).orElseThrow().status());
        List<AuctionClaim> claims = await(store.claimsForOwner(seller.id()));
        assertEquals(1, claims.size());
        assertEquals(listing.id(), claims.get(0).id());
        assertEquals("EXPIRED", claims.get(0).reason());
        assertEquals(3, ItemCodec.decode(claims.get(0).itemData()).getAmount());

        seller.fillInventory(new StubItem("junk"));
        await(service.sweep());
        assertEquals(1, await(store.claimsForOwner(seller.id())).size(),
                "claim stays in the database while it cannot be delivered");
        assertEquals(0, seller.countTag("sword"));

        seller.clearInventory();
        ClaimResult result = await(service.claims(seller.player()));
        assertEquals(1, result.delivered());
        assertEquals(0, result.remaining());
        assertEquals(3, seller.countTag("sword"));
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9, "seller still has sale fee deducted once");
    }

    @Test
    void expirySweepDeliversClaimDirectlyToOnlineSellerWithSpace() throws Exception {
        AuctionListing listing = listed(seller, "shield", 2, 100.0);
        clock.addAndGet(48 * HOUR + 1);
        online.add(seller.player());

        await(service.sweep());

        assertEquals(ListingStatus.EXPIRED, await(store.findListing(listing.id())).orElseThrow().status());
        assertEquals(2, seller.countTag("shield"));
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9);
    }

    @Test
    void expiredListingPurchaseAttemptBecomesExpiredClaimForSeller() throws Exception {
        AuctionListing listing = listed(seller, "shield", 1, 100.0);
        clock.addAndGet(48 * HOUR);
        online.add(seller.player());

        BuyResult result = await(service.buy(buyer.player(), listing.id()));

        assertEquals(BuyOutcome.EXPIRED, result.outcome());
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(1, seller.countTag("shield") + await(store.claimsForOwner(seller.id())).size());
        assertEquals(ListingStatus.EXPIRED, await(store.findListing(listing.id())).orElseThrow().status());
    }

    @Test
    void sellerPayoutIsQueuedWhileDepositFailsAndPaidOnNextSweep() throws Exception {
        money.failDepositsFor(seller.id());
        AuctionListing listing = listed(seller, "sword", 1, 100.0);

        BuyResult bought = await(service.buy(buyer.player(), listing.id()));

        assertEquals(BuyOutcome.BOUGHT, bought.outcome(), "buyer still receives the item");
        assertEquals(1, buyer.countTag("sword"));
        assertEquals(9_900.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9, "sale price is not credited yet");
        List<AuctionPayout> queued = await(store.payoutsForOwner(seller.id()));
        assertEquals(1, queued.size());
        assertEquals("sale-" + listing.id(), queued.get(0).id());
        assertEquals(100.0, queued.get(0).amount(), 1e-9);
        assertEquals("SALE", queued.get(0).reason());
        assertEquals(ListingStatus.SOLD, await(store.findListing(listing.id())).orElseThrow().status());

        money.allowDepositsFor(seller.id());
        online.add(seller.player());
        await(service.sweep());

        assertEquals(1_098.0, money.balanceOf(seller.id()), 1e-9);
        assertTrue(await(store.payoutsForOwner(seller.id())).isEmpty());
    }

    @Test
    void queuedSellerPayoutIsPaidViaClaimsEvenWithFullInventory() throws Exception {
        money.failDepositsFor(seller.id());
        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        assertEquals(BuyOutcome.BOUGHT, await(service.buy(buyer.player(), listing.id())).outcome());
        assertEquals(1, await(store.payoutsForOwner(seller.id())).size());

        money.allowDepositsFor(seller.id());
        seller.fillInventory(new StubItem("junk"));
        ClaimResult result = await(service.claims(seller.player()));

        assertEquals(0, result.delivered());
        assertEquals(0, result.remaining());
        assertEquals(1, result.payoutsPaid());
        assertEquals(100.0, result.payoutTotal(), 1e-9);
        assertEquals(1_098.0, money.balanceOf(seller.id()), 1e-9);
        assertTrue(await(store.payoutsForOwner(seller.id())).isEmpty());
    }

    @Test
    void claimsDeliverWhatFitsAndKeepTheRestInStorage() throws Exception {
        for (int slot = 0; slot < 35; slot++) {
            seller.storage()[slot] = new StubItem("junk", 1);
        }
        await(store.insertClaimIfAbsent(new AuctionClaim(
                "c1", seller.id(), "Seller", ItemCodec.encode(new StubItem("apple", 1)), "EXPIRED", 1)));
        await(store.insertClaimIfAbsent(new AuctionClaim(
                "c2", seller.id(), "Seller", ItemCodec.encode(new StubItem("melon", 1)), "EXPIRED", 2)));

        ClaimResult first = await(service.claims(seller.player()));
        assertEquals(1, first.delivered());
        assertEquals(1, first.remaining());
        assertEquals(1, seller.countTag("apple"));
        assertEquals(0, seller.countTag("melon"));
        assertEquals(List.of("c2"), await(store.claimsForOwner(seller.id())).stream()
                .map(AuctionClaim::id).toList());

        seller.storage()[35] = null;
        ClaimResult second = await(service.claims(seller.player()));
        assertEquals(1, second.delivered());
        assertEquals(0, second.remaining());
        assertEquals(1, seller.countTag("melon"));
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());
    }

    @Test
    void corruptClaimStaysInStorageAndIsNeverDropped() throws Exception {
        await(store.insertClaimIfAbsent(new AuctionClaim(
                "bad", seller.id(), "Seller", "%%%", "BROKEN", 1)));
        await(store.insertClaimIfAbsent(new AuctionClaim(
                "good", seller.id(), "Seller", ItemCodec.encode(new StubItem("apple", 1)), "EXPIRED", 2)));

        ClaimResult result = await(service.claims(seller.player()));

        assertEquals(1, result.delivered());
        assertEquals(1, result.remaining());
        assertEquals(1, seller.countTag("apple"));
        assertEquals(List.of("bad"), await(store.claimsForOwner(seller.id())).stream()
                .map(AuctionClaim::id).toList());
    }

    // ---- cancellation -----------------------------------------------------

    @Test
    void sellerCanCancelActiveListingAndItemReturnsToInventory() throws Exception {
        AuctionListing listing = listed(seller, "sword", 3, 100.0);

        AuctionService.CancelResult notOwner = await(service.cancel(buyer.player(), listing.id()));
        assertEquals(CancelOutcome.NOT_OWNER, notOwner.outcome());
        assertEquals(ListingStatus.ACTIVE, await(store.findListing(listing.id())).orElseThrow().status());

        AuctionService.CancelResult cancelled = await(service.cancel(seller.player(), listing.id()));
        assertEquals(CancelOutcome.CANCELLED, cancelled.outcome());
        assertTrue(cancelled.delivered());
        assertEquals(3, seller.countTag("sword"));
        assertEquals(ListingStatus.CANCELLED, await(store.findListing(listing.id())).orElseThrow().status());
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());
        assertEquals(0, await(service.browse(0)).totalListings());

        AuctionService.CancelResult again = await(service.cancel(seller.player(), listing.id()));
        assertEquals(CancelOutcome.NOT_ACTIVE, again.outcome());
        assertEquals(3, seller.countTag("sword"), "item is never returned twice");
    }

    @Test
    void soldListingCannotBeCancelled() throws Exception {
        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        assertEquals(BuyOutcome.BOUGHT, await(service.buy(buyer.player(), listing.id())).outcome());

        AuctionService.CancelResult result = await(service.cancel(seller.player(), listing.id()));

        assertEquals(CancelOutcome.NOT_ACTIVE, result.outcome());
        assertEquals(ListingStatus.SOLD, await(store.findListing(listing.id())).orElseThrow().status());
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());
        assertEquals(1, buyer.countTag("sword"));
    }

    @Test
    void cancelWithFullInventoryStoresClaimForLaterCollection() throws Exception {
        AuctionListing listing = listed(seller, "apple", 2, 100.0);
        seller.fillInventory(new StubItem("junk"));

        AuctionService.CancelResult cancelled = await(service.cancel(seller.player(), listing.id()));

        assertEquals(CancelOutcome.CANCELLED, cancelled.outcome());
        assertFalse(cancelled.delivered());
        assertEquals(0, seller.countTag("apple"));
        assertEquals(ListingStatus.CANCELLED, await(store.findListing(listing.id())).orElseThrow().status());
        List<AuctionClaim> claims = await(store.claimsForOwner(seller.id()));
        assertEquals(1, claims.size());
        assertEquals("CANCELLED", claims.get(0).reason());

        seller.clearInventory();
        ClaimResult claimed = await(service.claims(seller.player()));
        assertEquals(1, claimed.delivered());
        assertEquals(2, seller.countTag("apple"));
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());
    }

    // ---- recovery and disable ---------------------------------------------

    @Test
    void recoveryRepairsInFlightRowsAndReconcilesClaims() throws Exception {
        long now = clock.get();
        String item = ItemCodec.encode(new StubItem("recovered-sword", 1));
        // PENDING: row saved, hand removal may or may not have happened. Keep a claim and refund the fee.
        await(store.insertListing(new AuctionListing(
                "p1", seller.id(), "Seller", item, 100.0, 2.0, now, now + 48 * HOUR,
                ListingStatus.PENDING, null, null, null)));
        // RESERVED: buyer claimed but money was not taken yet.
        await(store.insertListing(new AuctionListing(
                "r1", seller.id(), "Seller", item, 100.0, 2.0, now, now + 48 * HOUR,
                ListingStatus.ACTIVE, null, null, null)));
        assertTrue(await(store.claimForBuyer("r1", buyer.id(), "Buyer", now)));
        // PAID: buyer money was taken, item not delivered; buyer refund is queued.
        money.failDepositsFor(buyer.id());
        await(store.insertListing(new AuctionListing(
                "d1", seller.id(), "Seller", item, 100.0, 2.0, now, now + 48 * HOUR,
                ListingStatus.ACTIVE, null, null, null)));
        assertTrue(await(store.claimForBuyer("d1", buyer.id(), "Buyer", now)));
        assertTrue(await(store.markPaid("d1", buyer.id(), now)));
        // ACTIVE but already past its deadline.
        await(store.insertListing(new AuctionListing(
                "e1", seller.id(), "Seller", item, 100.0, 2.0, now, now - 1,
                ListingStatus.ACTIVE, null, null, null)));
        // Claimable row whose claim write was interrupted.
        await(store.insertListing(new AuctionListing(
                "c1", seller.id(), "Seller", item, 100.0, 2.0, now, now + 48 * HOUR,
                ListingStatus.CANCELLED, null, null, null)));
        // Healthy active listing stays buyable.
        await(store.insertListing(new AuctionListing(
                "a1", seller.id(), "Seller", ItemCodec.encode(new StubItem("fine-sword", 1)),
                100.0, 2.0, now, now + 48 * HOUR, ListingStatus.ACTIVE, null, null, null)));

        double sellerBefore = money.balanceOf(seller.id());
        await(service.recover());

        assertEquals(ListingStatus.CANCELLED, await(store.findListing("p1")).orElseThrow().status());
        assertEquals(sellerBefore + 2.0, money.balanceOf(seller.id()), 1e-9, "pending fee refunded");
        assertEquals(ListingStatus.ACTIVE, await(store.findListing("r1")).orElseThrow().status());
        assertNull(await(store.findListing("r1")).orElseThrow().buyerId());
        assertEquals(ListingStatus.ACTIVE, await(store.findListing("d1")).orElseThrow().status());
        assertNull(await(store.findListing("d1")).orElseThrow().buyerId());
        List<AuctionPayout> refunds = await(store.payoutsForOwner(buyer.id()));
        assertEquals(1, refunds.size());
        assertEquals("refund-d1", refunds.get(0).id());
        assertEquals(ListingStatus.EXPIRED, await(store.findListing("e1")).orElseThrow().status());
        assertEquals(ListingStatus.CANCELLED, await(store.findListing("c1")).orElseThrow().status());
        List<String> claimIds = await(store.claimsForOwner(seller.id())).stream()
                .map(AuctionClaim::id).toList();
        assertTrue(claimIds.containsAll(List.of("p1", "e1", "c1")), claimIds.toString());
        assertEquals(ListingStatus.ACTIVE, await(store.findListing("a1")).orElseThrow().status());
        assertEquals(3, (int) await(store.countBuyable(START)),
                "healthy active listing plus the two recovered rows");
    }

    @Test
    void disableStopsEntityWorkWithoutLosingItemsOrMoneyAndPersistedListingSurvives() throws Exception {
        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        service.deactivate();

        // A purchase cannot reach the buyer's inventory thread while disabled.
        BuyResult blocked = await(service.buy(buyer.player(), listing.id()));
        assertEquals(BuyOutcome.UNAVAILABLE, blocked.outcome());
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(ListingStatus.ACTIVE, await(store.findListing(listing.id())).orElseThrow().status());

        // A listing started while disabled gets its fee refunded and leaves the item in hand.
        double sellerBefore = money.balanceOf(seller.id());
        seller.mainHand(new StubItem("shield", 1));
        SellResult refused = await(service.sell(seller.player(), 50.0));
        assertEquals(SellOutcome.ITEM_MISSING, refused.outcome());
        assertNotNull(seller.mainHand(), "hand item stays while disabled");
        assertEquals(sellerBefore, money.balanceOf(seller.id()), 1e-9, "listing fee refunded");
        assertEquals(1, await(store.countActiveListings(seller.id(), START)),
                "only the previously persisted listing remains, in-flight row was removed");

        // Re-enabling with the same database recovers the persisted listing untouched.
        AuctionService restarted = new AuctionService(
                store, money, scheduler, config, LOGGER, clock::get, () -> online);
        await(restarted.recover());
        AuctionListing after = await(store.findListing(listing.id())).orElseThrow();
        assertEquals(ListingStatus.ACTIVE, after.status());
        assertEquals(BuyOutcome.BOUGHT, await(restarted.buy(buyer.player(), listing.id())).outcome());
        assertEquals(1, buyer.countTag("sword"));
    }

    @Test
    void deactivatedServiceDoesNotPayQueuedPayoutsThroughSweep() throws Exception {
        money.failDepositsFor(seller.id());
        AuctionListing listing = listed(seller, "sword", 1, 100.0);
        assertEquals(BuyOutcome.BOUGHT, await(service.buy(buyer.player(), listing.id())).outcome());
        assertEquals(1, await(store.payoutsForOwner(seller.id())).size());

        service.deactivate();
        money.allowDepositsFor(seller.id());
        online.add(seller.player());
        await(service.sweep());

        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9, "payout stays queued, not lost");
        assertEquals(1, await(store.payoutsForOwner(seller.id())).size());
        assertEquals(0, seller.countTag("sword"));
    }

    @Test
    void recoveredPaidRowIsRefundedToOnlineBuyerOnEnable() throws Exception {
        long now = clock.get();
        await(store.insertListing(new AuctionListing(
                "d2", seller.id(), "Seller", ItemCodec.encode(new StubItem("gem", 1)),
                100.0, 2.0, now, now + 48 * HOUR, ListingStatus.ACTIVE, null, null, null)));
        assertTrue(await(store.claimForBuyer("d2", buyer.id(), "Buyer", now)));
        assertTrue(await(store.markPaid("d2", buyer.id(), now)));
        online.add(buyer.player());

        await(service.recover());

        assertEquals(10_100.0, money.balanceOf(buyer.id()), 1e-9, "queued refund paid on recovery");
        assertEquals(ListingStatus.ACTIVE, await(store.findListing("d2")).orElseThrow().status());
        assertTrue(await(store.payoutsForOwner(buyer.id())).isEmpty());
    }

    @Test
    void browseClampsPageAndReportsTotals() throws Exception {
        for (int index = 0; index < 47; index++) {
            clock.incrementAndGet();
            FakePlayer other = new FakePlayer("Seller" + index);
            money.set(other.id(), 100.0);
            other.mainHand(new StubItem("item-" + index, 1));
            SellResult result = await(service.sell(other.player(), 10.0 + index));
            assertEquals(SellOutcome.LISTED, result.outcome());
        }

        BrowsePage first = await(service.browse(0));
        assertEquals(47, first.totalListings());
        assertEquals(2, first.totalPages());
        assertEquals(45, first.listings().size());
        assertEquals(0, first.page());
        BrowsePage second = await(service.browse(1));
        assertEquals(2, second.listings().size());
        assertEquals(1, second.page());
        BrowsePage clamped = await(service.browse(999));
        assertEquals(1, clamped.page());
        assertEquals(2, clamped.listings().size());
        BrowsePage negative = await(service.browse(-5));
        assertEquals(0, negative.page());
        assertEquals(45, negative.listings().size());
        // Newest first: the last listing made is the first shown.
        assertEquals("item-46", decodeTag(first.listings().get(0).itemData()));
    }

    private static String decodeTag(String data) {
        return ((StubItem) ItemCodec.decode(data)).tag();
    }
}
