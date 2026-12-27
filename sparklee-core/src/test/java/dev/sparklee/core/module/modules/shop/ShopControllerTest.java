package dev.sparklee.core.module.modules.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.shop.ShopMenuModel.Kind;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.FakeWorld;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShopControllerTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.shop.controller");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path pluginFolder;

    private ShopConfig config;
    private ShopRegistry registry;
    private DatabaseService database;
    private ModifierService modifiers;
    private ShopTestSupport.FakeShopEconomy economy;
    private Messages messages;
    private ShopTestSupport.RecordingView view;
    private ShopController controller;
    private ShopListeners listeners;
    private AtomicReference<ShopState> stateRef;
    private FakePlayer alice;
    private List<String> commands;
    private World blockedWorld;

    @BeforeEach
    void setUp() throws Exception {
        Path features = pluginFolder.resolve("features");
        Files.createDirectories(features);
        config = ShopConfig.loadOrCreate(features.resolve("shop.yml"));
        Path shops = pluginFolder.resolve("shops");
        Files.createDirectories(shops);
        Files.writeString(shops.resolve("custom.yml"), """
                title: "&6Test"
                icon: { material: CHEST, name: "&6Test" }
                size: 27
                disabled-worlds: [blockedworld]
                disabled-gamemodes: [CREATIVE]
                items:
                  - id: diamond
                    slot: 10
                    display: { material: DIAMOND, name: "&bDiamond" }
                    product: { material: DIAMOND, amount: 4 }
                    buy-price: 100
                    sell-price: 40
                    commands: ["say bought {player} {amount}"]
                  - { id: capped, slot: 11, product: { material: EMERALD, amount: 1 }, buy-price: 50, sell-price: 20, buy-cap: 2, sell-cap: 3 }
                  - { id: vip, slot: 12, product: { material: GOLD_INGOT, amount: 2 }, buy-price: 30, sell-price: 10, permission: shop.vipitem }
                  - { id: buyonly, slot: 13, product: { material: STICK, amount: 8 }, buy-price: 16 }
                """, StandardCharsets.UTF_8);
        Files.writeString(shops.resolve("vip.yml"), """
                title: "&dVip"
                icon: { material: DIAMOND, name: "&dVip" }
                size: 27
                permission: shop.vip
                items:
                  - { id: apple, slot: 10, product: { material: APPLE, amount: 1 }, buy-price: 10, sell-price: 5 }
                """, StandardCharsets.UTF_8);
        Files.writeString(shops.resolve("pages.yml"), """
                title: "&aPages"
                icon: { material: BOOK, name: "&aPages" }
                size: 27
                items:
                  - { id: one, slot: 10, product: { material: DIRT, amount: 1 }, buy-price: 1 }
                  - { id: two, slot: 10, page: 2, product: { material: SAND, amount: 1 }, buy-price: 2 }
                """, StandardCharsets.UTF_8);
        registry = ShopLoader.load(pluginFolder, config);

        TextService text = new TextService(pluginFolder, LOGGER, "en");
        text.load();
        messages = text.bundle(ShopModule.ID);

        TestScheduler inline = new TestScheduler();
        database = new DatabaseService(pluginFolder.resolve("db"), LOGGER, DatabaseConfig.defaults(), inline);
        database.start();
        modifiers = new ModifierService(new PriceModifiers.Store(database));
        modifiers.load().get(5, TimeUnit.SECONDS);

        economy = new ShopTestSupport.FakeShopEconomy();
        stateRef = new AtomicReference<>(ShopTestSupport.state(config, registry, messages, economy));
        view = new ShopTestSupport.RecordingView();
        commands = new ArrayList<>();
        TransactionLog log = new TransactionLog(pluginFolder, LOGGER, task -> {
            task.run();
            return null;
        });
        controller = new ShopController(stateRef::get, economy, modifiers, log, inline, LOGGER, view,
                ShopTestSupport.RESOLVER, commands::add);
        listeners = new ShopListeners(controller);

        alice = new FakePlayer("Alice");
        economy.set(alice.id(), 1000);
        blockedWorld = FakeWorld.named("blockedworld");
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private void useConfig(ShopConfig next) {
        config = next;
        stateRef.set(ShopTestSupport.state(next, registry, messages, economy));
    }

    private static ShopConfig configFrom(String body) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString("enabled: true\n" + body);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        return ShopConfig.loadFromYaml(yaml);
    }

    private ShopGuiHolder openAmount(String shop, String item, int bundles) {
        controller.openAmount(alice.player(), shop, item, bundles);
        return view.last().holder();
    }

    private void click(int slot, ClickType type) {
        controller.handleClick(alice.player(), view.last().holder(), slot, type, false);
    }

    private void shiftClick(int slot, ClickType type) {
        controller.handleClick(alice.player(), view.last().holder(), slot, type, true);
    }

    private String logText() throws Exception {
        Path log = pluginFolder.resolve("logs/shop-transactions.log");
        return Files.exists(log) ? Files.readString(log) : "";
    }

    // ---- menus -------------------------------------------------------------

    @Test
    void mainMenuShopPagingAndAmountSelectorNavigation() {
        controller.openMain(alice.player());

        ShopMenuModel main = view.last().model();
        assertEquals(ShopGuiType.MAIN, main.type());
        assertEquals(54, main.size());
        assertEquals(Kind.SHOP, main.entryAt(10).kind());
        assertEquals("custom", main.entryAt(10).shopId());
        assertEquals("pages", main.entryAt(11).shopId());
        assertEquals("vip", main.entryAt(12).shopId());
        assertEquals(Kind.CLOSE, main.entryAt(53).kind());

        click(10, ClickType.LEFT);
        ShopMenuModel shop = view.last().model();
        assertEquals(ShopGuiType.SHOP, shop.type());
        assertEquals("custom", shop.shopId());
        assertEquals(Kind.ITEM, shop.entryAt(10).kind());
        assertEquals("diamond", shop.entryAt(10).itemId());
        assertEquals(Kind.ITEM, shop.entryAt(12).kind());
        assertEquals("vip", shop.entryAt(12).itemId());
        assertEquals(Kind.CLOSE, shop.entryAt(26).kind());
        assertEquals(Kind.BACK, shop.entryAt(21).kind());

        // Shift-click on an item opens the amount menu at the 64 bundle maximum.
        shiftClick(10, ClickType.SHIFT_LEFT);
        ShopMenuModel amount64 = view.last().model();
        assertEquals(ShopGuiType.AMOUNT, amount64.type());
        assertEquals("custom", amount64.shopId());
        assertEquals("diamond", amount64.itemId());
        assertEquals(64, amount64.bundles());
        assertTrue(amount64.canBuy());
        assertTrue(amount64.canSell());
        assertEquals(6400d, amount64.buyTotal());
        assertEquals(2560d, amount64.sellTotal());
        assertEquals(Kind.PRESET, amount64.entryAt(0).kind());
        assertEquals(1, amount64.entryAt(0).value());
        assertEquals(Kind.PRESET, amount64.entryAt(4).kind());
        assertEquals(64, amount64.entryAt(4).value());
        assertEquals(Kind.PLUS, amount64.entryAt(26).kind());
        assertEquals(Kind.MINUS, amount64.entryAt(18).kind());
        assertEquals(Kind.CONFIRM, amount64.entryAt(11).kind());
        assertEquals(Kind.CANCEL, amount64.entryAt(15).kind());
        assertEquals(Kind.DISPLAY, amount64.entryAt(13).kind());

        // Reopen at 1 bundle and walk every button.
        openAmount("custom", "diamond", 1);
        assertEquals(1, view.last().model().bundles());
        click(26, ClickType.LEFT);
        assertEquals(2, view.last().model().bundles());
        click(18, ClickType.LEFT);
        assertEquals(1, view.last().model().bundles());
        click(18, ClickType.LEFT);
        assertEquals(1, view.last().model().bundles(), "minus never drops below one bundle");
        click(1, ClickType.LEFT);
        assertEquals(8, view.last().model().bundles());
        assertEquals(800d, view.last().model().buyTotal());
        assertEquals(320d, view.last().model().sellTotal());
        int beforeClose = alice.closedInventoryCount();
        click(15, ClickType.LEFT);
        assertEquals(beforeClose + 1, alice.closedInventoryCount());

        // Multi-page shop next/previous/back buttons.
        controller.openShop(alice.player(), "pages");
        ShopMenuModel page0 = view.last().model();
        assertEquals(2, page0.pages());
        assertEquals("one", page0.entryAt(10).itemId());
        assertEquals(Kind.FILLER, page0.entryAt(20).kind(), "previous page is inactive on page 0");
        assertEquals(Kind.NEXT, page0.entryAt(24).kind());
        click(24, ClickType.LEFT);
        ShopMenuModel page1 = view.last().model();
        assertEquals(1, page1.page());
        assertEquals("two", page1.entryAt(10).itemId());
        assertEquals(Kind.PREVIOUS, page1.entryAt(20).kind());
        click(20, ClickType.LEFT);
        assertEquals("one", view.last().model().entryAt(10).itemId());
        click(21, ClickType.LEFT);
        assertEquals(ShopGuiType.MAIN, view.last().model().type());

        // Main menu pagination with 30 shops (capacity 28 per page in the default 4x7 grid).
        List<ShopDefinition> many = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            String id = String.format("s%02d", i);
            many.add(new ShopDefinition(id, i, "&6" + id, ShopIcon.of(Material.CHEST), null, 27, "",
                    java.util.Set.of(), java.util.Set.of(), MenuLayout.defaultShop(27), ShopIcon.of(Material.GRAY_STAINED_GLASS_PANE),
                    List.of(new ShopItem("it", 1, 10, ItemSpec.simple(Material.STONE, 1),
                            ItemSpec.simple(Material.STONE, 1), 1d, null, "", List.of(), null, null))));
        }
        ShopRegistry big = new ShopRegistry(many);
        stateRef.set(ShopTestSupport.state(config, big, messages, economy));
        controller.openMain(alice.player());
        ShopMenuModel many0 = view.last().model();
        assertEquals(2, many0.pages());
        assertEquals("s00", many0.entryAt(10).shopId());
        assertEquals("s27", many0.entryAt(43).shopId());
        assertEquals(Kind.NEXT, many0.entryAt(50).kind());
        click(50, ClickType.LEFT);
        ShopMenuModel many1 = view.last().model();
        assertEquals(1, many1.page());
        assertEquals("s28", many1.entryAt(10).shopId());
        assertEquals("s29", many1.entryAt(11).shopId());
        assertEquals(Kind.PREVIOUS, many1.entryAt(47).kind());
        click(47, ClickType.LEFT);
        assertEquals(0, view.last().model().page());
    }

    @Test
    void confirmationsDisabledExecutesOnPresetClick() {
        useConfig(configFrom("confirmations:\n  purchases: false\n  sales: false\n"));
        alice.grant("sparklee.shop.use", "sparklee.shop.sell");
        openAmount("custom", "diamond", 1);
        // Left click preset 1 executes a buy immediately.
        click(0, ClickType.LEFT);
        assertEquals(900d, economy.balanceOf(alice.id()));
        assertTrue(alice.countTag("DIAMOND") >= 4);
        // Right click preset 1 bundle sells 4 of the 8 held diamonds.
        alice.clearInventory();
        alice.storage()[0] = new StubItem("DIAMOND", 8);
        openAmount("custom", "diamond", 1);
        click(0, ClickType.RIGHT);
        assertEquals(940d, economy.balanceOf(alice.id()), "4 diamonds at $10 each");
        assertEquals(4, alice.countTag("DIAMOND"));
    }

    // ---- buying ------------------------------------------------------------

    @Test
    void buyChargesDeliversRunsCommandsAndLogs() throws Exception {
        alice.grant("sparklee.shop.use");
        openAmount("custom", "diamond", 1);
        click(11, ClickType.LEFT);

        assertEquals(900d, economy.balanceOf(alice.id()));
        assertEquals(4, alice.countTag("DIAMOND"));
        assertEquals(List.of("say bought Alice 4"), commands);
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Bought 4 x diamond for $100.00.")));
        assertFalse(controller.isBusy(alice.player()));
        String log = logText();
        assertTrue(log.contains("BUY Alice diamond x4 100.00"), log);
        assertTrue(log.contains("900.00"), "balance column after purchase: " + log);
        assertEquals(1, economy.withdrawCalls.get());
        assertNotNull(alice.lastOpenedInventory());
    }

    @Test
    void buyInsufficientFundsFullInventoryAndRefundRaceNeverLoseMoney() {
        alice.grant("sparklee.shop.use");
        economy.set(alice.id(), 50);
        openAmount("custom", "diamond", 1);
        click(11, ClickType.LEFT);
        assertEquals(50d, economy.balanceOf(alice.id()));
        assertEquals(0, economy.withdrawCalls.get());
        assertEquals(0, alice.countTag("DIAMOND"));
        assertTrue(alice.takeMessages().get(0).contains("only have $50.00"));
        assertFalse(controller.isBusy(alice.player()));

        // Full inventory: pre-check refuses before any withdrawal.
        economy.set(alice.id(), 500);
        alice.fillInventory(new StubItem("STONE", 64));
        openAmount("custom", "diamond", 1);
        click(11, ClickType.LEFT);
        assertEquals(500d, economy.balanceOf(alice.id()));
        assertEquals(0, economy.withdrawCalls.get(), "no withdrawal when the products cannot fit");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("too full")));

        // Inventory fills between withdraw and delivery: delivered part rolled back, money refunded.
        alice.clearInventory();
        economy.afterWithdraw = account -> alice.fillInventory(new StubItem("STONE", 64));
        try {
            openAmount("custom", "diamond", 1);
            click(11, ClickType.LEFT);
        } finally {
            economy.afterWithdraw = account -> {
            };
        }
        assertEquals(500d, economy.balanceOf(alice.id()), "full purchase refunded");
        assertEquals(1, economy.withdrawCalls.get());
        assertEquals(1, economy.depositCalls.get(), "refund deposited");
        assertEquals(0, alice.countTag("DIAMOND"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("purchase was refunded")));
        assertFalse(controller.isBusy(alice.player()));
    }

    @Test
    void buyCapsItemAndShopPermissionsAndBypassRestrictions() {
        alice.grant("sparklee.shop.use", "sparklee.shop.sell");
        // Cap applies per direction: 3 bundles are clamped for selection, but buying caps at 2.
        openAmount("custom", "capped", 99);
        assertEquals(3, view.last().model().bundles(), "selection is clamped to the largest cap");
        click(11, ClickType.LEFT);
        assertEquals(1000d, economy.balanceOf(alice.id()));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("at most 2 bundles")));
        assertFalse(controller.isBusy(alice.player()));

        // Selling 3 bundles is allowed by sell-cap 3.
        alice.storage()[0] = new StubItem("EMERALD", 3);
        openAmount("custom", "capped", 3);
        click(11, ClickType.RIGHT);
        assertEquals(1060d, economy.balanceOf(alice.id()), "3 emeralds at $20");
        assertEquals(0, alice.countTag("EMERALD"));

        // Per-item permission.
        alice.takeMessages();
        int opened = view.count();
        openAmount("custom", "vip", 1);
        assertEquals(opened, view.count(), "per-item permission blocks opening the selector");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("permission")));
        assertEquals(1060d, economy.balanceOf(alice.id()));
        assertEquals(0, alice.countTag("GOLD_INGOT"));
        alice.grant("shop.vipitem");
        openAmount("custom", "vip", 1);
        click(11, ClickType.LEFT);
        assertEquals(1030d, economy.balanceOf(alice.id()));
        assertEquals(2, alice.countTag("GOLD_INGOT"));

        // Shop permission.
        controller.openShop(alice.player(), "vip");
        assertEquals("custom", view.last().model().shopId(), "locked shop does not open");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("permission")));
        alice.grant("shop.vip");
        controller.openShop(alice.player(), "vip");
        assertEquals("vip", view.last().model().shopId());

        // Missing command use permission blocks the buy on confirm even if the amount menu was opened.
        alice.grant("sparklee.shop.use");
        FakePlayer bob = new FakePlayer("Bob");
        economy.set(bob.id(), 1000);
        controller.openAmount(bob.player(), "custom", "diamond", 1);
        controller.handleClick(bob.player(), view.last().holder(), 11, ClickType.LEFT, false);
        assertEquals(1000d, economy.balanceOf(bob.id()));
        assertEquals(0, bob.countTag("DIAMOND"));
        assertTrue(bob.takeMessages().stream().anyMatch(m -> m.contains("permission")));

        // Disabled world / gamemode restrictions and bypass.
        alice.clearInventory();
        alice.at(new Location(blockedWorld, 0, 64, 0));
        alice.takeMessages();
        int openedBeforeBlocked = view.count();
        controller.openAmount(alice.player(), "custom", "diamond", 1);
        assertEquals(openedBeforeBlocked, view.count(), "restricted world blocks opening amount menu");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("disabled here")));
        alice.grant("sparklee.shop.bypass");
        controller.openAmount(alice.player(), "custom", "diamond", 1);
        assertEquals(ShopGuiType.AMOUNT, view.last().model().type(), "bypass ignores world restriction");
        alice.at(new Location(FakeWorld.named("normal"), 0, 64, 0)).gameMode(GameMode.CREATIVE);
        alice.takeMessages();
        controller.openShop(alice.player(), "custom");
        assertEquals(ShopGuiType.SHOP, view.last().model().type(), "bypass ignores gamemode restriction too");
        alice.gameMode(GameMode.SURVIVAL);
        // Without bypass the creative gamemode is blocked.
        FakePlayer carol = new FakePlayer("Carol").gameMode(GameMode.CREATIVE).grant("sparklee.shop.use");
        carol.at(new Location(FakeWorld.named("normal"), 0, 64, 0));
        int openedBeforeCarol = view.count();
        controller.openShop(carol.player(), "custom");
        assertEquals(openedBeforeCarol, view.count(), "creative restricted without bypass");
        assertTrue(carol.takeMessages().stream().anyMatch(m -> m.contains("disabled here")));
    }

    // ---- selling -----------------------------------------------------------

    @Test
    void amountSelectorSellsOnlyWhenEnoughItemsAndRestoresOnDepositFailure() throws Exception {
        alice.grant("sparklee.shop.use", "sparklee.shop.sell");
        alice.storage()[0] = new StubItem("DIAMOND", 8);
        openAmount("custom", "diamond", 2);
        click(11, ClickType.RIGHT);

        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertEquals(0, alice.countTag("DIAMOND"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Sold 8 x diamond for $80.00.")));
        assertTrue(logText().contains("SELL Alice diamond x8 80.00"), logText());

        // Not enough held.
        alice.storage()[0] = new StubItem("DIAMOND", 2);
        openAmount("custom", "diamond", 1);
        click(11, ClickType.RIGHT);
        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertEquals(2, alice.countTag("DIAMOND"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("need 4")));

        // Deposit failure restores the removed items.
        alice.clearInventory();
        alice.storage()[0] = new StubItem("DIAMOND", 8);
        int depositsBefore = economy.depositCalls.get();
        economy.failAllDeposits = true;
        try {
            openAmount("custom", "diamond", 2);
            click(11, ClickType.RIGHT);
        } finally {
            economy.failAllDeposits = false;
        }
        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertEquals(8, alice.countTag("DIAMOND"), "all removed items returned on deposit failure");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("items were returned")));
        assertEquals(depositsBefore + 1, economy.depositCalls.get());
        assertFalse(controller.isBusy(alice.player()));
    }

    @Test
    void sellCommandsHandleQuantityAllUnsellableAndDepositFailure() throws Exception {
        alice.grant("sparklee.shop.sell");
        alice.mainHand(new StubItem("DIAMOND", 8));
        controller.sellHand(alice.player(), "3");
        assertEquals(1030d, economy.balanceOf(alice.id()));
        assertEquals(5, alice.mainHand().getAmount());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Sold 3 x diamond")));

        controller.sellHand(alice.player(), "all");
        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertNull(alice.mainHand(), "handall/remaining all sold removes the stack");

        alice.mainHand(new StubItem("DIAMOND", 4));
        controller.sellHand(alice.player(), "all");
        assertEquals(1120d, economy.balanceOf(alice.id()));
        assertNull(alice.mainHand());

        alice.mainHand(new StubItem("DIRT", 2));
        controller.sellHand(alice.player(), "all");
        assertEquals(1120d, economy.balanceOf(alice.id()));
        assertEquals(2, alice.mainHand().getAmount());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("cannot be sold")));

        // sell all: one sellable stack and unsellable items stay.
        alice.clearInventory();
        alice.storage()[0] = new StubItem("DIAMOND", 8);
        alice.storage()[1] = new StubItem("DIRT", 2);
        controller.sellAll(alice.player());
        assertEquals(1200d, economy.balanceOf(alice.id()));
        assertEquals(0, alice.countTag("DIAMOND"));
        assertEquals(2, alice.countTag("DIRT"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Sold 8 items for $80.00") && m.contains("left: 2")));
        assertTrue(logText().contains("SELL Alice diamond x8 80.00"));

        // sell all deposit failure restores everything with no dupes.
        alice.clearInventory();
        alice.storage()[0] = new StubItem("DIAMOND", 8);
        alice.storage()[1] = new StubItem("DIRT", 2);
        economy.failAllDeposits = true;
        try {
            controller.sellAll(alice.player());
        } finally {
            economy.failAllDeposits = false;
        }
        assertEquals(1200d, economy.balanceOf(alice.id()));
        assertEquals(8, alice.countTag("DIAMOND"));
        assertEquals(2, alice.countTag("DIRT"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("items were returned")));
        assertFalse(controller.isBusy(alice.player()));

        // No sellable items at all.
        alice.clearInventory();
        alice.storage()[0] = new StubItem("DIRT", 5);
        controller.sellAll(alice.player());
        assertEquals(5, alice.countTag("DIRT"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Nothing in your inventory")));

        // Missing permission does nothing.
        FakePlayer bob = new FakePlayer("Bob");
        bob.mainHand(new StubItem("DIAMOND", 4));
        controller.sellHand(bob.player(), "all");
        controller.sellAll(bob.player());
        assertEquals(4, bob.countTag("DIAMOND"));
        assertEquals(0, economy.balanceOf(bob.id()));
        assertTrue(bob.takeMessages().stream().allMatch(m -> m.contains("permission")));
    }

    // ---- sell GUI ----------------------------------------------------------

    @Test
    void sellGuiCursorShiftClickConfirmCancelCloseQuitAndDuplicateSafety() {
        alice.grant("sparklee.shop.sellgui");
        controller.openSellGui(alice.player());
        ShopGuiHolder holder = view.last().holder();
        ShopMenuModel model = view.last().model();
        assertEquals(ShopGuiType.SELL, model.type());
        assertEquals(45, model.size());
        assertEquals(36, model.storageSlots());
        assertEquals(44, model.confirmSlot());
        assertEquals(36, model.cancelSlot());
        Inventory top = holder.inventory();

        // Manual cursor pickup/place/swap and stack merge.
        alice.cursor(new StubItem("DIAMOND", 8));
        controller.handleClick(alice.player(), holder, 0, ClickType.LEFT, false);
        assertEquals(8, top.getItem(0).getAmount());
        assertNull(alice.cursor());
        controller.handleClick(alice.player(), holder, 0, ClickType.LEFT, false);
        assertNull(top.getItem(0));
        assertEquals(8, alice.cursor().getAmount());
        top.setItem(2, new StubItem("DIRT", 2));
        controller.handleClick(alice.player(), holder, 2, ClickType.LEFT, false);
        // cursor (diamond 8) swaps with dirt 2
        assertEquals("DIAMOND", ((StubItem) top.getItem(2)).tag());
        assertEquals("DIRT", ((StubItem) alice.cursor()).tag());
        controller.handleClick(alice.player(), holder, 2, ClickType.LEFT, false);
        assertEquals("DIRT", ((StubItem) top.getItem(2)).tag());
        assertEquals("DIAMOND", ((StubItem) alice.cursor()).tag());
        top.setItem(3, new StubItem("DIAMOND", 2));
        alice.cursor(new StubItem("DIAMOND", 5));
        controller.handleClick(alice.player(), holder, 3, ClickType.LEFT, false);
        assertEquals(7, top.getItem(3).getAmount(), "similar cursor merges into storage stack");
        assertNull(alice.cursor());
        top.setItem(3, null);
        top.setItem(2, null);

        // Shift-click deposit from the player inventory.
        alice.storage()[4] = new StubItem("DIAMOND", 4);
        top.setItem(0, null);
        controller.depositFromPlayer(alice.player(), holder, 4, alice.storage()[4]);
        assertNull(alice.storage()[4]);
        assertEquals(4, top.getItem(0).getAmount());
        // Shift-click storage slot returns stack to the player.
        controller.handleClick(alice.player(), holder, 0, ClickType.SHIFT_LEFT, true);
        assertNull(top.getItem(0));
        assertTrue(alice.countTag("DIAMOND") >= 4);

        // Confirm: sells sellable, returns unsellable, closes, and double calls do nothing.
        alice.clearInventory();
        top.setItem(0, new StubItem("DIAMOND", 8));
        top.setItem(5, new StubItem("DIRT", 2));
        int closedBefore = alice.closedInventoryCount();
        int depositsBefore = economy.depositCalls.get();
        controller.handleClick(alice.player(), holder, 44, ClickType.LEFT, false);
        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertEquals(2, alice.countTag("DIRT"));
        assertEquals(0, alice.countTag("DIAMOND"));
        assertNull(top.getItem(0));
        assertNull(top.getItem(5));
        assertEquals(closedBefore + 1, alice.closedInventoryCount());
        assertEquals(depositsBefore + 1, economy.depositCalls.get());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Sell GUI sold 8 items for $80.00")));
        controller.confirmSellGui(alice.player(), holder);
        controller.handleClose(alice.player(), holder);
        assertEquals(1080d, economy.balanceOf(alice.id()), "confirm/close twice cannot double sell");
        assertEquals(depositsBefore + 1, economy.depositCalls.get());
        assertFalse(controller.isBusy(alice.player()));

        // Cancel returns storage items and guards close.
        controller.openSellGui(alice.player());
        ShopGuiHolder cancelHolder = view.last().holder();
        cancelHolder.inventory().setItem(0, new StubItem("DIAMOND", 4));
        int closedCancel = alice.closedInventoryCount();
        controller.handleClick(alice.player(), cancelHolder, 36, ClickType.LEFT, false);
        assertEquals(4, alice.countTag("DIAMOND"));
        assertNull(cancelHolder.inventory().getItem(0));
        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertEquals(closedCancel + 1, alice.closedInventoryCount());
        controller.handleClose(alice.player(), cancelHolder);
        assertEquals(4, alice.countTag("DIAMOND"), "close after cancel must not return a second copy");

        // Close with auto-sell false returns everything.
        controller.openSellGui(alice.player());
        ShopGuiHolder closeHolder = view.last().holder();
        closeHolder.inventory().setItem(0, new StubItem("DIAMOND", 4));
        controller.handleSellClose(alice.player(), closeHolder);
        assertEquals(8, alice.countTag("DIAMOND"));
        assertNull(closeHolder.inventory().getItem(0));
        controller.handleSellClose(alice.player(), closeHolder);
        assertEquals(8, alice.countTag("DIAMOND"), "second close handler is a no-op");
        assertEquals(1080d, economy.balanceOf(alice.id()));

        // Quit path returns items from a tracked sell GUI.
        controller.openSellGui(alice.player());
        ShopGuiHolder quitHolder = view.last().holder();
        quitHolder.inventory().setItem(0, new StubItem("DIAMOND", 4));
        controller.handleQuit(alice.player());
        assertEquals(12, alice.countTag("DIAMOND"));
        assertNull(quitHolder.inventory().getItem(0));
        assertEquals(1080d, economy.balanceOf(alice.id()));

        // Disabled sell GUI and missing permission.
        useConfig(configFrom("sell:\n  enabled: false\n"));
        int beforeDisabled = view.count();
        controller.openSellGui(alice.player());
        assertEquals(beforeDisabled, view.count());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("disabled")));
        useConfig(config);
        FakePlayer bob = new FakePlayer("Bob");
        controller.openSellGui(bob.player());
        assertTrue(bob.takeMessages().stream().anyMatch(m -> m.contains("permission")));
    }

    @Test
    void sellGuiAutoSellsOnCloseAndRestoresEverythingOnDepositFailure() {
        alice.grant("sparklee.shop.sellgui");
        useConfig(configFrom("sell:\n  auto-sell-on-close: true\n"));
        controller.openSellGui(alice.player());
        ShopGuiHolder holder = view.last().holder();
        holder.inventory().setItem(0, new StubItem("DIAMOND", 8));
        holder.inventory().setItem(1, new StubItem("DIRT", 2));
        controller.handleSellClose(alice.player(), holder);
        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertEquals(0, alice.countTag("DIAMOND"));
        assertEquals(2, alice.countTag("DIRT"));
        assertNull(holder.inventory().getItem(0));
        assertNull(holder.inventory().getItem(1));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Sell GUI sold 8 items")));

        // Deposit failure on confirm restores both sold and unsellable stacks.
        useConfig(config);
        alice.clearInventory();
        controller.openSellGui(alice.player());
        ShopGuiHolder failing = view.last().holder();
        failing.inventory().setItem(0, new StubItem("DIAMOND", 8));
        failing.inventory().setItem(1, new StubItem("DIRT", 2));
        economy.failAllDeposits = true;
        try {
            controller.handleClick(alice.player(), failing, 44, ClickType.LEFT, false);
        } finally {
            economy.failAllDeposits = false;
        }
        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertEquals(8, alice.countTag("DIAMOND"));
        assertEquals(2, alice.countTag("DIRT"));
        assertNull(failing.inventory().getItem(0));
        assertNull(failing.inventory().getItem(1));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("items were returned")));
        assertFalse(controller.isBusy(alice.player()));
    }

    // ---- worth and check ---------------------------------------------------

    @Test
    void worthOverviewCommandAndCheckApplyModifiersWithoutMutatingInventory() throws Exception {
        alice.grant("sparklee.shop.worth", "sparklee.shop.check");
        alice.storage()[0] = new StubItem("DIAMOND", 8);
        alice.storage()[1] = new StubItem("DIRT", 2);
        controller.openWorth(alice.player());
        ShopMenuModel worth = view.last().model();
        assertEquals(ShopGuiType.WORTH, worth.type());
        assertEquals(1, worth.entries().stream().filter(e -> e.kind() == Kind.WORTH_ITEM).count());
        assertEquals(Kind.WORTH_ITEM, worth.entryAt(10).kind());
        assertEquals("diamond", worth.entryAt(10).itemId());
        assertEquals(8, worth.entryAt(10).value());
        assertEquals(80d, worth.entryAt(10).money());
        assertEquals(80d, worth.grandTotal());
        assertEquals(8, alice.countTag("DIAMOND"));
        assertEquals(2, alice.countTag("DIRT"), "worth never mutates the inventory");

        modifiers.add(new PriceModifiers.Modifier(alice.id(), PriceModifiers.Scope.GLOBAL, "",
                PriceModifiers.Mode.SELL, 0.9)).get(5, TimeUnit.SECONDS);
        controller.openWorth(alice.player());
        assertEquals(72d, view.last().model().grandTotal());
        assertEquals(72d, view.last().model().entryAt(10).money());

        alice.clearInventory();
        alice.mainHand(new StubItem("DIAMOND", 8));
        controller.worthHand(alice.player());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("worth $72.00 ($9.00 each)")));
        assertEquals(8, alice.mainHand().getAmount());

        alice.mainHand(new StubItem("DIRT", 2));
        controller.worthHand(alice.player());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("worth nothing")));

        alice.mainHand(new StubItem("DIAMOND", 8));
        controller.checkHeld(alice.player(), alice.player());
        String check = alice.takeMessages().get(0);
        assertTrue(check.contains("diamond"), check);
        assertTrue(check.contains("Buy $100.00"), check);
        assertTrue(check.contains("adjusted $100.00"), check);
        assertTrue(check.contains("Sell $40.00"), check);
        assertTrue(check.contains("adjusted $36.00"), check);

        // Item-level modifier overrides global for check and worth.
        modifiers.add(new PriceModifiers.Modifier(alice.id(), PriceModifiers.Scope.ITEM, "custom/diamond",
                PriceModifiers.Mode.SELL, 0.5)).get(5, TimeUnit.SECONDS);
        controller.checkHeld(alice.player(), alice.player());
        assertTrue(alice.takeMessages().get(0).contains("adjusted $20.00"));
        controller.worthHand(alice.player());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("worth $40.00 ($5.00 each)")));

        alice.mainHand(new StubItem("BEDROCK", 2));
        controller.checkHeld(alice.player(), alice.player());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("not listed in any shop")));

        FakePlayer bob = new FakePlayer("Bob");
        controller.openWorth(bob.player());
        controller.worthHand(bob.player());
        controller.checkHeld(bob.player(), bob.player());
        assertTrue(bob.takeMessages().stream().allMatch(m -> m.contains("permission")));
    }

    // ---- listeners ---------------------------------------------------------

    @Test
    void listenersCancelAndRouteMarkerInventoriesOnly() {
        alice.grant("sparklee.shop.use", "sparklee.shop.sellgui");
        controller.openMain(alice.player());
        ShopGuiHolder main = view.last().holder();
        Inventory top = main.inventory();
        Inventory bottom = alice.player().getInventory();
        InventoryView view = ShopTestSupport.view(top, bottom, alice.player());

        // Top click routes to shop entry 10 (custom).
        InventoryClickEvent topClick = ShopTestSupport.click(view, 10, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(topClick);
        assertTrue(topClick.isCancelled());
        assertEquals(ShopGuiType.SHOP, view().last().model().type());

        // Plain click in the player's inventory is cancelled and does nothing.
        ShopGuiHolder shop = view().last().holder();
        InventoryView shopView = ShopTestSupport.view(shop.inventory(), bottom, alice.player());
        alice.storage()[0] = new StubItem("DIAMOND", 4);
        InventoryClickEvent bottomClick = ShopTestSupport.click(shopView, shop.inventory().getSize() + 0,
                ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(bottomClick);
        assertTrue(bottomClick.isCancelled());
        assertEquals(4, alice.storage()[0].getAmount());
        assertEquals(ShopGuiType.SHOP, view().last().model().type());

        // Foreign inventory is ignored completely.
        InventoryHolder foreignHolder = new InventoryHolder() {
            @Override
            public Inventory getInventory() {
                return null;
            }
        };
        Inventory foreign = ShopTestSupport.inventory(foreignHolder, 27);
        InventoryView foreignView = ShopTestSupport.view(foreign, bottom, alice.player());
        InventoryClickEvent foreignClick = ShopTestSupport.click(foreignView, 0, ClickType.LEFT,
                InventoryAction.PICKUP_ALL);
        listeners.onClick(foreignClick);
        assertFalse(foreignClick.isCancelled(), "foreign inventories are never touched");

        // Drags in marker views are always cancelled; foreign drags are left alone.
        InventoryDragEvent drag = new InventoryDragEvent(shopView, null, new StubItem("DIAMOND", 1), false,
                Map.of(0, new StubItem("DIAMOND", 1)));
        listeners.onDrag(drag);
        assertTrue(drag.isCancelled());
        InventoryDragEvent foreignDrag = new InventoryDragEvent(foreignView, null, new StubItem("DIAMOND", 1),
                false, Map.of(0, new StubItem("DIAMOND", 1)));
        listeners.onDrag(foreignDrag);
        assertFalse(foreignDrag.isCancelled());

        // Close event removes tracking but does not touch non-sell items.
        listeners.onClose(new InventoryCloseEvent(ShopTestSupport.view(main.inventory(), bottom, alice.player())));

        // Sell GUI listener: bottom shift-click deposits, plain bottom click is blocked, drags cancelled.
        controller.openSellGui(alice.player());
        ShopGuiHolder sell = view().last().holder();
        Inventory sellTop = sell.inventory();
        InventoryView sellView = ShopTestSupport.view(sellTop, bottom, alice.player());
        alice.storage()[2] = new StubItem("DIAMOND", 4);
        alice.storage()[3] = new StubItem("DIRT", 2);
        InventoryClickEvent shiftBottom = ShopTestSupport.click(sellView, sellTop.getSize() + 2,
                ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY);
        listeners.onClick(shiftBottom);
        assertTrue(shiftBottom.isCancelled());
        assertEquals(4, sellTop.getItem(0).getAmount(), "bottom shift-click deposits into storage");
        assertNull(alice.storage()[2]);

        InventoryClickEvent plainBottom = ShopTestSupport.click(sellView, sellTop.getSize() + 3,
                ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(plainBottom);
        assertTrue(plainBottom.isCancelled());
        assertEquals(2, alice.storage()[3].getAmount(), "plain bottom clicks cannot take items out");
        assertNull(sellTop.getItem(1));

        // Double click is cancelled and never routed.
        InventoryClickEvent doubleClick = ShopTestSupport.click(sellView, 0, ClickType.DOUBLE_CLICK,
                InventoryAction.COLLECT_TO_CURSOR);
        listeners.onClick(doubleClick);
        assertTrue(doubleClick.isCancelled());
        assertEquals(4, sellTop.getItem(0).getAmount());

        // Top storage click still routes cursor placement through the listener.
        alice.cursor(new StubItem("DIAMOND", 2));
        InventoryClickEvent place = ShopTestSupport.click(sellView, 1, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(place);
        assertTrue(place.isCancelled());
        assertEquals(2, sellTop.getItem(1).getAmount());
        assertNull(alice.cursor());

        // Confirm via listener pays out.
        alice.storage()[3] = null;
        InventoryClickEvent confirm = ShopTestSupport.click(sellView, 44, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(confirm);
        assertTrue(confirm.isCancelled());
        assertEquals(1060d, economy.balanceOf(alice.id()), "6 diamonds at $10 each");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Sell GUI sold 6 items")));
    }

    private ShopTestSupport.RecordingView view() {
        return view;
    }
}
