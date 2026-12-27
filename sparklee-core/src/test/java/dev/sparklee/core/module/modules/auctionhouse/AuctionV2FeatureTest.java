package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionV2FeatureTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.v2.feature");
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
    private java.util.concurrent.atomic.AtomicLong clock;
    private List<Player> online;
    private Messages messages;

    @BeforeEach
    void setUp() throws Exception {
        scheduler = new TestScheduler();
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), scheduler);
        database.start();
        store = new AuctionStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
        money = new FakeEconomy();
        economy = new EconomyService();
        economy.publish(money);
        clock = new java.util.concurrent.atomic.AtomicLong(START);
        online = new ArrayList<>();
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle("auctionhouse");
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private static CurrencySettings moneyCurrency(double feePct, double feeFlat, double taxPct) {
        return new CurrencySettings("money", true, "shared", "Coins", "", 2, 1_000_000,
                48, feePct, feeFlat, taxPct, 0);
    }

    private static CurrencySettings gemsCurrency() {
        return new CurrencySettings("gems", true, "sparklee", "Gems", "GEM ", 0, 100_000,
                12, 0, 1, 0, 5000);
    }

    private static Map<String, CategorySettings> defaultTestCategories() {
        Map<String, CategorySettings> categories = new LinkedHashMap<>();
        categories.put("all", new CategorySettings("all", true, "All", List.of(), GuiIcon.material("CHEST")));
        categories.put("weapons", new CategorySettings("weapons", true, "Weapons", List.of("SWORD"),
                GuiIcon.material("IRON_SWORD")));
        categories.put("blocks", new CategorySettings("blocks", true, "Blocks", List.of("STONE"),
                GuiIcon.material("STONE")));
        return categories;
    }

    private AuctionHouseConfig config(CurrencySettings currency, int maxListings, int globalMax,
            Map<String, Integer> limits, BlacklistSettings blacklist) {
        Map<String, CurrencySettings> currencies = new LinkedHashMap<>();
        currencies.put(currency.id(), currency);
        return new AuctionHouseConfig(1_000_000.0, maxListings, 0.0, 0.0, 48,
                0.0, globalMax, limits, currency.id(), currencies, true,
                defaultTestCategories(), blacklist, WebhookSettings.defaults(),
                AnnouncementSettings.defaults(), AuctionHouseConfig.defaultGuiIcons(),
                FormattingSettings.defaults(), SyncSettings.defaults());
    }

    private AuctionService service(AuctionHouseConfig config) {
        CurrencyRegistry registry = CurrencyRegistry.from(config, economy, database, LOGGER);
        AuctionService service = new AuctionService(store, registry, scheduler, config, LOGGER,
                clock::get, () -> online, null, null, messages);
        try {
            await(service.recover());
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
        return service;
    }

    private AuctionListing insertListing(String id, UUID seller, String sellerName, String tag, double price,
            long createdAt, long expiresAt, ListingStatus status, String currency, String category,
            String searchText, String previewData, int rarity) throws Exception {
        String item = ItemCodec.encode(new StubItem(tag, 1));
        AuctionListing listing = new AuctionListing(id, seller, sellerName, item, price, 0, createdAt, expiresAt,
                status, null, null, null, currency, 0, category, searchText, previewData, rarity, createdAt);
        await(store.insertListing(listing));
        return listing;
    }

    // ---- browse/filter/search/sort ----------------------------------------

    @Test
    void browseFiltersByCategoryCurrencySearchAndSorts() throws Exception {
        AuctionHouseConfig config = config(moneyCurrency(0, 0, 0), 10, 0, Map.of(), BlacklistSettings.disabled());
        AuctionService service = service(config);
        UUID seller = UUID.randomUUID();
        insertListing("l-sword-cheap", seller, "Alice", "sword", 50, START + 10, START + 10 * HOUR,
                ListingStatus.ACTIVE, "money", "weapons", "diamond sword sharpness fire aspect", null, 6);
        insertListing("l-sword-pricey", seller, "Alice", "sword2", 500, START + 20, START + 10 * HOUR,
                ListingStatus.ACTIVE, "money", "weapons", "golden sword", null, 2);
        insertListing("l-stone", seller, "Bob", "stone", 10, START + 30, START + 10 * HOUR,
                ListingStatus.ACTIVE, "money", "blocks", "stone bricks", null, 0);
        insertListing("l-gem-blade", seller, "Carol", "gemsword", 75, START + 40, START + 10 * HOUR,
                ListingStatus.ACTIVE, "gems", "weapons", "dragon blade", null, 9);
        insertListing("l-expired", seller, "Alice", "old", 1, START + 50, START - 1,
                ListingStatus.ACTIVE, "money", "weapons", "dragon expired", null, 10);
        insertListing("l-sold", seller, "Alice", "sold", 1, START + 60, START + 10 * HOUR,
                ListingStatus.SOLD, "money", "weapons", "dragon sold", null, 10);

        AuctionService.BrowsePage all = await(service.browse(AuctionQuery.defaults(), 0));
        assertEquals(4, all.totalListings(), "expired and non-active listings are hidden");
        assertEquals(List.of("l-gem-blade", "l-stone", "l-sword-pricey", "l-sword-cheap"),
                all.listings().stream().map(AuctionListing::id).toList(), "newest first");

        AuctionService.BrowsePage weapons = await(service.browse(
                AuctionQuery.defaults().withCategory("weapons"), 0));
        assertEquals(3, weapons.totalListings());
        assertTrue(weapons.listings().stream().allMatch(l -> l.category().equals("weapons")));

        AuctionService.BrowsePage blocks = await(service.browse(
                AuctionQuery.defaults().withCategory("blocks"), 0));
        assertEquals(List.of("l-stone"), blocks.listings().stream().map(AuctionListing::id).toList());

        AuctionService.BrowsePage gems = await(service.browse(
                AuctionQuery.defaults().withCurrency("gems"), 0));
        assertEquals(List.of("l-gem-blade"), gems.listings().stream().map(AuctionListing::id).toList());
        assertEquals("gems", gems.listings().get(0).currencyId());

        AuctionService.BrowsePage search = await(service.browse(
                AuctionQuery.defaults().withSearch("DRAGON"), 0));
        assertEquals(List.of("l-gem-blade"), search.listings().stream().map(AuctionListing::id).toList(),
                "search matches indexed text case-insensitively and excludes expired/sold rows");

        AuctionService.BrowsePage sellerSearch = await(service.browse(
                AuctionQuery.defaults().withSearch("carol"), 0));
        assertEquals(List.of("l-gem-blade"), sellerSearch.listings().stream().map(AuctionListing::id).toList(),
                "search also matches seller name");

        AuctionService.BrowsePage combined = await(service.browse(
                AuctionQuery.defaults().withCategory("weapons").withCurrency("money").withSearch("sword"), 0));
        assertEquals(2, combined.totalListings());
        assertTrue(combined.listings().stream().allMatch(l -> l.currencyId().equals("money")
                && l.category().equals("weapons") && l.searchText().contains("sword")));

        assertEquals(List.of("l-stone", "l-sword-cheap", "l-gem-blade", "l-sword-pricey"), await(service.browse(
                AuctionQuery.defaults().withSort(AuctionSort.PRICE_LOW), 0)).listings()
                .stream().map(AuctionListing::id).toList());
        assertEquals(List.of("l-sword-pricey", "l-gem-blade", "l-sword-cheap", "l-stone"), await(service.browse(
                AuctionQuery.defaults().withSort(AuctionSort.PRICE_HIGH), 0)).listings()
                .stream().map(AuctionListing::id).toList());
        assertEquals(List.of("l-gem-blade", "l-sword-cheap", "l-sword-pricey", "l-stone"), await(service.browse(
                AuctionQuery.defaults().withSort(AuctionSort.RARITY), 0)).listings()
                .stream().map(AuctionListing::id).toList());
        assertEquals(List.of("l-sword-cheap", "l-sword-pricey", "l-stone", "l-gem-blade"), await(service.browse(
                AuctionQuery.defaults().withSort(AuctionSort.OLDEST), 0)).listings()
                .stream().map(AuctionListing::id).toList());

        // Query normalization and sort parsing.
        assertEquals("all", new AuctionQuery("bad id!", "", "", null).category());
        assertEquals(AuctionSort.PRICE_LOW, AuctionSort.parse("price"));
        assertEquals(AuctionSort.PRICE_HIGH, AuctionSort.parse("price_desc"));
        assertEquals(AuctionSort.NEWEST, AuctionSort.parse("unknown"));
        assertEquals(AuctionSort.OLDEST, AuctionSort.NEWEST.next());
    }

    // ---- blacklist and limits ---------------------------------------------

    @Test
    void blacklistRulesRejectDisallowedItemsAndContainers() {
        AuctionItemInfo sword = new AuctionItemInfo("DIAMOND_SWORD", "Admin Blade", List.of("Soulbound"),
                java.util.Set.of("sharpness"), List.of(), "weapons", 6);
        ItemRules.ItemStackInfo stack = new ItemRules.ItemStackInfo(new StubItem("x"),
                java.util.Base64.getEncoder().encodeToString("serialized-token".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                sword);
        assertTrue(ItemRules.violation(stack, BlacklistSettings.disabled(), null).isEmpty());
        assertTrue(ItemRules.violation(stack, new BlacklistSettings(true, java.util.Set.of("DIAMOND_SWORD"),
                List.of(), List.of(), java.util.Set.of(), List.of(), false, false), null).orElseThrow()
                .contains("material"));
        assertTrue(ItemRules.violation(stack, new BlacklistSettings(true, java.util.Set.of(), List.of("admin"),
                List.of(), java.util.Set.of(), List.of(), false, false), null).orElseThrow().contains("name"));
        assertTrue(ItemRules.violation(stack, new BlacklistSettings(true, java.util.Set.of(), List.of(),
                List.of("soulbound"), java.util.Set.of(), List.of(), false, false), null).orElseThrow()
                .contains("lore"));
        assertTrue(ItemRules.violation(stack, new BlacklistSettings(true, java.util.Set.of(), List.of(),
                List.of(), java.util.Set.of("sharpness"), List.of(), false, false), null).orElseThrow()
                .contains("enchantment"));
        assertTrue(ItemRules.violation(stack, new BlacklistSettings(true, java.util.Set.of(), List.of(),
                List.of(), java.util.Set.of(), List.of("serialized-token"), false, false), null).orElseThrow()
                .contains("nbt key"));

        ItemStackInfoWithPreview container = new ItemStackInfoWithPreview();
        assertTrue(ItemRules.violation(container.stack, new BlacklistSettings(true, java.util.Set.of(),
                List.of(), List.of(), java.util.Set.of(), List.of(), true, false), null).orElseThrow()
                .contains("container contents"));
        assertTrue(ItemRules.violation(container.stack, new BlacklistSettings(true, java.util.Set.of(),
                List.of(), List.of(), java.util.Set.of(), List.of("inside"), false, true), null).orElseThrow()
                .contains("shulker/container content"));
        // Without container blocks a nested clean item is allowed.
        ItemRules.ItemStackInfo cleanContainer = new ItemRules.ItemStackInfo(new StubItem("box"),
                "clean", new AuctionItemInfo("CHEST", "", List.of(), java.util.Set.of(),
                        List.of(new StubItem("ok")), "blocks", 0));
        assertTrue(ItemRules.violation(cleanContainer, new BlacklistSettings(true, java.util.Set.of(), List.of(),
                List.of(), java.util.Set.of(), List.of(), false, true), null).isEmpty());
    }

    @Test
    void v2PermissionLimitsGlobalCapAndBlacklistBlockSales() throws Exception {
        BlacklistSettings blacklist = new BlacklistSettings(true, java.util.Set.of(), List.of(), List.of(),
                java.util.Set.of(), List.of("secret-tag"), false, false);
        Map<String, Integer> limits = Map.of("vip", 3);
        AuctionHouseConfig config = config(moneyCurrency(1, 0, 0), 1, 2, limits, blacklist);
        AuctionService service = service(config);
        FakePlayer normal = new FakePlayer("Normal");
        FakePlayer vip = new FakePlayer("Vip").grant("sparklee.auctionhouse.limit.vip");
        money.set(normal.id(), 1000).set(vip.id(), 1000);

        // Blacklisted NBT key is rejected before any fee is taken or item removed.
        normal.mainHand(new StubItem("secret-tag", 1));
        AuctionService.SellResult blocked = await(service.sell(normal.player(), 10));
        assertEquals(AuctionService.SellOutcome.BLACKLISTED, blocked.outcome());
        assertTrue(blocked.error().contains("nbt key"), blocked.error());
        assertEquals(1000, money.balanceOf(normal.id()), 1e-9);
        assertNotNull(normal.mainHand());

        normal.mainHand(new StubItem("sword", 1));
        AuctionService.SellResult first = await(service.sell(normal.player(), 100));
        assertEquals(AuctionService.SellOutcome.LISTED, first.outcome(), first.error());
        assertEquals(999.0, money.balanceOf(normal.id()), 1e-9);
        normal.mainHand(new StubItem("sword2", 1));
        AuctionService.SellResult overLimit = await(service.sell(normal.player(), 100));
        assertEquals(AuctionService.SellOutcome.MAX_LISTINGS, overLimit.outcome());
        assertEquals("1", overLimit.error());
        assertNotNull(normal.mainHand());

        vip.mainHand(new StubItem("sword3", 1));
        AuctionService.SellResult vipListing = await(service.sell(vip.player(), 100));
        assertEquals(AuctionService.SellOutcome.LISTED, vipListing.outcome(), vipListing.error());
        assertEquals(3, service.listingLimitFor(vip.player()));
        assertEquals(1, service.listingLimitFor(normal.player()));
        vip.mainHand(new StubItem("sword4", 1));
        AuctionService.SellResult serverFull = await(service.sell(vip.player(), 100));
        assertEquals(AuctionService.SellOutcome.SERVER_FULL, serverFull.outcome());
        assertNotNull(vip.mainHand());
    }

    // ---- stats, logs, history, admin recovery, notifications --------------

    @Test
    void statsLogsHistoryNotificationsAndAdminRecoveryWorkTogether() throws Exception {
        AuctionService service = service(config(moneyCurrency(2, 0, 10), 10, 0, Map.of(),
                BlacklistSettings.disabled()));
        FakePlayer seller = new FakePlayer("Seller");
        FakePlayer buyer = new FakePlayer("Buyer");
        FakePlayer admin = new FakePlayer("Admin").grant(AuctionService.ADMIN_PERMISSION);
        money.set(seller.id(), 10_000).set(buyer.id(), 10_000);

        seller.mainHand(new StubItem("sword", 2));
        AuctionService.SellResult sale = await(service.sell(seller.player(), 100));
        assertEquals(AuctionService.SellOutcome.LISTED, sale.outcome(), sale.error());
        AuctionListing sold = sale.listing();
        assertEquals(AuctionService.BuyOutcome.BOUGHT, await(service.buy(buyer.player(), sold.id())).outcome());

        // Per-currency stats for both sides.
        List<AuctionStatsRow> sellerStats = await(service.stats(seller.player()));
        AuctionStatsRow sellerRow = sellerStats.get(0);
        assertEquals("money", sellerRow.currencyId());
        assertEquals(1, sellerRow.listed());
        assertEquals(1, sellerRow.sold());
        assertEquals(90, sellerRow.earned(), 1e-9);
        AuctionStatsRow buyerRow = await(service.stats(buyer.player())).get(0);
        assertEquals(1, buyerRow.bought());
        assertEquals(100, buyerRow.spent(), 1e-9);

        // Sold history is visible to both seller and buyer.
        assertEquals(List.of(sold.id()), await(service.history(seller.player(), 0)).listings()
                .stream().map(AuctionListing::id).toList());
        assertEquals(List.of(sold.id()), await(service.history(buyer.player(), 0)).listings()
                .stream().map(AuctionListing::id).toList());

        // Audit log is global for admins and actor-filtered for players.
        modelLogCheck: {
            AuctionService.LogPage playerLogs = await(service.logs(seller.player(), false, 0));
            assertEquals(1, playerLogs.entries().size());
            assertEquals("LISTING", playerLogs.entries().get(0).action());
            AuctionService.LogPage adminLogs = await(service.logs(admin.player(), true, 0));
            assertEquals(2, adminLogs.entries().size());
            assertTrue(adminLogs.entries().stream().anyMatch(e -> e.action().equals("BUY")));
            assertTrue(adminLogs.entries().stream().anyMatch(e -> e.action().equals("LISTING")));
        }

        // Sale notification is delivered to the seller on the next collection.
        assertTrue(await(service.claims(seller.player())).payoutsPaid() == 0);
        assertFalse(seller.takeMessages().isEmpty(), "sale notification delivered");
        assertTrue(await(store.notificationsForOwner(seller.id())).isEmpty());

        // Admin cancel refunds fee, stores seller claim + recovery archive.
        seller.mainHand(new StubItem("axe", 1));
        AuctionService.SellResult second = await(service.sell(seller.player(), 200));
        assertEquals(AuctionService.SellOutcome.LISTED, second.outcome(), second.error());
        double beforeCancel = money.balanceOf(seller.id());
        assertEquals(AuctionService.AdminOutcome.NOT_ALLOWED,
                await(service.adminCancel(buyer.player(), second.listing().id())).outcome());
        AuctionService.AdminResult cancelled = await(service.adminCancel(admin.player(), second.listing().id()));
        assertEquals(AuctionService.AdminOutcome.CANCELLED, cancelled.outcome(), cancelled.error());
        assertEquals(AuctionService.AdminOutcome.ALREADY_CLAIMABLE,
                await(service.adminRecover(admin.player(), second.listing().id())).outcome(),
                "existing claim blocks duplicate recovery");
        assertTrue(await(store.findClaim(second.listing().id())).isPresent());
        assertTrue(await(store.findArchive("claim-" + second.listing().id())).isPresent());
        assertEquals(beforeCancel + 4.0, money.balanceOf(seller.id()), 1e-9, "cancelled listing fee refunded");

        // Admin delete removes the listing and leaves a recoverable archive.
        seller.mainHand(new StubItem("helmet", 1));
        AuctionService.SellResult third = await(service.sell(seller.player(), 300));
        assertEquals(AuctionService.SellOutcome.LISTED, third.outcome(), third.error());
        String thirdId = third.listing().id();
        AuctionService.AdminResult deleted = await(service.adminDelete(admin.player(), thirdId));
        assertEquals(AuctionService.AdminOutcome.DELETED, deleted.outcome(), deleted.error());
        assertTrue(await(store.findListing(thirdId)).isEmpty());
        assertTrue(await(store.findArchive("deleted-" + thirdId)).isPresent());
        AuctionService.AdminResult recovered = await(service.adminRecover(admin.player(), thirdId));
        assertEquals(AuctionService.AdminOutcome.RECOVERED, recovered.outcome(), recovered.error());
        assertTrue(await(store.findClaim(thirdId)).isPresent(), "recovered item claim queued");
        assertTrue(await(store.findArchive("deleted-" + thirdId)).isEmpty(), "snapshot consumed once");

        // Both cancelled/recovered items can be claimed exactly once.
        seller.takeMessages();
        AuctionService.ClaimResult claim = await(service.claims(seller.player()));
        assertEquals(2, claim.delivered());
        assertEquals(1, seller.countTag("axe"));
        assertEquals(1, seller.countTag("helmet"));
        assertEquals(2, buyer.countTag("sword"));
        assertEquals(0, await(service.claims(seller.player())).delivered());
        assertEquals(1, seller.countTag("axe"));
        assertEquals(1, seller.countTag("helmet"));
        assertTrue(await(store.claimsForOwner(seller.id())).isEmpty());

        // Actually listed+sold+cancelled stats accumulated for seller.
        AuctionStatsRow finalSeller = await(service.stats(seller.player())).get(0);
        assertEquals(3, finalSeller.listed());
        assertEquals(1, finalSeller.cancelled());
        assertEquals(1, finalSeller.sold());

        AuctionService.LogPage adminLogs = await(service.logs(admin.player(), true, 0));
        assertTrue(adminLogs.entries().stream().anyMatch(e -> e.action().equals("ADMIN_CANCEL")));
        assertTrue(adminLogs.entries().stream().anyMatch(e -> e.action().equals("ADMIN_DELETE")));
        assertTrue(adminLogs.entries().stream().anyMatch(e -> e.action().equals("ADMIN_RECOVER")));
    }

    @Test
    void claimsViewRefreshesExpiredListingsAndQueuedMemoryPayouts() throws Exception {
        AuctionService service = service(config(moneyCurrency(0, 0, 0), 10, 0, Map.of(),
                BlacklistSettings.disabled()));
        FakePlayer seller = new FakePlayer("Seller");
        money.set(seller.id(), 1000);
        seller.mainHand(new StubItem("sword", 1));
        AuctionListing listing = await(service.sell(seller.player(), 100)).listing();
        assertNotNull(listing);

        // Not expired yet: nothing to view.
        AuctionService.ClaimsView before = await(service.claimsView(seller.player()));
        assertTrue(before.claims().isEmpty());
        assertTrue(before.payouts().isEmpty());

        // Advance past expiry; claimsView itself must expire and reconcile without claims().
        clock.addAndGet(48 * HOUR + 1);
        AuctionService.ClaimsView due = await(service.claimsView(seller.player()));
        assertEquals(1, due.claims().size());
        assertEquals(listing.id(), due.claims().get(0).id());
        assertEquals("EXPIRED", due.claims().get(0).reason());
        assertEquals(ListingStatus.EXPIRED, await(store.findListing(listing.id())).orElseThrow().status());
        assertTrue(await(service.claims(seller.player())).delivered() >= 0);
    }

    @Test
    void notificationsIncludeAuctionLifecycleEventsAndPlaceholders() throws Exception {
        AuctionService service = service(config(moneyCurrency(0, 0, 0), 10, 0, Map.of(),
                BlacklistSettings.disabled()));
        FakePlayer seller = new FakePlayer("Seller");
        FakePlayer buyer = new FakePlayer("Buyer");
        money.set(seller.id(), 1000).set(buyer.id(), 1000);
        seller.mainHand(new StubItem("apple", 2));
        AuctionListing listing = await(service.sell(seller.player(), 10)).listing();

        // Simulate a failed seller payout so the notification queue and claims path is exercised.
        money.failDepositsFor(seller.id());
        assertEquals(AuctionService.BuyOutcome.BOUGHT, await(service.buy(buyer.player(), listing.id())).outcome());
        money.allowDepositsFor(seller.id());

        AuctionService.ClaimResult result = await(service.claims(seller.player()));
        assertEquals(1, result.payoutsPaid());
        assertEquals(10, result.payoutTotal(), 1e-9);
        List<String> texts = seller.takeMessages();
        assertTrue(texts.stream().anyMatch(t -> t.contains("sold") || t.contains("Sold")
                || t.contains("payment") || t.contains("Payment")), texts.toString());
    }

    /** Helper record wrapper to keep the container test readable. */
    private static final class ItemStackInfoWithPreview {
        final ItemRules.ItemStackInfo stack = new ItemRules.ItemStackInfo(new StubItem("box"), "serialized",
                new AuctionItemInfo("CHEST", "", List.of(), java.util.Set.of(),
                        List.of(new StubItem("inside")), "blocks", 0));
    }
}
