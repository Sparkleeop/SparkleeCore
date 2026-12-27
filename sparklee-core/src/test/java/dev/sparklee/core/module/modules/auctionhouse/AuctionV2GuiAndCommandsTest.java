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
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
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
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionV2GuiAndCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.v2.gui");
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
    private Messages messages;
    private RecordingView view;
    private AuctionGuiController gui;
    private AuctionHouseCommands commands;
    private FakePlayer seller;
    private FakePlayer buyer;

    @BeforeEach
    void setUp() throws Exception {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle("auctionhouse");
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
                24, 2.0, 0.0, 10.0, 0));
        currencies.put("gems", new CurrencySettings("gems", true, "sparklee", "Gems", "GEM ", 0, 10_000,
                12, 0.0, 1.0, 5.0, 5000));
        currencies.put("ph", new CurrencySettings("ph", true, "placeholder", "Placeholder", "P", 2, 100_000,
                48, 0.0, 0.0, 0.0, 0));
        Map<String, CategorySettings> categories = new LinkedHashMap<>();
        categories.put("all", new CategorySettings("all", true, "All", List.of(), GuiIcon.material("CHEST")));
        categories.put("weapons", new CategorySettings("weapons", true, "Weapons", List.of("SWORD"),
                GuiIcon.material("IRON_SWORD")));
        categories.put("blocks", new CategorySettings("blocks", true, "Blocks", List.of("STONE"),
                GuiIcon.material("STONE")));
        config = new AuctionHouseConfig(1_000_000.0, 10, 0.0, 0.0, 48, 0.0, 0, Map.of(),
                "money", currencies, true, categories, BlacklistSettings.disabled(),
                WebhookSettings.defaults(), AnnouncementSettings.defaults(),
                AuctionHouseConfig.defaultGuiIcons(), FormattingSettings.defaults(), SyncSettings.defaults());
        service = new AuctionService(store, CurrencyRegistry.from(config, economy, database, LOGGER),
                scheduler, config, LOGGER, clock::get, () -> online, null, null, messages);
        await(service.recover());
        view = new RecordingView();
        gui = new AuctionGuiController(service, messages, scheduler, LOGGER, view);
        commands = new AuctionHouseCommands(service, gui, messages, scheduler, LOGGER);
        seller = new FakePlayer("Seller").grant(AuctionHouseCommands.PERMISSION_USE);
        buyer = new FakePlayer("Buyer").grant(AuctionHouseCommands.PERMISSION_USE);
        money.set(seller.id(), 1000).set(buyer.id(), 10_000);
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private boolean run(CommandSender sender, String name, String... args) {
        Command command = new Command(name) {
            @Override
            public boolean execute(CommandSender commandSender, String label, String[] commandArgs) {
                return false;
            }

            @Override
            public List<String> tabComplete(CommandSender commandSender, String alias, String[] commandArgs) {
                return List.of();
            }
        };
        return commands.onCommand(sender, command, name, args);
    }

    private static int optionIndex(AuctionMenu menu, String id) {
        for (int i = 0; i < menu.options().size(); i++) {
            if (menu.options().get(i).id().equals(id)) {
                return i;
            }
        }
        throw new AssertionError("option not found: " + id + " in " + menu.options());
    }

    private AuctionListing insertListing(String id, UUID owner, String tag, double price, String currency,
            String category, String search, String preview) throws Exception {
        String item = ItemCodec.encode(new StubItem(tag, 1));
        AuctionListing listing = new AuctionListing(id, owner, "Seller", item, price, 0, START,
                START + HOUR, ListingStatus.ACTIVE, null, null, null, currency, 0, category, search, preview, 0, START);
        await(store.insertListing(listing));
        return listing;
    }

    // ---- command price parsing and currency selling -----------------------

    @Test
    void priceParserAcceptsAbbreviationsAndRespectsMax() {
        assertEquals(100_000.0, AuctionHouseCommands.parsePrice("100k", 1_000_000), 1e-9);
        assertEquals(100_000.0, AuctionHouseCommands.parsePrice("100K", 1_000_000), 1e-9);
        assertEquals(1_500_000.0, AuctionHouseCommands.parsePrice("1.5m", 2_000_000), 1e-9);
        assertEquals(1_000_000_000.0, AuctionHouseCommands.parsePrice("1b", 1_000_000_000), 1e-9);
        assertEquals(1_000_000_000_000.0, AuctionHouseCommands.parsePrice("1t", 1_000_000_000_000.0), 1e-9);
        assertEquals(250.0, AuctionHouseCommands.parsePrice(" 250 ", 1000), 1e-9);
        assertNull(AuctionHouseCommands.parsePrice("1.5m", 1_000_000), "over max rejected");
        assertNull(AuctionHouseCommands.parsePrice("0", 1000));
        assertNull(AuctionHouseCommands.parsePrice("-1k", 1000));
        assertNull(AuctionHouseCommands.parsePrice("1.2.3m", 1000));
        assertNull(AuctionHouseCommands.parsePrice("k", 1000));
        assertNull(AuctionHouseCommands.parsePrice("1x", 1000));
        assertNull(AuctionHouseCommands.parsePrice("100.01", 100));
        assertNull(AuctionHouseCommands.parsePrice(null, 100));
    }

    @Test
    void sellCommandUsesExplicitCurrencyAbbreviationAndPerCurrencyValidation() throws Exception {
        seller.mainHand(new StubItem("gem-sword", 1));
        assertTrue(run(seller.player(), "ah", "sell", "1.5k", "gems"));
        List<String> messages = seller.takeMessages();
        assertTrue(messages.get(0).contains("Listed your item for GEM1500. Listing fee: GEM1."),
                messages.toString());
        assertEquals(4999.0, await(service.currencies().wallet("gems").balance(seller.id(), "Seller")), 1e-9);
        assertEquals(1000.0, money.balanceOf(seller.id()), 1e-9, "shared balance untouched");
        List<AuctionListing> mine = await(service.myItems(seller.player()));
        assertEquals(1, mine.size());
        assertEquals("gems", mine.get(0).currencyId());
        assertEquals(1500.0, mine.get(0).price(), 1e-9);
        assertEquals(1.0, mine.get(0).fee(), 1e-9);

        seller.mainHand(new StubItem("too-expensive", 1));
        assertTrue(run(seller.player(), "ah", "sell", "10001", "gems"));
        assertTrue(seller.takeMessages().get(0).contains("GEM10000"), "max formatted in gems");
        assertNotNull(seller.mainHand());

        assertTrue(run(seller.player(), "ah", "sell", "10", "nope"));
        assertTrue(seller.takeMessages().get(0).contains("not enabled"));
        assertNotNull(seller.mainHand());
    }

    // ---- selectors, price prompt and preview --------------------------------

    @Test
    void currencySelectorPricePromptSellsInChosenCurrencyAndRejectsUnavailable() throws Exception {
        seller.mainHand(new StubItem("gem-axe", 2));
        AuctionMenu more = AuctionMenu.more(AuctionQuery.defaults(), START);
        gui.handleClick(seller.player(), more, AuctionMenu.SELL_SLOT);
        AuctionMenu selector = view.last().menu();
        assertEquals(AuctionMenu.Screen.CURRENCY, selector.screen());
        assertEquals("sell", selector.purpose());

        // Placeholder-backed currency is listed unavailable with a clear reason.
        int phIndex = optionIndex(selector, "ph");
        assertFalse(selector.options().get(phIndex).enabled());
        assertTrue(selector.options().get(phIndex).detail().contains("PlaceholderAPI"), selector.options().get(phIndex).detail());
        gui.handleClick(seller.player(), selector, phIndex);
        assertTrue(seller.takeMessages().get(0).contains("PlaceholderAPI"));
        assertEquals(AuctionMenu.Screen.CURRENCY, view.last().menu().screen());
        assertFalse(gui.inputManager().hasPending(seller.player()));

        // Select gems, get the price prompt, then complete it via chat.
        AuctionMenu reopened = view.last().menu();
        int gemsIndex = optionIndex(reopened, "gems");
        int closedBefore = seller.closedInventoryCount();
        gui.handleClick(seller.player(), reopened, gemsIndex);
        assertEquals(closedBefore + 1, seller.closedInventoryCount());
        assertTrue(gui.inputManager().hasPending(seller.player()));
        assertTrue(seller.takeMessages().stream().anyMatch(m -> m.contains("Gems") && m.contains("GEM10000")),
                seller.takeMessages().toString());
        assertTrue(gui.inputManager().handleChat(seller.player(), "1.5k"));
        assertFalse(gui.inputManager().hasPending(seller.player()));
        assertTrue(seller.takeMessages().stream().anyMatch(m -> m.contains("Listed your item for GEM1500")),
                seller.takeMessages().toString());
        assertEquals(4999.0, await(service.currencies().wallet("gems").balance(seller.id(), "Seller")), 1e-9);
        assertEquals(AuctionMenu.Screen.BROWSE, view.last().menu().screen());
        List<AuctionListing> mine = await(service.myItems(seller.player()));
        assertEquals(1, mine.size());
        assertEquals("gems", mine.get(0).currencyId());
        assertEquals(1500.0, mine.get(0).price(), 1e-9);
    }

    @Test
    void browseCategoryCurrencySortSelectorsAndCommandsUpdateQuery() throws Exception {
        UUID owner = seller.id();
        insertListing("money-sword", owner, "sword", 100, "money", "weapons", "sword sharpness", null);
        insertListing("money-stone", owner, "stone", 20, "money", "blocks", "stone bricks", null);
        insertListing("gem-axe", owner, "axe", 50, "gems", "weapons", "dragon axe", null);

        gui.openBrowse(buyer.player(), 0);
        AuctionMenu browse = view.last().menu();
        assertEquals(AuctionMenu.Screen.BROWSE, browse.screen());
        assertEquals(3, browse.totalListings());

        gui.handleClick(buyer.player(), browse, AuctionMenu.CATEGORY_SLOT);
        AuctionMenu categories = view.last().menu();
        assertEquals(AuctionMenu.Screen.CATEGORY, categories.screen());
        assertEquals(List.of("all", "weapons", "blocks"),
                categories.options().stream().map(AuctionMenu.Option::id).toList());
        gui.handleClick(buyer.player(), categories, optionIndex(categories, "weapons"));
        AuctionMenu weapons = view.last().menu();
        assertEquals(AuctionMenu.Screen.BROWSE, weapons.screen());
        assertEquals("weapons", weapons.query().category());
        assertEquals(2, weapons.totalListings());

        gui.handleClick(buyer.player(), weapons, AuctionMenu.CURRENCY_SLOT);
        AuctionMenu currencies = view.last().menu();
        assertEquals("", currencies.options().get(0).id(), "All option first when filtering");
        gui.handleClick(buyer.player(), currencies, optionIndex(currencies, "gems"));
        AuctionMenu gems = view.last().menu();
        assertEquals("gems", gems.query().currencyId());
        assertEquals(1, gems.totalListings());
        assertEquals("gem-axe", gems.listings().get(0).id());

        gui.handleClick(buyer.player(), gems, AuctionMenu.CATEGORY_SLOT);
        AuctionMenu backToCategories = view.last().menu();
        gui.handleClick(buyer.player(), backToCategories, optionIndex(backToCategories, "all"));
        AuctionMenu all = view.last().menu();
        assertEquals("all", all.query().category());
        assertEquals("gems", all.query().currencyId(), "category selection keeps an active currency filter");
        assertEquals(1, all.totalListings());

        gui.handleClick(buyer.player(), all, AuctionMenu.CURRENCY_SLOT);
        AuctionMenu filterCurrencies = view.last().menu();
        assertFalse(filterCurrencies.options().get(0).selected(), "All currency not selected while gems active");
        gui.handleClick(buyer.player(), filterCurrencies, 0);
        AuctionMenu unfiltered = view.last().menu();
        assertEquals("", unfiltered.query().currencyId());
        assertEquals(3, unfiltered.totalListings());

        gui.handleClick(buyer.player(), unfiltered, AuctionMenu.SORT_SLOT);
        AuctionMenu sorts = view.last().menu();
        assertEquals(List.of("newest", "oldest", "price_low", "price_high", "rarity"),
                sorts.options().stream().map(AuctionMenu.Option::id).toList());
        gui.handleClick(buyer.player(), sorts, optionIndex(sorts, "price_low"));
        AuctionMenu sorted = view.last().menu();
        assertEquals(AuctionSort.PRICE_LOW, sorted.query().sort());
        assertEquals(List.of("money-stone", "gem-axe", "money-sword"),
                sorted.listings().stream().map(AuctionListing::id).toList());

        // Command entry points map to the same queries.
        assertTrue(run(buyer.player(), "ah", "sort", "price_high"));
        assertEquals(AuctionSort.PRICE_HIGH, view.last().menu().query().sort());
        assertTrue(run(buyer.player(), "ah", "category", "weapons"));
        assertEquals("weapons", view.last().menu().query().category());
        assertTrue(run(buyer.player(), "ah", "currency", "gems"));
        assertEquals("gems", view.last().menu().query().currencyId());
        assertTrue(run(buyer.player(), "ah", "search", "dragon", "axe"));
        assertEquals("dragon axe", view.last().menu().query().search());
        assertEquals(1, view.last().menu().totalListings());

        assertTrue(run(buyer.player(), "ah", "category", "missing"));
        assertTrue(buyer.takeMessages().get(0).contains("Unknown category: missing"));
        assertTrue(run(buyer.player(), "ah", "currency", "missing"));
        assertTrue(buyer.takeMessages().get(0).contains("Unknown or disabled currency: missing"));
        assertTrue(run(buyer.player(), "ah", "sort", "bogus"));
        assertTrue(buyer.takeMessages().get(0).contains("Usage: /ah sort"));
        assertTrue(run(buyer.player(), "ah", "currency", "all"));
        assertEquals("", view.last().menu().query().currencyId());
    }

    @Test
    void rightClickOpensContainerPreviewOnlyWhenListingHasContents() throws Exception {
        String preview = ContainerPreview.encode(List.of(new StubItem("diamond", 3)));
        insertListing("with-preview", seller.id(), "shulker", 500, "money", "other", "shulker box", preview);
        insertListing("no-preview", buyer.id(), "sword", 50, "money", "weapons", "sword", null);

        gui.openBrowse(seller.player(), 0);
        AuctionMenu browse = view.last().menu();
        int withIndex = -1;
        int withoutIndex = -1;
        for (int i = 0; i < browse.listings().size(); i++) {
            if (browse.listings().get(i).id().equals("with-preview")) {
                withIndex = i;
            } else if (browse.listings().get(i).id().equals("no-preview")) {
                withoutIndex = i;
            }
        }
        assertTrue(withIndex >= 0 && withoutIndex >= 0);
        assertFalse(gui.handleRightClick(seller.player(), browse, withoutIndex));
        assertTrue(gui.handleRightClick(seller.player(), browse, withIndex));
        AuctionMenu previewMenu = view.last().menu();
        assertEquals(AuctionMenu.Screen.PREVIEW, previewMenu.screen());
        assertEquals("with-preview", previewMenu.selected().id());
        assertEquals(3, ContainerPreview.decode(previewMenu.selected().previewData()).get(0).getAmount());
        assertFalse(gui.handleRightClick(seller.player(), browse, 50));
        // Clicking the preview item itself does nothing; back returns to browse.
        int openedBefore = view.opened.size();
        gui.handleClick(seller.player(), previewMenu, 0);
        assertEquals(openedBefore, view.opened.size());
        gui.handleClick(seller.player(), previewMenu, AuctionMenu.BACK_SLOT);
        assertEquals(AuctionMenu.Screen.BROWSE, view.last().menu().screen());
    }

    // ---- search input -----------------------------------------------------

    @Test
    void chatSearchHandlesTextAndEmptyInput() throws Exception {
        SearchInputManager input = gui.inputManager();
        AuctionQuery query = AuctionQuery.defaults().withCategory("weapons");

        input.beginChat(buyer.player(), query);
        assertTrue(input.hasPending(buyer.player()));
        assertTrue(input.handleChat(buyer.player(), "  dragon sword  "));
        assertFalse(input.hasPending(buyer.player()));
        assertEquals("dragon sword", view.last().menu().query().search());
        assertEquals("weapons", view.last().menu().query().category());
        assertFalse(input.handleChat(buyer.player(), "stray text"), "unrelated chat is not consumed");

        input.beginChat(buyer.player(), query);
        buyer.takeMessages();
        assertTrue(input.handleChat(buyer.player(), "   "));
        assertTrue(buyer.takeMessages().stream().anyMatch(m -> m.contains("Search text was empty")));
        assertEquals("", view.last().menu().query().search());
    }

    @Test
    void signSearchJoinsLinesAndAnvilSearchRecordsRenameText() throws Exception {
        SearchInputManager input = gui.inputManager();
        buyer.at(new Location(null, 0, 0, 0));
        input.beginSign(buyer.player(), AuctionQuery.defaults());
        if (input.hasPending(buyer.player())) {
            input.completeSign(buyer.player(), new String[] {"dragon", "", "sword"});
            assertFalse(input.hasPending(buyer.player()));
            assertEquals("dragon sword", view.last().menu().query().search());
        } else {
            // Headless environments without a virtual-sign API fall back cleanly.
            assertTrue(buyer.takeMessages().stream().anyMatch(m -> m.contains("unavailable")));
        }

        // Anvil open itself falls back cleanly without a running server.
        buyer.takeMessages();
        input.beginAnvil(buyer.player(), AuctionQuery.defaults());
        if (input.hasPending(buyer.player())) {
            input.recordAnvilText(buyer.player(), "emerald");
            input.handleAnvilClose(buyer.player(), null);
            assertEquals("emerald", view.last().menu().query().search());
        } else {
            assertTrue(buyer.takeMessages().stream().anyMatch(m -> m.contains("unavailable")));
        }

        // Exercise the anvil text lifecycle directly with a pending anvil session.
        injectPending(input, buyer.player(), SearchInputManager.Mode.ANVIL,
                AuctionQuery.defaults().withCategory("weapons"), "");
        input.recordAnvilText(buyer.player(), "dragon");
        input.handleAnvilClose(buyer.player(), null);
        assertFalse(input.hasPending(buyer.player()));
        assertEquals("dragon", view.last().menu().query().search());
        assertEquals("weapons", view.last().menu().query().category());

        injectPending(input, buyer.player(), SearchInputManager.Mode.ANVIL, AuctionQuery.defaults(), "");
        input.completeAnvil(buyer.player(), "  golden apple  ");
        assertEquals("golden apple", view.last().menu().query().search());

        injectPending(input, buyer.player(), SearchInputManager.Mode.ANVIL, AuctionQuery.defaults(), "");
        buyer.takeMessages();
        input.handleAnvilClose(buyer.player(), null);
        assertTrue(buyer.takeMessages().stream().anyMatch(m -> m.contains("Search text was empty")));
        assertEquals("", view.last().menu().query().search());
    }

    private static void injectPending(SearchInputManager input, Player player,
            SearchInputManager.Mode mode, AuctionQuery query, String anvilText) throws Exception {
        Field field = SearchInputManager.class.getDeclaredField("pending");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<UUID, Object> map = (Map<UUID, Object>) field.get(input);
        Class<?> pendingClass = Class.forName(SearchInputManager.class.getName() + "$Pending");
        Constructor<?> ctor = pendingClass.getDeclaredConstructor(
                SearchInputManager.Mode.class, AuctionQuery.class, String.class, String.class);
        ctor.setAccessible(true);
        map.put(player.getUniqueId(), ctor.newInstance(mode, query, "", anvilText));
    }

    // ---- history click, menus, permissions, admin commands ----------------

    @Test
    void historyEntriesAreNotInteractiveAndUseServiceClock() throws Exception {
        seller.mainHand(new StubItem("apple", 1));
        AuctionListing listing = await(service.sell(seller.player(), 10)).listing();
        assertEquals(AuctionService.BuyOutcome.BOUGHT, await(service.buy(buyer.player(), listing.id())).outcome());
        AuctionService.HistoryPage history = await(service.history(seller.player(), 0));
        long renderedAt = service.now();
        AuctionMenu menu = AuctionMenu.history(history, AuctionQuery.defaults(), renderedAt);
        assertEquals(renderedAt, menu.now());
        assertEquals(AuctionMenu.Screen.HISTORY, menu.screen());
        assertEquals(AuctionMenu.ActionType.NONE, menu.actionFor(seller.id(), 0).type());
        assertEquals(AuctionMenu.ActionType.NONE, menu.actionFor(buyer.id(), 0).type());

        int openedBefore = view.opened.size();
        gui.handleClick(seller.player(), menu, 0);
        assertEquals(openedBefore, view.opened.size(), "sold history click must not open confirm/cancel");
    }

    @Test
    void telemetryMenusRespectPermissionsAndHelpReflectsGrants() throws Exception {
        FakePlayer limited = new FakePlayer("Limited").grant(AuctionHouseCommands.PERMISSION_USE);

        assertTrue(run(limited.player(), "ah", "stats"));
        assertTrue(limited.takeMessages().get(0).contains("do not have permission"));
        int openedBefore = view.opened.size();
        assertTrue(run(limited.player(), "ah", "history"));
        assertTrue(limited.takeMessages().get(0).contains("do not have permission"));
        assertTrue(run(limited.player(), "ah", "logs"));
        assertTrue(limited.takeMessages().get(0).contains("do not have permission"));
        assertTrue(run(limited.player(), "ah", "archive"));
        assertTrue(limited.takeMessages().get(0).contains("do not have permission"));
        assertTrue(run(limited.player(), "ah", "admin"));
        assertTrue(limited.takeMessages().get(0).contains("do not have permission"));
        assertEquals(openedBefore, view.opened.size());

        limited.grant(AuctionHouseCommands.PERMISSION_STATS, AuctionHouseCommands.PERMISSION_HISTORY,
                AuctionHouseCommands.PERMISSION_LOGS);
        assertTrue(run(limited.player(), "ah", "stats"));
        assertEquals(AuctionMenu.Screen.STATS, view.last().menu().screen());
        assertTrue(run(limited.player(), "ah", "history"));
        assertEquals(AuctionMenu.Screen.HISTORY, view.last().menu().screen());
        assertTrue(run(limited.player(), "ah", "logs"));
        assertEquals(AuctionMenu.Screen.LOGS, view.last().menu().screen());

        FakePlayer admin = new FakePlayer("Admin").grant(AuctionHouseCommands.PERMISSION_USE,
                AuctionService.ADMIN_PERMISSION);
        assertTrue(run(admin.player(), "ah", "archive"));
        assertEquals(AuctionMenu.Screen.ARCHIVE, view.last().menu().screen());
        assertTrue(run(admin.player(), "ah", "admin"));
        assertEquals(AuctionMenu.Screen.ADMIN, view.last().menu().screen());

        assertTrue(run(limited.player(), "ah", "help"));
        assertEquals(7, limited.takeMessages().size(), "base 4 lines + stats/history/logs");
        FakePlayer full = new FakePlayer("Full").grant(AuctionHouseCommands.PERMISSION_USE,
                AuctionHouseCommands.PERMISSION_STATS, AuctionHouseCommands.PERMISSION_HISTORY,
                AuctionHouseCommands.PERMISSION_LOGS, AuctionService.ADMIN_PERMISSION);
        assertTrue(run(full.player(), "ah", "help"));
        List<String> help = full.takeMessages();
        assertEquals(8, help.size(), "base 4 lines + stats/history/logs/admin");
        assertTrue(help.get(7).contains("/ah admin"));
    }

    @Test
    void adminCommandsCancelDeleteAndRecoverThroughPlayerFlow() throws Exception {
        FakePlayer admin = new FakePlayer("Admin").grant(AuctionHouseCommands.PERMISSION_USE,
                AuctionService.ADMIN_PERMISSION);
        seller.mainHand(new StubItem("sword", 1));
        AuctionListing first = await(service.sell(seller.player(), 100)).listing();
        assertTrue(run(admin.player(), "ah", "admin", "cancel", first.id()));
        assertTrue(admin.takeMessages().get(0).contains("Admin cancelled listing " + first.id()));
        assertTrue(await(store.findClaim(first.id())).isPresent());

        seller.mainHand(new StubItem("helmet", 1));
        AuctionListing second = await(service.sell(seller.player(), 100)).listing();
        assertTrue(run(admin.player(), "ah", "admin", "delete", second.id()));
        assertTrue(admin.takeMessages().get(0).contains("Admin deleted listing " + second.id()));
        assertTrue(await(store.findListing(second.id())).isEmpty());
        assertTrue(await(store.findArchive("deleted-" + second.id())).isPresent());

        assertTrue(run(admin.player(), "ah", "recover", second.id()));
        assertTrue(admin.takeMessages().get(0).contains("Recovered item"));
        assertTrue(await(store.findClaim(second.id())).isPresent());
        assertTrue(await(store.findArchive("deleted-" + second.id())).isEmpty());

        // Non-admins cannot call admin subcommands.
        seller.mainHand(new StubItem("apple", 1));
        AuctionListing third = await(service.sell(seller.player(), 10)).listing();
        assertTrue(run(buyer.player(), "ah", "admin", "cancel", third.id()));
        assertTrue(buyer.takeMessages().get(0).contains("do not have permission"));
        assertEquals(ListingStatus.ACTIVE, await(store.findListing(third.id())).orElseThrow().status());

        // Sold history click and admin recovery duplicate guard through command.
        assertTrue(run(admin.player(), "ah", "recover", first.id()));
        assertTrue(admin.takeMessages().get(0).contains("already waiting"),
                "existing claim blocks duplicate recovery");
    }

    private record Opened(Player player, AuctionMenu menu) {
    }

    private static final class RecordingView implements MenuView {
        private final List<Opened> opened = new ArrayList<>();

        @Override
        public void open(Player player, AuctionMenu menu) {
            opened.add(new Opened(player, menu));
        }

        Opened last() {
            return opened.get(opened.size() - 1);
        }
    }
}
