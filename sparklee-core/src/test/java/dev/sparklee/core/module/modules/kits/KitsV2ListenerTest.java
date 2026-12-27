package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.kits.KitsV2TestSupport.RecordingGuiView;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsV2ListenerTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.v2listener");
    private static final long START = 1_700_000_000_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static final String CONFIG_YAML = """
            enabled: true
            settings:
              short-commands: true
            kits:
              starter:
                name: "&6Starter"
                icon: CHEST
                permission: ""
                order: 1
                cooldown-seconds: 60
                items:
                  - { material: STONE_SWORD, amount: 1 }
              once:
                name: Once
                icon: DIAMOND
                permission: ""
                order: 2
                one-time: true
                items:
                  - { material: DIAMOND, amount: 1 }
            """;

    private static final String MAIN_MENU = """
            title: "&6Kits"
            size: 27
            content-slots: [10]
            kits:
              category: ""
            items: []
            """;

    @TempDir
    Path dataFolder;

    private Path configFile;
    private DatabaseService database;
    private KitStore store;
    private KitsConfig config;
    private Messages messages;
    private AtomicLong clock;
    private TestScheduler scheduler;
    private KitsService service;
    private RecordingGuiView view;
    private KitsGuiController gui;
    private KitsAdminService admin;
    private KitsEditor editor;
    private KitsListeners listeners;
    private FakePlayer alice;
    private FakePlayer bob;
    private FakePlayer adminPlayer;

    @BeforeEach
    void setUp() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        configFile = features.resolve("kits.yml");
        Files.writeString(configFile, CONFIG_YAML);
        config = KitsConfig.loadOrCreate(configFile);
        Path menus = dataFolder.resolve("kits");
        Files.createDirectories(menus);
        Files.writeString(menus.resolve("main.yml"), MAIN_MENU);
        KitMenus menusModel = KitsMenusLoader.load(dataFolder, config, false);

        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle(KitsModule.ID);
        database = new DatabaseService(dataFolder.resolve("db"), LOGGER, DatabaseConfig.defaults(),
                new TestScheduler());
        database.start();
        store = new KitStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
        clock = new AtomicLong(START);
        List<String> dispatched = Collections.synchronizedList(new ArrayList<>());
        scheduler = new TestScheduler();
        service = new KitsService(config, store, KitsV2TestSupport.stubFactory(), scheduler, LOGGER,
                clock::get, command -> {
                    dispatched.add(command);
                    return true;
                }, new KitsService.Extras(text, null, messages, (who, command) -> true));
        view = new RecordingGuiView();
        gui = new KitsGuiController(service, messages, scheduler, LOGGER, menusModel, view);
        admin = new KitsAdminService(configFile, service::config, service::updateConfig,
                KitsConfigWriter::write, null, KitsV2TestSupport.stubFactory(), LOGGER);
        editor = new KitsEditor(service, admin, messages, view, LOGGER);
        listeners = new KitsListeners(gui, editor, service, scheduler, LOGGER);
        alice = new FakePlayer("Alice").grant(KitsModule.PERMISSION_USE);
        bob = new FakePlayer("Bob").grant(KitsModule.PERMISSION_USE);
        adminPlayer = new FakePlayer("Admin").grant(KitsModule.PERMISSION_ADMIN, KitsModule.PERMISSION_USE);
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.close();
        }
    }

    private static Inventory inventory(InventoryHolder holder, int size) {
        ItemStack[] items = new ItemStack[size];
        return (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(),
                new Class<?>[] {Inventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getHolder" -> holder;
                    case "getSize" -> size;
                    case "getType" -> InventoryType.CHEST;
                    case "getItem" -> {
                        int slot = (Integer) args[0];
                        yield slot >= 0 && slot < size ? items[slot] : null;
                    }
                    case "setItem" -> {
                        int slot = (Integer) args[0];
                        if (slot >= 0 && slot < size) {
                            items[slot] = (ItemStack) args[1];
                        }
                        yield null;
                    }
                    case "getMaxStackSize" -> 64;
                    case "toString" -> "FakeKitInventory(" + size + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static InventoryView view(Inventory top, Inventory bottom, Player player) {
        int topSize = top.getSize();
        return (InventoryView) Proxy.newProxyInstance(
                InventoryView.class.getClassLoader(),
                new Class<?>[] {InventoryView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getTopInventory" -> top;
                    case "getBottomInventory" -> bottom;
                    case "getPlayer" -> player;
                    case "getInventory" -> args != null && args.length == 1 && args[0] instanceof Integer raw
                            ? (raw >= 0 && raw < topSize ? top : bottom) : null;
                    case "getType" -> InventoryType.CHEST;
                    case "getSlotType" -> InventoryType.SlotType.CONTAINER;
                    case "getTitle", "getOriginalTitle" -> "KITS";
                    case "convertSlot" -> args != null && args.length == 1 ? args[0] : 0;
                    case "countSlots" -> topSize + bottom.getSize();
                    case "toString" -> "FakeKitView";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static InventoryClickEvent click(InventoryView view, int rawSlot, ClickType type, InventoryAction action) {
        return new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot, type, action);
    }

    // ---- menu / preview / edit clicks -------------------------------------

    @Test
    void pluginInventoryClicksAreCancelledRoutedAndForeignInventoriesAreIgnored() throws Exception {
        // Claim through a real click event on a KitGuiHolder.
        gui.openMenu(alice.player());
        KitGuiSession session = view.lastSession();
        assertEquals(0, session.page());
        Inventory top = inventory(new KitGuiHolder(session), session.size());
        Inventory bottom = inventory(null, 36);
        InventoryView aliceView = view(top, bottom, alice.player());
        int opensBefore = view.openCount();
        InventoryClickEvent claimClick = click(aliceView, 10, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(claimClick);
        assertTrue(claimClick.isCancelled());
        assertEquals(List.of("You claimed kit Starter."), alice.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE_SWORD"));
        assertTrue(store.find(alice.id(), "starter").get(5, TimeUnit.SECONDS).isPresent());
        assertEquals(opensBefore + 1, view.openCount(), "claiming refreshes the menu through the controller");

        // Shift click previews without claiming or refreshing.
        gui.openMenu(bob.player());
        KitGuiSession bobSession = view.lastSession();
        Inventory bobTop = inventory(new KitGuiHolder(bobSession), bobSession.size());
        InventoryView bobView = view(bobTop, inventory(null, 36), bob.player());
        int opens = view.openCount();
        int previews = view.previews.size();
        InventoryClickEvent shiftClick = click(bobView, 10, ClickType.SHIFT_LEFT,
                InventoryAction.MOVE_TO_OTHER_INVENTORY);
        listeners.onClick(shiftClick);
        assertTrue(shiftClick.isCancelled());
        assertTrue(shiftClick.isShiftClick());
        assertEquals(previews + 1, view.previews.size());
        assertEquals("starter", view.previews.get(view.previews.size() - 1).kit().id());
        assertEquals(0, bob.countTag("starter:STONE_SWORD"));
        assertTrue(store.find(bob.id(), "starter").get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(bob.takeMessages().isEmpty());
        assertEquals(opens, view.openCount());

        // Clicking the player's own inventory inside a kit menu is cancelled but not routed.
        InventoryClickEvent bottomClick = click(bobView, 10 + 7, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(bottomClick);
        assertTrue(bottomClick.isCancelled(), "nothing can be moved while a plugin menu is open");
        assertEquals(opens, view.openCount());
        assertTrue(bob.takeMessages().isEmpty());
        assertTrue(store.find(bob.id(), "starter").get(5, TimeUnit.SECONDS).isEmpty());

        // Out-of-range click and an empty menu slot are cancelled with no effect.
        InventoryClickEvent outOfRange = click(bobView, 27 + 500, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(outOfRange);
        assertTrue(outOfRange.isCancelled());
        InventoryClickEvent emptySlot = click(bobView, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(emptySlot);
        assertTrue(emptySlot.isCancelled());
        assertEquals(opens, view.openCount());
        assertTrue(bob.takeMessages().isEmpty());

        // Foreign inventories are never cancelled and never routed.
        Inventory foreignTop = inventory(null, 27);
        InventoryView foreignView = view(foreignTop, inventory(null, 36), bob.player());
        InventoryClickEvent foreignClick = click(foreignView, 10, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(foreignClick);
        assertFalse(foreignClick.isCancelled());
        assertEquals(opens, view.openCount());
        assertTrue(bob.takeMessages().isEmpty());
        assertTrue(view.previews.size() == previews + 1, "no extra preview from foreign inventory");

        // Drags are cancelled only for plugin inventories and never route.
        InventoryDragEvent pluginDrag = new InventoryDragEvent(
                bobView, new StubItem("cursor"), null, false, Map.of(10, new StubItem("dragged")));
        listeners.onDrag(pluginDrag);
        assertTrue(pluginDrag.isCancelled());
        InventoryDragEvent foreignDrag = new InventoryDragEvent(
                foreignView, new StubItem("cursor"), null, false, Map.of(10, new StubItem("dragged")));
        listeners.onDrag(foreignDrag);
        assertFalse(foreignDrag.isCancelled());
        assertTrue(bob.takeMessages().isEmpty());
        assertTrue(store.find(bob.id(), "starter").get(5, TimeUnit.SECONDS).isEmpty());

        // Preview holder clicks and drags are cancelled and read-only.
        Inventory previewTop = inventory(new KitPreviewHolder("starter"), 27);
        InventoryView previewView = view(previewTop, inventory(null, 36), bob.player());
        InventoryClickEvent previewClick = click(previewView, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(previewClick);
        assertTrue(previewClick.isCancelled());
        InventoryDragEvent previewDrag = new InventoryDragEvent(
                previewView, new StubItem("cursor"), null, false, Map.of(0, new StubItem("dragged")));
        listeners.onDrag(previewDrag);
        assertTrue(previewDrag.isCancelled());
        assertEquals(0, bob.countTag("starter:STONE_SWORD"));
        assertTrue(store.find(bob.id(), "starter").get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(bob.takeMessages().isEmpty());

        // Edit holder clicks route to the editor and save toggles immediately.
        editor.open(adminPlayer.player(), "starter");
        KitEditSession editSession = view.edits.get(view.edits.size() - 1).session();
        Inventory editTop = inventory(new KitEditHolder(editSession), editSession.size());
        InventoryView editView = view(editTop, inventory(null, 36), adminPlayer.player());
        InventoryClickEvent toggle = click(editView, 13, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(toggle);
        assertTrue(toggle.isCancelled());
        assertTrue(service.config().find("starter").orElseThrow().oneTime());
        assertEquals(List.of("Saved one-time for kit starter."), adminPlayer.takeMessages());
        int editsAfterToggle = view.edits.size();
        InventoryClickEvent editFiller = click(editView, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(editFiller);
        assertTrue(editFiller.isCancelled());
        assertEquals(editsAfterToggle, view.edits.size());
        int closed = adminPlayer.closedInventoryCount();
        KitEditSession reopened = view.edits.get(view.edits.size() - 1).session();
        InventoryView reopenedView = view(
                inventory(new KitEditHolder(reopened), reopened.size()),
                inventory(null, 36), adminPlayer.player());
        InventoryClickEvent close = click(reopenedView, 49, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        listeners.onClick(close);
        assertTrue(close.isCancelled());
        assertEquals(closed + 1, adminPlayer.closedInventoryCount());
    }

    // ---- edit chat prompt and quit ---------------------------------------

    @Test
    void chatInputIsCancelledAndAppliedForPendingPromptsOnlyAndQuitClearsPrompts() throws Exception {
        editor.open(adminPlayer.player(), "starter");
        KitEditSession session = view.edits.get(view.edits.size() - 1).session();
        editor.handleClick(adminPlayer.player(), session, 11);
        assertEquals(List.of("Type the new value for cooldown in chat, or 'cancel'."),
                adminPlayer.takeMessages());
        assertTrue(editor.hasPendingPrompt(adminPlayer.player()));

        ChatRenderer renderer = (ChatRenderer) Proxy.newProxyInstance(
                ChatRenderer.class.getClassLoader(), new Class<?>[] {ChatRenderer.class},
                (proxy, method, args) -> null);
        AsyncChatEvent promptChat = new AsyncChatEvent(false, adminPlayer.player(), Set.of(),
                renderer, Component.text("240"), Component.text("240"), null);
        listeners.onChat(promptChat);
        assertTrue(promptChat.isCancelled());
        assertFalse(editor.hasPendingPrompt(adminPlayer.player()));
        assertEquals(240, service.config().find("starter").orElseThrow().cooldownSeconds());
        assertEquals(240, KitsConfig.loadOrCreate(configFile).find("starter").orElseThrow().cooldownSeconds());
        assertEquals(List.of("Saved cooldown for kit starter."), adminPlayer.takeMessages());

        // A chat message without a pending prompt is left alone.
        AsyncChatEvent normalChat = new AsyncChatEvent(false, adminPlayer.player(), Set.<Audience>of(),
                renderer, Component.text("hello"), Component.text("hello"), null);
        listeners.onChat(normalChat);
        assertFalse(normalChat.isCancelled());
        assertTrue(adminPlayer.takeMessages().isEmpty());

        // Quitting clears a pending prompt; a later chat is not consumed.
        editor.handleClick(adminPlayer.player(), view.edits.get(view.edits.size() - 1).session(), 11);
        adminPlayer.takeMessages();
        assertTrue(editor.hasPendingPrompt(adminPlayer.player()));
        listeners.onQuit(new PlayerQuitEvent(adminPlayer.player(), Component.empty()));
        assertFalse(editor.hasPendingPrompt(adminPlayer.player()));
        AsyncChatEvent afterQuit = new AsyncChatEvent(false, adminPlayer.player(), Set.of(),
                renderer, Component.text("999"), Component.text("999"), null);
        listeners.onChat(afterQuit);
        assertFalse(afterQuit.isCancelled());
        assertEquals(240, service.config().find("starter").orElseThrow().cooldownSeconds());
        assertEquals(240, KitsConfig.loadOrCreate(configFile).find("starter").orElseThrow().cooldownSeconds());
        assertTrue(adminPlayer.takeMessages().isEmpty());
    }
}
