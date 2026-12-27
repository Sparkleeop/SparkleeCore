package dev.sparklee.core.module.modules.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShopCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.shop.commands");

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
    private ShopCommands commands;
    private AtomicReference<ShopState> stateRef;
    private FakePlayer alice;
    private FakePlayer bob;
    private Map<String, FakePlayer> online;
    private AtomicInteger reloadCalls;
    private AtomicBoolean reloadResult;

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
                items:
                  - id: diamond
                    slot: 10
                    display: { material: DIAMOND, name: "&bDiamond" }
                    product: { material: DIAMOND, amount: 4 }
                    buy-price: 100
                    sell-price: 40
                  - { id: apple, slot: 11, product: { material: APPLE, amount: 1 }, buy-price: 10, sell-price: 5 }
                """, StandardCharsets.UTF_8);
        Files.writeString(shops.resolve("vip.yml"), """
                title: "&dVip"
                icon: { material: DIAMOND, name: "&dVip" }
                size: 27
                permission: shop.vip
                items:
                  - { id: emerald, slot: 10, product: { material: EMERALD, amount: 1 }, buy-price: 50, sell-price: 20 }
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
        TransactionLog log = new TransactionLog(pluginFolder, LOGGER, task -> {
            task.run();
            return null;
        });
        controller = new ShopController(stateRef::get, economy, modifiers, log, inline, LOGGER, view,
                ShopTestSupport.RESOLVER, name -> {
                });
        reloadCalls = new AtomicInteger();
        reloadResult = new AtomicBoolean(true);
        alice = new FakePlayer("Alice");
        bob = new FakePlayer("Bob");
        economy.set(alice.id(), 1000);
        online = new LinkedHashMap<>();
        online.put("Alice", alice);
        online.put("Bob", bob);
        commands = new ShopCommands(controller, modifiers, stateRef::get, inline, LOGGER, sender -> {
            reloadCalls.incrementAndGet();
            return reloadResult.get();
        }, name -> "Alice".equalsIgnoreCase(name) ? alice.player()
                : "Bob".equalsIgnoreCase(name) ? bob.player() : null, () -> List.of("Alice", "Bob"));
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private boolean run(CommandSender sender, String name, String... args) {
        return commands.onCommand(sender, ShopTestSupport.command(name), name, args);
    }

    private List<String> tab(CommandSender sender, String name, String... args) {
        return commands.onTabComplete(sender, ShopTestSupport.command(name), name, args);
    }

    @Test
    void shopOpensMenusAndHonorsPermissionsAndNotFound() {
        int before = view.count();
        run(alice.player(), "shop");
        assertEquals(before, view.count(), "missing permission opens nothing");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("permission")));

        alice.grant("sparklee.shop.use");
        assertTrue(run(alice.player(), "shop"));
        assertEquals(ShopGuiType.MAIN, view.last().model().type());
        assertTrue(run(alice.player(), "shop", "custom"));
        assertEquals(ShopGuiType.SHOP, view.last().model().type());
        assertEquals("custom", view.last().model().shopId());
        assertTrue(run(alice.player(), "shop", "missing"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("No shop named missing")));
        assertTrue(run(alice.player(), "shop", "custom", "extra"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("permission")),
                "two arguments are interpreted as /shop <player> [shop-id] and need others permission");
        assertTrue(run(alice.player(), "shop", "a", "b", "c"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop")));
        assertFalse(run(alice.player(), "unknown"));

        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        run(console.sender(), "shop");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Only players")));
        run(console.sender(), "shop", "custom");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("No shop named custom")));
    }

    @Test
    void shopHelpAndStatusSubcommandsRouteToController() {
        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        assertTrue(run(console.sender(), "shop", "help"));
        List<String> help = console.takeMessages();
        assertEquals(9, help.size());
        assertTrue(help.get(0).contains("SparkleeShop"));
        assertTrue(help.get(8).contains("addmodifier"));

        // Reload needs permission and delegates to the module reloader.
        run(alice.player(), "shop", "reload");
        assertEquals(0, reloadCalls.get());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("permission")));
        alice.grant("sparklee.shop.reload");
        reloadResult.set(false);
        assertTrue(run(alice.player(), "shop", "reload"));
        assertEquals(1, reloadCalls.get());
        reloadResult.set(true);
        run(alice.player(), "shop", "reload");
        assertEquals(2, reloadCalls.get());

        // /shop worth and /shop check need a player and their permissions.
        alice.grant("sparklee.shop.worth", "sparklee.shop.check");
        alice.mainHand(new StubItem("DIAMOND", 8));
        run(alice.player(), "shop", "worth");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("worth $80.00")));
        run(alice.player(), "shop", "check");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("in shop custom")));
    }

    @Test
    void shopOpensForOtherPlayersWithPermission() {
        alice.grant("sparklee.shop.use");
        run(alice.player(), "shop", "Bob", "custom");
        assertEquals(0, view.count());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("permission")));

        alice.grant("sparklee.shop.others");
        assertTrue(run(alice.player(), "shop", "Bob", "custom"));
        assertEquals(ShopGuiType.SHOP, view.last().model().type());
        assertEquals("custom", view.last().model().shopId());
        assertEquals("Bob", view.last().player().getName());
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Opened shop custom for Bob")));

        assertTrue(run(alice.player(), "shop", "Bob"));
        assertEquals(ShopGuiType.MAIN, view.last().model().type());
        assertTrue(run(alice.player(), "shop", "Bob", "missing"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("No shop named missing")));
        assertTrue(run(alice.player(), "shop", "Nobody", "custom"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("is not online")));
        assertTrue(run(alice.player(), "shop", "Alice"));
        assertEquals(ShopGuiType.MAIN, view.last().model().type());

        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        console.grant("sparklee.shop.others");
        bob.takeMessages();
        int beforeVip = view.count();
        assertTrue(run(console.sender(), "shop", "Bob", "vip"));
        assertEquals(beforeVip, view.count(), "vip shop is locked without its shop permission");
        assertTrue(bob.takeMessages().stream().anyMatch(m -> m.contains("do not have permission to use shop vip")));
        bob.grant("shop.vip");
        assertTrue(run(console.sender(), "shop", "Bob", "vip"));
        assertEquals(ShopGuiType.SHOP, view.last().model().type());
        assertEquals("vip", view.last().model().shopId());
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Opened shop vip for Bob")));
    }

    @Test
    void sellCommandsRouteHandAndAllForms() {
        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        run(console.sender(), "sell", "hand");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Only players")));

        run(alice.player(), "sell", "hand");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("permission")));

        alice.grant("sparklee.shop.sell");
        run(alice.player(), "sell");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Usage: /sell")));
        run(alice.player(), "sell", "bogus");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Usage: /sell")));
        run(alice.player(), "sell", "hand", "1", "extra");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Usage: /sell hand")));
        run(alice.player(), "sell", "handall", "extra");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Usage: /sell")));
        run(alice.player(), "sell", "all", "extra");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Usage: /sell")));

        // /sell hand defaults to all held.
        alice.mainHand(new StubItem("DIAMOND", 8));
        run(alice.player(), "sell", "hand");
        assertEquals(1080d, economy.balanceOf(alice.id()));
        assertEquals(0, alice.countTag("DIAMOND"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Sold 8 x diamond")));

        // /sell hand <quantity>, /sell handall and /sell all.
        alice.clearInventory();
        alice.mainHand(new StubItem("DIAMOND", 8));
        run(alice.player(), "sell", "hand", "3");
        assertEquals(1110d, economy.balanceOf(alice.id()));
        run(alice.player(), "sell", "handall");
        assertEquals(1160d, economy.balanceOf(alice.id()));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Sold 5 x diamond")));

        alice.clearInventory();
        alice.storage()[0] = new StubItem("DIAMOND", 8);
        alice.storage()[1] = new StubItem("DIRT", 2);
        run(alice.player(), "sell", "all");
        assertEquals(1240d, economy.balanceOf(alice.id()));
        assertEquals(2, alice.countTag("DIRT"));
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Unsellable items left: 2")));
    }

    @Test
    void sellGuiWorthAndTabCompletion() {
        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        run(console.sender(), "sellgui");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Only players")));
        run(console.sender(), "worth");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Only players")));

        run(alice.player(), "sellgui");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("permission")));
        alice.grant("sparklee.shop.sellgui", "sparklee.shop.worth");
        assertTrue(run(alice.player(), "sellgui"));
        assertEquals(ShopGuiType.SELL, view.last().model().type());
        run(alice.player(), "sellgui", "extra");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Usage: /sellgui")));

        assertTrue(run(alice.player(), "worth"));
        // Empty inventory reports nothing worth selling rather than opening an empty menu.
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Nothing in your inventory")));
        assertFalse(view.last().model().type() == ShopGuiType.WORTH, "empty worth does not open a menu");
        alice.storage()[0] = new StubItem("DIAMOND", 8);
        run(alice.player(), "worth");
        assertEquals(ShopGuiType.WORTH, view.last().model().type());
        alice.mainHand(new StubItem("DIAMOND", 8));
        run(alice.player(), "worth", "hand");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("worth $80.00")));
        run(alice.player(), "worth", "bogus");
        assertTrue(alice.takeMessages().stream().anyMatch(m -> m.contains("Usage: /worth")));

        alice.grant("sparklee.shop.sell", "sparklee.shop.reload", "sparklee.shop.modifiers");
        assertTrue(tab(alice.player(), "worth", "h").contains("hand"));
        assertTrue(tab(alice.player(), "sell", "h").containsAll(List.of("hand", "handall")));
        assertTrue(tab(alice.player(), "sellgui").isEmpty());
        List<String> shopTab = tab(alice.player(), "shop", "");
        assertTrue(shopTab.containsAll(List.of("help", "check", "worth", "reload", "custom", "vip",
                "addmodifier", "resetmodifier", "checkmodifiers", "Alice", "Bob")), shopTab.toString());
        assertTrue(tab(alice.player(), "shop", "addmodifier", "").containsAll(List.of("global", "shop", "item")));
        assertTrue(tab(alice.player(), "shop", "checkmodifiers", "A").contains("Alice"));
        assertTrue(tab(alice.player(), "shop", "custom", "B").contains("Bob"));
        FakePlayer.Sender noPerm = new FakePlayer.Sender("NoPerm");
        List<String> limited = tab(noPerm.sender(), "shop", "");
        assertTrue(limited.contains("help"));
        assertFalse(limited.contains("reload"));
        assertFalse(limited.contains("addmodifier"));
    }

    @Test
    void modifierCommandsAddListResetAndValidate() throws Exception {
        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        run(console.sender(), "shop", "addmodifier", "global", "Alice", "1.5");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("permission")));

        console.grant("sparklee.shop.modifiers");
        assertTrue(run(console.sender(), "shop", "addmodifier"));
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));
        run(console.sender(), "shop", "addmodifier", "bogus", "Alice", "1.5");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));
        run(console.sender(), "shop", "addmodifier", "global", "Alice");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));
        run(console.sender(), "shop", "addmodifier", "global", "Alice", "1.5", "bogus");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));
        run(console.sender(), "shop", "addmodifier", "global", "Alice", "notanumber");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("not a valid positive multiplier")));
        run(console.sender(), "shop", "addmodifier", "global", "Nobody", "1.5");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("is not online")));
        run(console.sender(), "shop", "addmodifier", "shop", "Alice", "missing", "1.5");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("No shop named missing")));
        run(console.sender(), "shop", "addmodifier", "item", "Alice", "custom", "missing", "1.5");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("No shop item named missing")));
        run(console.sender(), "shop", "addmodifier", "global", "Alice", "1.5", "buy", "extra");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));

        assertTrue(run(console.sender(), "shop", "addmodifier", "global", "Alice", "1.5"));
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Modifier set for Alice: global all both x1.5")));
        assertEquals(1.5, modifiers.multiplier(alice.id(), "custom", "diamond", PriceModifiers.Mode.BUY));
        assertEquals(1.5, modifiers.multiplier(alice.id(), "custom", "diamond", PriceModifiers.Mode.SELL));

        run(console.sender(), "shop", "addmodifier", "shop", "Alice", "custom", "0.8", "sell");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("shop custom sell x0.8")));
        assertEquals(0.8d, modifiers.multiplier(alice.id(), "custom", "diamond", PriceModifiers.Mode.SELL));
        assertEquals(1.5, modifiers.multiplier(alice.id(), "custom", "diamond", PriceModifiers.Mode.BUY));

        run(console.sender(), "shop", "addmodifier", "item", "Alice", "custom", "diamond", "2", "buy");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("item custom/diamond buy x2.0")));
        assertEquals(2d, modifiers.multiplier(alice.id(), "custom", "diamond", PriceModifiers.Mode.BUY));

        assertTrue(run(console.sender(), "shop", "checkmodifiers", "Alice"));
        List<String> listed = console.takeMessages();
        assertTrue(listed.stream().anyMatch(m -> m.contains("Price modifiers for Alice (3)")), listed.toString());
        assertTrue(listed.stream().anyMatch(m -> m.contains("global all")), listed.toString());
        assertTrue(listed.stream().anyMatch(m -> m.contains("shop custom")), listed.toString());
        assertTrue(listed.stream().anyMatch(m -> m.contains("item custom/diamond")), listed.toString());
        run(console.sender(), "shop", "checkmodifiers", "Bob");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("has no price modifiers")));
        run(console.sender(), "shop", "checkmodifiers");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));

        run(console.sender(), "shop", "resetmodifier");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));
        run(console.sender(), "shop", "resetmodifier", "bogus", "Alice");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));
        run(console.sender(), "shop", "resetmodifier", "global", "Alice", "bogus");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));
        run(console.sender(), "shop", "resetmodifier", "item", "Bob");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Usage: /shop addmodifier")));
        run(console.sender(), "shop", "resetmodifier", "global", "Bob");
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("No matching modifiers")));

        assertTrue(run(console.sender(), "shop", "resetmodifier", "item", "Alice", "custom", "diamond"));
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Removed 1 modifier(s) for Alice on item custom/diamond")));
        assertEquals(1.5, modifiers.multiplier(alice.id(), "custom", "diamond", PriceModifiers.Mode.BUY));
        assertTrue(run(console.sender(), "shop", "resetmodifier", "global", "Alice", "both"));
        // one modifier row covers both modes, so the global reset removes one row
        assertTrue(console.takeMessages().stream().anyMatch(m -> m.contains("Removed 1 modifier(s) for Alice on global all")));
        assertEquals(0.8d, modifiers.multiplier(alice.id(), "custom", "diamond", PriceModifiers.Mode.SELL));
        assertNotNull(modifiers.forPlayer(alice.id()));
    }
}
