package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionV2WebhookTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.v2.webhook");
    private static final long START = 1_700_000_000_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private record Received(String method, String contentType, String userAgent, String body) {
    }

    private HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile int status = 204;
    private Messages messages;

    @BeforeEach
    void setUp() throws Exception {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle("auctionhouse");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        received.clear();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        received.add(new Received(exchange.getRequestMethod(),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                exchange.getRequestHeaders().getFirst("User-Agent"), body));
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/webhooks/123/super-secret-token";
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private AuctionListing listing(FakePlayer seller) {
        String item = ItemCodec.encode(new StubItem("sword", 2));
        return new AuctionListing("listing-1", seller.id(), "Seller", item, 100, 0,
                START, START + 3_600_000L, ListingStatus.SOLD, UUID.randomUUID(), "Buyer", START + 10,
                "money", 0, "weapons", "sword", null, 1, START + 10);
    }

    private static WebhookSettings settings(boolean enabled, String url, boolean listings, boolean purchases) {
        return new WebhookSettings(enabled, url, listings, purchases, "AH Bot", "", 3);
    }

    @Test
    void disabledAndFlagSuppressedWebhooksSendNothing() throws Exception {
        WebhookNotifier disabled = new WebhookNotifier(settings(false, url(), true, true),
                messages, new TestScheduler(), LOGGER);
        assertFalse(disabled.enabled());
        await(disabled.notifyListing(listing(new FakePlayer("Seller")), "$100.00"));
        await(disabled.notifyPurchase(listing(new FakePlayer("Seller")), "$100.00"));
        assertTrue(received.isEmpty());

        WebhookNotifier flagsOff = new WebhookNotifier(settings(true, url(), false, false),
                messages, new TestScheduler(), LOGGER);
        assertTrue(flagsOff.enabled());
        await(flagsOff.notifyListing(listing(new FakePlayer("Seller")), "$100.00"));
        await(flagsOff.notifyPurchase(listing(new FakePlayer("Seller")), "$100.00"));
        assertTrue(received.isEmpty());
    }

    @Test
    void enabledWebhookPostsAsyncJsonForListingAndPurchase() throws Exception {
        WebhookNotifier notifier = new WebhookNotifier(settings(true, url(), true, true),
                messages, new TestScheduler(), LOGGER);
        FakePlayer seller = new FakePlayer("Seller");
        FakePlayer buyer = new FakePlayer("Buyer");

        await(notifier.notifyListing(listing(seller), "$100.00"));
        assertEquals(1, received.size());
        Received listing = received.get(0);
        assertEquals("POST", listing.method());
        assertEquals("application/json", listing.contentType());
        assertEquals("SparkleeCore-AuctionHouse", listing.userAgent());
        assertTrue(listing.body().contains("\"username\":\"AH Bot\""), listing.body());
        assertTrue(listing.body().contains("\"title\":\"New auction listing\""), listing.body());
        assertTrue(listing.body().contains("Seller"), listing.body());
        assertTrue(listing.body().contains("$100.00"), listing.body());
        assertTrue(listing.body().contains("\"color\":3066993"), listing.body());

        await(notifier.notifyPurchase(listing(seller), "$100.00"));
        assertEquals(2, received.size());
        Received purchase = received.get(1);
        assertTrue(purchase.body().contains("\"title\":\"Auction purchase\""), purchase.body());
        assertTrue(purchase.body().contains("Buyer"), purchase.body());
        assertTrue(purchase.body().contains("Seller"), purchase.body());
        assertTrue(purchase.body().contains("$100.00"), purchase.body());
    }

    @Test
    void serviceTriggersWebhookForSellAndBuy() throws Exception {
        TestScheduler scheduler = new TestScheduler();
        DatabaseService database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), scheduler);
        database.start();
        try {
            AuctionStore store = new AuctionStore(database);
            await(store.ready());
            FakeEconomy money = new FakeEconomy();
            EconomyService economy = new EconomyService();
            economy.publish(money);
            Map<String, CurrencySettings> currencies = new LinkedHashMap<>();
            currencies.put("money", new CurrencySettings("money", true, "shared", "Coins", "", 2,
                    1_000_000, 48, 0, 0, 0, 0));
            WebhookSettings settings = settings(true, url(), true, true);
            AuctionHouseConfig config = new AuctionHouseConfig(1_000_000.0, 10, 0.0, 0.0, 48, 0.0, 0,
                    Map.of(), "money", currencies, true, AuctionHouseConfig.defaultCategories(),
                    BlacklistSettings.disabled(), settings, AnnouncementSettings.defaults(),
                    AuctionHouseConfig.defaultGuiIcons(), FormattingSettings.defaults(), SyncSettings.defaults());
            AtomicLong clock = new AtomicLong(START);
            List<Player> online = new ArrayList<>();
            WebhookNotifier notifier = new WebhookNotifier(settings, messages, scheduler, LOGGER);
            AuctionService service = new AuctionService(store,
                    CurrencyRegistry.from(config, economy, database, LOGGER), scheduler, config, LOGGER,
                    clock::get, () -> online, notifier, null, messages);
            await(service.recover());
            FakePlayer seller = new FakePlayer("Seller");
            FakePlayer buyer = new FakePlayer("Buyer");
            money.set(seller.id(), 1000).set(buyer.id(), 1000);
            seller.mainHand(new StubItem("sword", 1));
            AuctionListing listing = await(service.sell(seller.player(), 100)).listing();
            assertEquals(1, received.size(), "listing webhook fired");
            assertTrue(received.get(0).body().contains("New auction listing"), received.get(0).body());
            assertEquals(AuctionService.BuyOutcome.BOUGHT,
                    await(service.buy(buyer.player(), listing.id())).outcome());
            assertEquals(2, received.size(), "purchase webhook fired");
            assertTrue(received.get(1).body().contains("Auction purchase"), received.get(1).body());
            assertTrue(received.get(1).body().contains("Buyer"), received.get(1).body());
        } finally {
            database.close();
        }
    }

    @Test
    void failedWebhookLogsOnceWithoutLeakingUrlOrSecret() throws Exception {
        status = 500;
        List<LogRecord> records = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    records.add(record);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        LOGGER.addHandler(handler);
        try {
            WebhookNotifier notifier = new WebhookNotifier(settings(true, url(), true, true),
                    messages, new TestScheduler(), LOGGER);
            FakePlayer seller = new FakePlayer("Seller");
            Exception first = null;
            try {
                await(notifier.notifyListing(listing(seller), "$100.00"));
            } catch (ExecutionException ex) {
                first = ex;
            }
            assertNotNull(first, "HTTP 500 completes exceptionally");
            assertTrue(first.getCause().getMessage().contains("webhook HTTP 500"));
            assertFalse(first.getCause().getMessage().contains("super-secret-token"));
            assertFalse(first.getCause().getMessage().contains("127.0.0.1"));

            // Further failures do not spam logs; URL is still never present.
            try {
                await(notifier.notifyPurchase(listing(seller), "$100.00"));
            } catch (ExecutionException ignored) {
            }
            assertEquals(2, received.size());
            assertEquals(1, records.size(), "warn once");
            String message = records.get(0).getMessage();
            assertTrue(message.contains("HTTP 500"), message);
            assertTrue(message.contains("listing-1"), message);
            assertTrue(message.contains("URL omitted"), message);
            assertFalse(message.contains("super-secret-token"), message);
            assertFalse(message.contains("http://"), message);
            assertFalse(message.contains("127.0.0.1"), message);
        } finally {
            LOGGER.removeHandler(handler);
            status = 204;
        }
    }

    @Test
    void actionBarAnnouncementsAreThrottledAndDisabledHonorsFlag() {
        AtomicLong clock = new AtomicLong(START);
        TestScheduler scheduler = new TestScheduler();
        FakePlayer one = new FakePlayer("One");
        FakePlayer two = new FakePlayer("Two");
        List<Player> online = new ArrayList<>();
        online.add(one.player());
        online.add(two.player());
        ActionBarAnnouncer announcer = new ActionBarAnnouncer(new AnnouncementSettings(true, 5),
                messages, scheduler, () -> online, clock::get);
        assertTrue(announcer.enabled());

        announcer.announce("announce.listed", "seller", "Seller", "price", "$100");
        assertEquals(1, one.takeActionBars().size());
        assertEquals(1, two.takeActionBars().size());
        assertTrue(one.takeActionBars().isEmpty());

        clock.addAndGet(4_999);
        announcer.announce("announce.listed", "seller", "Seller", "price", "$100");
        assertTrue(one.takeActionBars().isEmpty(), "throttled within 5s window");
        assertTrue(two.takeActionBars().isEmpty());

        clock.addAndGet(1);
        announcer.announce("announce.sold", "buyer", "Buyer", "seller", "Seller", "price", "$100");
        assertEquals(1, one.takeActionBars().size());
        assertEquals(1, two.takeActionBars().size());

        FakePlayer third = new FakePlayer("Three");
        ActionBarAnnouncer off = new ActionBarAnnouncer(new AnnouncementSettings(false, 5),
                messages, scheduler, () -> List.of(third.player()), clock::get);
        assertFalse(off.enabled());
        off.announce("announce.listed", "seller", "Seller", "price", "$1");
        assertTrue(third.takeActionBars().isEmpty());
    }

    private static final class Holder {
    }
}
