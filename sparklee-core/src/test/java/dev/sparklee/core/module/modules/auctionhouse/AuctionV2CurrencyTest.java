package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.module.modules.economy.MoneyProvider;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionV2CurrencyTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.v2.currency");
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
        clock = new AtomicLong(START);
        online = new ArrayList<>();
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private static CurrencySettings currency(String id, String backend, String symbol, int decimals,
            double max, int hours, double feePct, double feeFlat, double taxPct, double start) {
        return new CurrencySettings(id, true, backend, id.toUpperCase(), symbol, decimals,
                max, hours, feePct, feeFlat, taxPct, start);
    }

    private static AuctionHouseConfig config(String defaultCurrency, Map<String, CurrencySettings> currencies) {
        return new AuctionHouseConfig(100_000.0, 10, 2.0, 0.0, 48,
                0.0, 0, Map.of(), defaultCurrency, currencies, true,
                AuctionHouseConfig.defaultCategories(), BlacklistSettings.disabled(), WebhookSettings.defaults(),
                AnnouncementSettings.defaults(), AuctionHouseConfig.defaultGuiIcons(),
                FormattingSettings.defaults(), SyncSettings.defaults());
    }

    private AuctionService service(AuctionHouseConfig config) {
        CurrencyRegistry registry = CurrencyRegistry.from(config, economy, database, LOGGER);
        return new AuctionService(store, registry, scheduler, config, LOGGER, clock::get, () -> online,
                null, null, null);
    }

    @Test
    void registryBindsBackendsAndExplainsUnavailableCurrencies() throws Exception {
        Map<String, CurrencySettings> currencies = new LinkedHashMap<>();
        currencies.put("money", currency("money", "shared", "", 2, 100_000, 48, 2, 0, 0, 0));
        currencies.put("gems", currency("gems", "sparklee", "GEM ", 0, 10_000, 12, 0, 1, 5, 250));
        currencies.put("vaulty", currency("vaulty", "vault", "V", 2, 100_000, 48, 0, 0, 0, 0));
        currencies.put("unlocked", currency("unlocked", "vaultunlocked", "U", 2, 100_000, 48, 0, 0, 0, 0));
        currencies.put("ph", currency("ph", "placeholder", "P", 2, 100_000, 48, 0, 0, 0, 0));
        AuctionHouseConfig config = config("money", currencies);

        money.id("vault");
        CurrencyRegistry registry = CurrencyRegistry.from(config, economy, database, LOGGER);

        assertTrue(registry.wallet("money").available());
        assertTrue(registry.wallet("gems").available());
        // Active provider id is vault, so vault matches and vaultunlocked does not.
        assertTrue(registry.wallet("vaulty").available(), "vault backend matches active vault provider");
        assertFalse(registry.wallet("unlocked").available());
        assertTrue(registry.wallet("unlocked").unavailableReason().contains("active economy provider is vault"),
                registry.wallet("unlocked").unavailableReason());
        assertFalse(registry.wallet("ph").available());
        assertEquals(CurrencyRegistry.PLACEHOLDER_REASON, registry.wallet("ph").unavailableReason());
        assertTrue(registry.wallet("ph").unavailableReason().contains("PlaceholderAPI only reads values"));
        assertEquals("money", registry.defaultCurrency());
        assertEquals(registry.wallet("money"), registry.wallet(""));

        money.id("vaultunlocked");
        CurrencyRegistry unlocked = CurrencyRegistry.from(config, economy, database, LOGGER);
        assertTrue(unlocked.wallet("unlocked").available());
        assertFalse(unlocked.wallet("vaulty").available());

        // No active economy provider: shared/vault are unavailable, built-in ledger still works.
        economy.clear(money);
        CurrencyRegistry none = CurrencyRegistry.from(config, economy, database, LOGGER);
        assertFalse(none.wallet("money").available());
        assertTrue(none.wallet("money").unavailableReason().contains("not active"));
        assertTrue(none.wallet("gems").available());

    }

    @Test
    void sparkleeLedgerIsAtomicAndSeparatePerCurrency() throws Exception {
        Map<String, CurrencySettings> currencies = new LinkedHashMap<>();
        currencies.put("gems", currency("gems", "sparklee", "GEM ", 0, 10_000, 12, 0, 1, 5, 250));
        currencies.put("rubies", currency("rubies", "sparklee", "RUBY ", 2, 10_000, 12, 0, 1, 5, 50));
        AuctionHouseConfig config = config("gems", currencies);
        CurrencyRegistry registry = CurrencyRegistry.from(config, economy, database, LOGGER);
        UUID player = UUID.randomUUID();

        CurrencyWallet gems = registry.wallet("gems");
        CurrencyWallet rubies = registry.wallet("rubies");
        assertEquals(250.0, await(gems.balance(player, "P")), 1e-9);
        assertEquals(50.0, await(rubies.balance(player, "P")), 1e-9);
        assertFalse(await(gems.withdraw(player, "P", 300.0)), "overdraft is rejected");
        assertEquals(250.0, await(gems.balance(player, "P")), 1e-9);
        assertTrue(await(gems.withdraw(player, "P", 100.0)));
        assertEquals(150.0, await(gems.balance(player, "P")), 1e-9);
        assertEquals(50.0, await(rubies.balance(player, "P")), 1e-9, "currencies never mix");
        assertTrue(await(gems.deposit(player, "P", 25.0)));
        assertEquals(175.0, await(gems.balance(player, "P")), 1e-9);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> gems.deposit(player, "P", -1.0));
        assertEquals("GEM175", gems.format(175.0));
        assertEquals("RUBY50.00", rubies.format(50.0));
    }

    @Test
    void multiCurrencySaleAndPurchaseUseEachCurrencysFeeTaxAndLedger() throws Exception {
        Map<String, CurrencySettings> currencies = new LinkedHashMap<>();
        currencies.put("money", currency("money", "shared", "", 2, 20_000, 24, 2.0, 0.0, 10.0, 0));
        currencies.put("gems", currency("gems", "sparklee", "GEM ", 0, 10_000, 12, 0.0, 1.0, 5.0, 5000));
        AuctionHouseConfig config = config("money", currencies);
        AuctionService service = service(config);
        await(service.recover());
        FakePlayer seller = new FakePlayer("Seller");
        FakePlayer buyer = new FakePlayer("Buyer");
        money.set(seller.id(), 1000.0).set(buyer.id(), 10_000.0);

        // List in gems: flat 1 gem fee, 12h duration, no shared-money movement.
        seller.mainHand(new StubItem("gem-sword", 2));
        AuctionService.SellResult gemSale = await(service.sell(seller.player(), 1000.0, "gems"));
        assertEquals(AuctionService.SellOutcome.LISTED, gemSale.outcome(), gemSale.error());
        assertEquals("gems", gemSale.listing().currencyId());
        assertEquals(1.0, gemSale.fee(), 1e-9);
        assertEquals(50.0, gemSale.listing().tax(), 1e-9);
        assertEquals(START + 12 * HOUR, gemSale.listing().expiresAt());
        assertEquals(1000.0, money.balanceOf(seller.id()), 1e-9, "shared money untouched");
        assertEquals(4999.0, await(service.currencies().wallet("gems").balance(seller.id(), "Seller")), 1e-9);

        AuctionService.BuyResult gemBuy = await(service.buy(buyer.player(), gemSale.listing().id()));
        assertEquals(AuctionService.BuyOutcome.BOUGHT, gemBuy.outcome(), gemBuy.error());
        assertEquals(2, buyer.countTag("gem-sword"));
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9, "buyer shared money untouched");
        assertEquals(4000.0, await(service.currencies().wallet("gems").balance(buyer.id(), "Buyer")), 1e-9);
        assertEquals(5949.0, await(service.currencies().wallet("gems").balance(seller.id(), "Seller")), 1e-9,
                "seller receives price minus 5% tax");

        // List in money: 2% fee (2 coins), 10% tax (10 coins), 24h duration.
        seller.mainHand(new StubItem("coin-sword", 1));
        AuctionService.SellResult coinSale = await(service.sell(seller.player(), 100.0, "money"));
        assertEquals(AuctionService.SellOutcome.LISTED, coinSale.outcome(), coinSale.error());
        assertEquals("money", coinSale.listing().currencyId());
        assertEquals(2.0, coinSale.fee(), 1e-9);
        assertEquals(10.0, coinSale.listing().tax(), 1e-9);
        assertEquals(START + 24 * HOUR, coinSale.listing().expiresAt());
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9);
        assertEquals(AuctionService.BuyOutcome.BOUGHT,
                await(service.buy(buyer.player(), coinSale.listing().id())).outcome());
        assertEquals(9_900.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(1_088.0, money.balanceOf(seller.id()), 1e-9, "seller receives price minus 10% tax");

        List<AuctionStatsRow> sellerStats = await(service.stats(seller.player()));
        assertEquals(2, sellerStats.size());
        AuctionStatsRow coins = sellerStats.stream().filter(row -> row.currencyId().equals("money")).findFirst().orElseThrow();
        AuctionStatsRow gems = sellerStats.stream().filter(row -> row.currencyId().equals("gems")).findFirst().orElseThrow();
        assertEquals(1, coins.listed());
        assertEquals(1, coins.sold());
        assertEquals(90.0, coins.earned(), 1e-9);
        assertEquals(1, gems.listed());
        assertEquals(1, gems.sold());
        assertEquals(950.0, gems.earned(), 1e-9);
        AuctionStatsRow buyerGems = await(service.stats(buyer.player())).stream()
                .filter(row -> row.currencyId().equals("gems")).findFirst().orElseThrow();
        assertEquals(1, buyerGems.bought());
        assertEquals(1000.0, buyerGems.spent(), 1e-9);
    }

    @Test
    void perCurrencyPriceLimitsAndDisabledCurrencyRejection() throws Exception {
        Map<String, CurrencySettings> currencies = new LinkedHashMap<>();
        currencies.put("money", currency("money", "shared", "", 2, 20_000, 24, 2.0, 0.0, 0.0, 0));
        currencies.put("gems", currency("gems", "sparklee", "GEM ", 0, 10_000, 12, 0.0, 1.0, 0.0, 5000));
        currencies.put("ph", currency("ph", "placeholder", "P", 2, 100_000, 48, 0.0, 0.0, 0.0, 0));
        AuctionHouseConfig config = config("money", currencies);
        AuctionService service = service(config);
        FakePlayer seller = new FakePlayer("Seller");
        money.set(seller.id(), 1000.0);

        seller.mainHand(new StubItem("sword", 1));
        AuctionService.SellResult tooHighGems = await(service.sell(seller.player(), 15_000.0, "gems"));
        assertEquals(AuctionService.SellOutcome.INVALID_PRICE, tooHighGems.outcome());
        assertEquals("gems", tooHighGems.currencyId());
        assertNotNull(seller.mainHand(), "rejected sale keeps item");

        AuctionService.SellResult allowedMoney = await(service.sell(seller.player(), 15_000.0, "money"));
        assertEquals(AuctionService.SellOutcome.LISTED, allowedMoney.outcome(), allowedMoney.error());
        assertEquals(300.0, allowedMoney.fee(), 1e-9);
        assertEquals("money", allowedMoney.listing().currencyId());

        seller.mainHand(new StubItem("sword2", 1));
        AuctionService.SellResult placeholder = await(service.sell(seller.player(), 10.0, "ph"));
        assertEquals(AuctionService.SellOutcome.CURRENCY_UNAVAILABLE, placeholder.outcome());
        assertTrue(placeholder.error().contains("PlaceholderAPI only reads values"), placeholder.error());
        assertNotNull(seller.mainHand());

        AuctionService.SellResult unknown = await(service.sell(seller.player(), 10.0, "not-a-currency"));
        assertEquals(AuctionService.SellOutcome.CURRENCY_UNAVAILABLE, unknown.outcome());
        assertTrue(unknown.error().contains("not enabled"), unknown.error());

        // A listing stored in an unavailable currency cannot be bought even with money available.
        long now = clock.get();
        AuctionListing locked = new AuctionListing(UUID.randomUUID().toString(), seller.id(), "Seller",
                ItemCodec.encode(new StubItem("locked", 1)), 10.0, 0, now, now + HOUR,
                ListingStatus.ACTIVE, null, null, null, "ph", 0, "other", "locked", null, 0, now);
        await(store.insertListing(locked));
        FakePlayer buyer = new FakePlayer("Buyer");
        AuctionService.BuyResult result = await(service.buy(buyer.player(), locked.id()));
        assertEquals(AuctionService.BuyOutcome.CURRENCY_UNAVAILABLE, result.outcome());
        assertTrue(result.error().contains("PlaceholderAPI"), result.error());
        assertEquals(0, buyer.countTag("locked"));
    }

    @Test
    void queuedPayoutsArePaidPerCurrencyAndReportedSeparately() throws Exception {
        Map<String, CurrencySettings> currencies = new LinkedHashMap<>();
        currencies.put("money", currency("money", "shared", "", 2, 20_000, 24, 2.0, 0.0, 0.0, 0));
        currencies.put("gems", currency("gems", "sparklee", "GEM ", 0, 10_000, 12, 0.0, 1.0, 0.0, 5000));
        AuctionHouseConfig config = config("money", currencies);
        AuctionService service = service(config);
        await(service.recover());
        FakePlayer owner = new FakePlayer("Owner");
        money.set(owner.id(), 100.0);
        await(store.insertPayoutIfAbsent(new AuctionPayout(
                "sale-money", owner.id(), "Owner", 25.0, "SALE", START, "money")));
        await(store.insertPayoutIfAbsent(new AuctionPayout(
                "sale-gems", owner.id(), "Owner", 40.0, "SALE", START + 1, "gems")));

        AuctionService.ClaimResult result = await(service.claims(owner.player()));

        assertFalse(result.error());
        assertEquals(2, result.payoutsPaid());
        assertEquals(65.0, result.payoutTotal(), 1e-9);
        assertEquals(25.0, result.payoutsByCurrency().get("money"), 1e-9);
        assertEquals(40.0, result.payoutsByCurrency().get("gems"), 1e-9);
        assertEquals(125.0, money.balanceOf(owner.id()), 1e-9);
        assertEquals(5040.0, await(service.currencies().wallet("gems").balance(owner.id(), "Owner")), 1e-9);
        assertTrue(await(store.payoutsForOwner(owner.id())).isEmpty());
        assertEquals("GEM40", service.format(40.0, "gems"));
    }
}
