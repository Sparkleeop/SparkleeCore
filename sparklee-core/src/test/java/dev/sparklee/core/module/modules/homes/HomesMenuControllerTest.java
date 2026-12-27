package dev.sparklee.core.module.modules.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.homes.HomesMenu.Kind;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HomesMenuControllerTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.homes.menu");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private Path configFile;
    private HomesConfig config;
    private DatabaseService database;
    private HomeStore store;
    private Messages messages;
    private World world;
    private RecordingView view;
    private HomesMenuController controller;
    private HomesCommands commands;
    private FakePlayer alice;
    private UUID owner;

    @BeforeEach
    void setUp() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        configFile = features.resolve("homes.yml");
        Files.writeString(configFile, "enabled: true\nmax-homes: 3\n", StandardCharsets.UTF_8);
        config = HomesConfig.loadOrCreate(configFile);

        TextService text = new TextService(dataFolder.resolve("data"), LOGGER, "en");
        text.load();
        messages = text.bundle(HomesModule.ID);

        TestScheduler inline = new TestScheduler();
        database = new DatabaseService(dataFolder.resolve("db"), LOGGER, DatabaseConfig.defaults(), inline);
        database.start();
        store = new HomeStore(database);
        store.ready().get(5, TimeUnit.SECONDS);

        world = fakeWorld("world");
        view = new RecordingView();
        controller = newController(config);
        commands = new HomesCommands(store, messages, inline, LOGGER, config.maxHomes(), controller, this::world);
        alice = new FakePlayer("Alice")
                .grant("sparklee.homes.use")
                .at(new Location(world, 10.0, 64.0, -5.0, 90.0f, 15.0f));
        owner = alice.id();
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private HomesMenuController newController(HomesConfig homesConfig) {
        return new HomesMenuController(homesConfig, store, messages, new TestScheduler(), LOGGER, view, this::world);
    }

    private World world(String name) {
        return name.equals("world") ? world : null;
    }

    private HomesConfig reloadConfig(String yaml) throws Exception {
        Files.writeString(configFile, yaml, StandardCharsets.UTF_8);
        config = HomesConfig.loadOrCreate(configFile);
        controller = newController(config);
        commands = new HomesCommands(store, messages, new TestScheduler(), LOGGER, config.maxHomes(), controller,
                this::world);
        return config;
    }

    private void save(Home home) throws Exception {
        store.save(home).get(5, TimeUnit.SECONDS);
    }

    private Home home(String name, double x, double y, double z, float yaw, float pitch) {
        return new Home(owner, name, "world", x, y, z, yaw, pitch);
    }

    private HomesMenu menu() {
        return view.last().menu();
    }

    private HomesMenuHolder holder() {
        return view.last().holder();
    }

    private int opened() {
        return view.openedCount();
    }

    // ---- opening -----------------------------------------------------------

    @Test
    void openMenuShowsSavedHomesPrimaryAndEmptySlots() throws Exception {
        save(home("zoo", 1, 2, 3, 0, 0));
        save(home("home", 4, 5, 6, 0, 0));
        save(home("base", 7, 8, 9, 0, 0));

        controller.openMenu(alice.player());

        assertEquals(1, opened());
        assertSame(alice.player(), view.last().player());
        HomesMenu menu = menu();
        assertEquals(0, menu.page());
        assertEquals(1, menu.pages());
        assertEquals(Kind.PRIMARY_HOME, menu.entryAt(12).kind());
        assertEquals("home", menu.entryAt(12).home().name());
        assertEquals(Kind.HOME, menu.entryAt(13).kind());
        assertEquals("base", menu.entryAt(13).home().name());
        assertEquals(Kind.HOME, menu.entryAt(14).kind());
        assertEquals("zoo", menu.entryAt(14).home().name());
        // max-homes 3: only three bed columns exist, the rest are filler.
        assertEquals(Kind.FILLER, menu.entryAt(15).kind());
        assertEquals(Kind.FILLER, menu.entryAt(16).kind());
        assertEquals(Kind.FILLER, menu.entryAt(24).kind());
        assertEquals(Kind.FILLER, menu.entryAt(25).kind());
        assertEquals(Kind.NEW_HOME, menu.entryAt(10).kind());
        assertEquals(Kind.NEW_HOME_INDICATOR, menu.entryAt(19).kind());
        assertEquals(Kind.PRIMARY_DYE, menu.entryAt(21).kind());
        assertEquals(Kind.OTHER_DYE, menu.entryAt(22).kind());
        assertEquals(Kind.OTHER_DYE, menu.entryAt(23).kind());
        assertTrue(controller.isOpen(owner));
        assertTrue(alice.takeMessages().isEmpty(), "opening the menu sends no chat reply");
    }

    @Test
    void openMenuReportsDatabaseFailureWithoutOpening() {
        database.close();

        controller.openMenu(alice.player());

        assertEquals(List.of("Something went wrong while loading your homes. Please try again in a moment."),
                alice.takeMessages());
        assertEquals(0, opened());
        assertFalse(controller.isOpen(owner));
    }

    // ---- clicking saved homes ---------------------------------------------

    @Test
    void clickingMovedPrimaryHomeReReadsTheStoreAndTeleportsToFreshPosition() throws Exception {
        save(home("home", 1, 64, 2, 10, 5));
        controller.openMenu(alice.player());
        assertEquals(1, opened());
        HomesMenuHolder staleMenu = holder();
        assertEquals(1.0, menu().entryAt(12).home().x());
        // Move the home behind the open menu's back: the snapshot still holds the old position.
        save(home("home", 50, 70, -30, 45, 30));

        controller.handleClick(alice.player(), staleMenu, 12);

        assertEquals(List.of("Teleporting to home...", "Welcome to home."), alice.takeMessages());
        assertEquals(1, alice.teleports().size());
        Location target = alice.teleports().get(0);
        assertEquals(world, target.getWorld());
        assertEquals(50.0, target.getX());
        assertEquals(70.0, target.getY());
        assertEquals(-30.0, target.getZ());
        assertEquals(45.0f, target.getYaw());
        assertEquals(30.0f, target.getPitch());
        assertEquals(1, alice.closedInventoryCount(), "the menu closes before teleporting");
        assertEquals(1, opened(), "a successful teleport does not reopen the menu");
        assertFalse(controller.isOpen(owner));
    }

    @Test
    void clickingHomeUsesTheFreshCoordinatesNotTheStaleMenuEntry() throws Exception {
        save(home("base", 1, 64, 2, 0, 0));
        controller.openMenu(alice.player());
        HomesMenuHolder staleMenu = holder();
        // Move "base" far away without refreshing the open menu.
        save(home("base", 100, 80, 200, 0, 0));

        controller.handleClick(alice.player(), staleMenu, 12);

        assertEquals(1, alice.teleports().size());
        assertEquals(100.0, alice.teleports().get(0).getX());
        assertEquals(80.0, alice.teleports().get(0).getY());
        assertEquals(200.0, alice.teleports().get(0).getZ());
        assertEquals(List.of("Teleporting to base...", "Welcome to base."), alice.takeMessages());
    }

    @Test
    void clickingDeletedHomeDoesNotTeleportAndRefreshesTheMenu() throws Exception {
        save(home("home", 4, 5, 6, 0, 0));
        save(home("base", 1, 2, 3, 0, 0));
        controller.openMenu(alice.player());
        HomesMenuHolder staleMenu = holder();
        assertEquals(1, opened());
        assertEquals(Kind.HOME, menu().entryAt(13).kind());
        store.delete(owner, "base").get(5, TimeUnit.SECONDS);

        controller.handleClick(alice.player(), staleMenu, 13);

        assertEquals(List.of("You have no home named base. Set one with /sethome."), alice.takeMessages());
        assertTrue(alice.teleports().isEmpty(), "a deleted home must never teleport");
        assertEquals(0, alice.closedInventoryCount());
        assertEquals(2, opened(), "the stale menu is refreshed from the store");
        assertEquals(Kind.EMPTY, menu().entryAt(13).kind());
        assertEquals(Kind.PRIMARY_HOME, menu().entryAt(12).kind());
        assertTrue(controller.isOpen(owner));
    }

    @Test
    void clickingHomeReportsMissingWorldAndFailedOrRefusedTeleport() throws Exception {
        save(home("home", 4, 5, 6, 0, 0));
        save(home("other", 1, 2, 3, 0, 0));
        // Replace it with the same name in a world that is not loaded.
        save(new Home(owner, "other", "world_missing", 1, 2, 3, 0, 0));
        controller.openMenu(alice.player());

        // Missing world: report it and leave the menu open.
        controller.handleClick(alice.player(), holder(), 13);
        assertEquals(List.of("Home other is in world world_missing, which is not loaded."), alice.takeMessages());
        assertTrue(alice.teleports().isEmpty());
        assertEquals(0, alice.closedInventoryCount());
        assertTrue(controller.isOpen(owner));

        // Teleport refused by the server.
        alice.teleportResult(CompletableFuture.completedFuture(false));
        controller.handleClick(alice.player(), holder(), 12);
        assertEquals(List.of("Teleporting to home...", "Could not teleport to home."), alice.takeMessages());
        assertEquals(1, alice.teleports().size());
        assertEquals(1, alice.closedInventoryCount());
        assertFalse(controller.isOpen(owner));

        // Teleport future fails.
        controller.openMenu(alice.player());
        alice.teleportResult(CompletableFuture.failedFuture(new IllegalStateException("teleport boom")));
        controller.handleClick(alice.player(), holder(), 12);
        assertEquals(List.of("Teleporting to home...", "Could not teleport to home."), alice.takeMessages());
        assertEquals(2, alice.teleports().size());
        assertEquals(2, alice.closedInventoryCount());
    }

    @Test
    void databaseFailureOnSavedHomeClickShowsErrorAndDoesNotTeleport() throws Exception {
        save(home("home", 4, 5, 6, 0, 0));
        controller.openMenu(alice.player());
        database.close();

        controller.handleClick(alice.player(), holder(), 12);

        assertEquals(List.of("Something went wrong while loading your homes. Please try again in a moment."),
                alice.takeMessages());
        assertTrue(alice.teleports().isEmpty());
        assertEquals(0, alice.closedInventoryCount());
        assertTrue(controller.isOpen(owner));
        assertEquals(1, opened());
    }

    // ---- banner: new home --------------------------------------------------

    @Test
    void bannerSavesCurrentPositionAsHomeAndRefreshesTheMenu() throws Exception {
        controller.openMenu(alice.player());
        assertEquals(1, opened());
        assertEquals(Kind.EMPTY, menu().entryAt(12).kind());
        assertEquals(Kind.OTHER_DYE, menu().entryAt(21).kind());

        controller.handleClick(alice.player(), holder(), 10);

        assertEquals(List.of("Home home saved."), alice.takeMessages());
        Home saved = store.find(owner, "home").get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals(world.getName(), saved.world());
        assertEquals(10.0, saved.x());
        assertEquals(64.0, saved.y());
        assertEquals(-5.0, saved.z());
        assertEquals(90.0f, saved.yaw());
        assertEquals(15.0f, saved.pitch());
        assertEquals(2, opened(), "the menu refreshes after saving");
        assertEquals(Kind.PRIMARY_HOME, menu().entryAt(12).kind());
        assertEquals("home", menu().entryAt(12).home().name());
        assertEquals(Kind.PRIMARY_DYE, menu().entryAt(21).kind());
        assertEquals(Kind.EMPTY, menu().entryAt(13).kind());
        assertEquals(Kind.OTHER_DYE, menu().entryAt(22).kind());
        assertTrue(alice.teleports().isEmpty());
        assertEquals(0, alice.closedInventoryCount(), "refresh replaces the inventory instead of leaving it closed");
    }

    @Test
    void bannerAddsDefaultHomeWhenOtherHomesExistButHomeIsFree() throws Exception {
        save(home("base", 1, 64, 2, 0, 0));
        controller.openMenu(alice.player());
        assertEquals(Kind.PRIMARY_HOME, menu().entryAt(12).kind());
        assertEquals("base", menu().entryAt(12).home().name());

        controller.handleClick(alice.player(), holder(), 10);

        assertEquals(List.of("Home home saved."), alice.takeMessages());
        assertEquals(2, store.count(owner).get(5, TimeUnit.SECONDS));
        assertEquals(List.of("home", "base"), menu().homes().stream().map(Home::name).toList(),
                "the new 'home' becomes primary and base stays pale");
        assertEquals(Kind.PRIMARY_HOME, menu().entryAt(12).kind());
        assertEquals("home", menu().entryAt(12).home().name());
        assertEquals(Kind.HOME, menu().entryAt(13).kind());
        assertEquals("base", menu().entryAt(13).home().name());
        assertEquals(Kind.OTHER_DYE, menu().entryAt(22).kind());
    }

    @Test
    void bannerNeverOverwritesExistingHome() throws Exception {
        save(home("home", 1, 64, 2, 0, 0));
        controller.openMenu(alice.player());
        int before = opened();
        // Player moved since opening; clicking the banner must not move their home.
        controller.handleClick(alice.player(), holder(), 10);

        assertEquals(List.of("You already have a home named home. Use /sethome [name] to add another, "
                + "or /sethome home to move it."), alice.takeMessages());
        Home unchanged = store.find(owner, "home").get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals(1.0, unchanged.x());
        assertEquals(64.0, unchanged.y());
        assertEquals(2.0, unchanged.z());
        assertEquals(1, store.count(owner).get(5, TimeUnit.SECONDS));
        assertEquals(before, opened(), "no refresh when nothing was saved");
        assertTrue(controller.isOpen(owner));
    }

    @Test
    void bannerRespectsMaxHomesLimit() throws Exception {
        reloadConfig("enabled: true\nmax-homes: 2\n");
        save(home("base", 1, 64, 2, 0, 0));
        save(home("zoo", 3, 64, 4, 0, 0));
        controller.openMenu(alice.player());
        // No home named "home", so the first by name ("base") is the primary home.
        assertEquals(Kind.PRIMARY_HOME, menu().entryAt(12).kind());
        assertEquals("base", menu().entryAt(12).home().name());
        int before = opened();

        controller.handleClick(alice.player(), holder(), 10);

        assertEquals(List.of("You already have the maximum of 2 homes. Delete one with /delhome first."),
                alice.takeMessages());
        assertTrue(store.find(owner, "home").get(5, TimeUnit.SECONDS).isEmpty());
        assertEquals(2, store.count(owner).get(5, TimeUnit.SECONDS));
        assertEquals(before, opened());
        assertTrue(controller.isOpen(owner));
    }

    @Test
    void bannerDatabaseFailureReportsErrorAndDoesNotRefresh() throws Exception {
        controller.openMenu(alice.player());
        int before = opened();
        database.close();

        controller.handleClick(alice.player(), holder(), 10);

        assertEquals(List.of("Something went wrong while loading your homes. Please try again in a moment."),
                alice.takeMessages());
        assertEquals(before, opened(), "a failed save must not reopen or refresh the menu");
        assertTrue(alice.teleports().isEmpty());
    }

    // ---- empty, decorative, paging ----------------------------------------

    @Test
    void emptySlotClickOnlySendsAShortMessage() throws Exception {
        controller.openMenu(alice.player());
        int before = opened();

        controller.handleClick(alice.player(), holder(), 12);

        assertEquals(List.of("This home slot is empty. Click the banner to save your current position."),
                alice.takeMessages());
        assertEquals(before, opened());
        assertEquals(0, store.count(owner).get(5, TimeUnit.SECONDS));
        assertTrue(alice.teleports().isEmpty());
        assertEquals(0, alice.closedInventoryCount());
        assertTrue(controller.isOpen(owner));
    }

    @Test
    void decorativeClicksDoNothing() throws Exception {
        save(home("home", 1, 64, 2, 0, 0));
        controller.openMenu(alice.player());
        int before = opened();
        for (int slot : new int[] {0, 8, 9, 11, 17, 18, 19, 20, 21, 26, 27, 35, 99, -1}) {
            controller.handleClick(alice.player(), holder(), slot);
        }

        assertTrue(alice.takeMessages().isEmpty());
        assertTrue(alice.teleports().isEmpty());
        assertEquals(before, opened());
        assertEquals(0, alice.closedInventoryCount());
        assertEquals(1, store.count(owner).get(5, TimeUnit.SECONDS));
        assertTrue(controller.isOpen(owner));
    }

    @Test
    void pageArrowsTurnPagesWhenMaxHomesIsAboveFive() throws Exception {
        reloadConfig("enabled: true\nmax-homes: 7\n");
        for (Home home : List.of(
                home("zoo", 6, 64, 0, 0, 0),
                home("base", 1, 64, 0, 0, 0),
                home("farm", 2, 64, 0, 0, 0),
                home("home", 3, 64, 0, 0, 0),
                home("mine", 4, 64, 0, 0, 0),
                home("port", 5, 64, 0, 0, 0))) {
            save(home);
        }
        controller.openMenu(alice.player());
        assertEquals(2, menu().pages());
        assertEquals(0, menu().page());
        assertEquals(Kind.PRIMARY_HOME, menu().entryAt(12).kind());
        assertEquals(Kind.HOME, menu().entryAt(16).kind());
        assertEquals("port", menu().entryAt(16).home().name());
        assertEquals(Kind.NEXT_PAGE, menu().entryAt(32).kind());
        assertEquals(Kind.FILLER, menu().entryAt(30).kind());

        controller.handleClick(alice.player(), holder(), 32);
        assertEquals(2, opened());
        assertEquals(1, menu().page());
        assertEquals(Kind.HOME, menu().entryAt(12).kind());
        assertEquals("zoo", menu().entryAt(12).home().name());
        assertEquals(Kind.EMPTY, menu().entryAt(13).kind());
        assertEquals(Kind.FILLER, menu().entryAt(14).kind());
        assertEquals(Kind.OTHER_DYE, menu().entryAt(21).kind());
        assertEquals(Kind.OTHER_DYE, menu().entryAt(22).kind());
        assertEquals(Kind.FILLER, menu().entryAt(23).kind());
        assertEquals(Kind.PREVIOUS_PAGE, menu().entryAt(30).kind());
        assertEquals(Kind.FILLER, menu().entryAt(32).kind());
        assertTrue(alice.takeMessages().isEmpty());

        controller.handleClick(alice.player(), holder(), 30);
        assertEquals(3, opened());
        assertEquals(0, menu().page());
        assertEquals("home", menu().entryAt(12).home().name());
        assertEquals(Kind.NEXT_PAGE, menu().entryAt(32).kind());

        // A home on the second page still teleports through the same re-read path.
        controller.handleClick(alice.player(), holder(), 32);
        controller.handleClick(alice.player(), holder(), 12);
        assertEquals(1, alice.teleports().size());
        assertEquals(6.0, alice.teleports().get(0).getX());
        assertEquals(List.of("Teleporting to zoo...", "Welcome to zoo."), alice.takeMessages());
    }

    // ---- close cleanup -----------------------------------------------------

    @Test
    void closeCleanupRemovesOnlyTheMatchingHolder() throws Exception {
        controller.openMenu(alice.player());
        HomesMenuHolder first = holder();
        assertTrue(controller.isOpen(owner));

        controller.handleClose(alice.player(), new HomesMenuHolder(HomesMenu.build(config, List.of())));
        assertTrue(controller.isOpen(owner), "an unrelated holder must not drop the open menu");
        controller.handleClose(alice.player(), first);
        assertFalse(controller.isOpen(owner));
    }

    @Test
    void oldMenuCloseDoesNotRemoveTheReplacementMenuAndDeactivateClearsAll() throws Exception {
        reloadConfig("enabled: true\nmax-homes: 7\n");
        save(home("home", 1, 64, 2, 0, 0));
        for (String name : new String[] {"a", "b", "c", "d", "e"}) {
            save(home(name, 2, 64, 2, 0, 0));
        }
        controller.openMenu(alice.player());
        HomesMenuHolder first = holder();
        controller.handleClick(alice.player(), first, 32);
        HomesMenuHolder second = holder();
        assertFalse(first == second, "turning a page opens a replacement menu");
        assertTrue(controller.isOpen(owner));

        // The close event for the replaced inventory arrives after the new menu opened.
        controller.handleClose(alice.player(), first);
        assertTrue(controller.isOpen(owner), "closing the old inventory must not untrack the new menu");
        controller.handleClose(alice.player(), second);
        assertFalse(controller.isOpen(owner));

        controller.openMenu(alice.player());
        assertTrue(controller.isOpen(owner));
        controller.deactivate();
        assertFalse(controller.isOpen(owner), "disabling forgets tracked menus");
    }

    // ---- listener events ---------------------------------------------------

    @Test
    void listenerRoutesOnlyTopClicksInHomesMenusAndCancelsThem() throws Exception {
        save(home("home", 1, 64, 2, 0, 0));
        controller.openMenu(alice.player());
        HomesMenuHolder menuHolder = holder();
        Inventory top = fakeInventory(menuHolder, HomesMenu.SIZE);
        Inventory bottom = fakeInventory(null, 36);
        InventoryView menuView = fakeView(top, bottom, alice.player());
        HomesMenuListeners listeners = new HomesMenuListeners(controller);

        // Top-inventory click on the home bed: cancelled and routed to teleport.
        InventoryClickEvent topClick = clickEvent(menuView, 12);
        listeners.onClick(topClick);
        assertTrue(topClick.isCancelled());
        assertEquals(1, alice.teleports().size());
        assertFalse(controller.isOpen(owner));
        assertEquals(List.of("Teleporting to home...", "Welcome to home."), alice.takeMessages());

        // Reopen; a click in the player's own inventory is cancelled but not routed.
        controller.openMenu(alice.player());
        HomesMenuHolder second = holder();
        InventoryView secondView = fakeView(fakeInventory(second, HomesMenu.SIZE), bottom, alice.player());
        InventoryClickEvent bottomClick = clickEvent(secondView, 45);
        listeners.onClick(bottomClick);
        assertTrue(bottomClick.isCancelled(), "clicks anywhere are cancelled while a homes menu is open");
        assertEquals(1, alice.teleports().size());
        assertTrue(alice.takeMessages().isEmpty());

        // Top click on filler: cancelled and harmless.
        InventoryClickEvent fillerClick = clickEvent(secondView, 0);
        listeners.onClick(fillerClick);
        assertTrue(fillerClick.isCancelled());
        assertEquals(1, alice.teleports().size());

        // Any other inventory is left completely alone.
        Inventory foreign = fakeInventory(new ForeignHolder(), 27);
        InventoryView foreignView = fakeView(foreign, bottom, alice.player());
        InventoryClickEvent foreignClick = clickEvent(foreignView, 0);
        listeners.onClick(foreignClick);
        assertFalse(foreignClick.isCancelled(), "only inventories carrying the homes holder are handled");
        assertEquals(1, alice.teleports().size());
    }

    @Test
    void listenerCancelsDragsAndCleansUpOnCloseOnlyForHomesMenus() throws Exception {
        controller.openMenu(alice.player());
        HomesMenuHolder first = holder();
        Inventory bottom = fakeInventory(null, 36);
        InventoryView menuView = fakeView(fakeInventory(first, HomesMenu.SIZE), bottom, alice.player());
        HomesMenuListeners listeners = new HomesMenuListeners(controller);

        InventoryDragEvent drag = new InventoryDragEvent(menuView, new StubItem("old"), new StubItem("new"),
                false, Map.of(0, new StubItem("new")));
        listeners.onDrag(drag);
        assertTrue(drag.isCancelled());

        Inventory foreign = fakeInventory(new ForeignHolder(), 27);
        InventoryView foreignView = fakeView(foreign, bottom, alice.player());
        InventoryDragEvent foreignDrag = new InventoryDragEvent(foreignView, new StubItem("old"),
                new StubItem("new"), false, Map.of(0, new StubItem("new")));
        listeners.onDrag(foreignDrag);
        assertFalse(foreignDrag.isCancelled(), "drag in other inventories is ignored");

        // Close event for a foreign inventory leaves the homes menu tracked.
        listeners.onClose(new InventoryCloseEvent(foreignView));
        assertTrue(controller.isOpen(owner));
        // Close event for the homes menu cleans it up.
        listeners.onClose(new InventoryCloseEvent(menuView));
        assertFalse(controller.isOpen(owner));
    }

    // ---- command wiring ----------------------------------------------------

    @Test
    void homesCommandOpensMenuForPlayersWhileConsoleKeepsTheTextReply() throws Exception {
        save(home("home", 1, 64, 2, 0, 0));
        FakePlayer.Sender console = new FakePlayer.Sender("Console");

        assertTrue(commands.onCommand(console.sender(), command("homes"), "homes", new String[0]));
        assertEquals(List.of("Only players can use this command."), console.takeMessages());
        assertEquals(0, opened());

        assertTrue(commands.onCommand(alice.player(), command("homes"), "homes", new String[0]));
        assertEquals(1, opened(), "/homes opens the menu instead of sending the chat list");
        assertTrue(alice.takeMessages().isEmpty());
        assertTrue(controller.isOpen(owner));
        assertEquals(Kind.PRIMARY_HOME, menu().entryAt(12).kind());

        assertTrue(commands.onCommand(alice.player(), command("homes"), "homes", new String[] {"extra"}));
        assertEquals(List.of("Usage: /homes"), alice.takeMessages());
        assertEquals(1, opened());

        // The other home commands keep working unchanged alongside the menu.
        assertTrue(commands.onCommand(alice.player(), command("sethome"), "sethome", new String[] {"base"}));
        assertEquals(List.of("Home base saved."), alice.takeMessages());
        assertEquals(2, store.count(owner).get(5, TimeUnit.SECONDS));
        assertNotNull(store.find(owner, "base").get(5, TimeUnit.SECONDS).orElse(null));
        assertEquals(1, opened(), "/sethome does not force the menu open");
    }

    // ---- helpers and fakes --------------------------------------------------

    private static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String commandLabel, String[] args) {
                return false;
            }
        };
    }

    private static World fakeWorld(String name) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "toString" -> "World(" + name + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static InventoryClickEvent clickEvent(InventoryView view, int rawSlot) {
        return new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot,
                ClickType.LEFT, InventoryAction.PICKUP_ALL);
    }

    private static Inventory fakeInventory(InventoryHolder holder, int size) {
        return (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(),
                new Class<?>[] {Inventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getHolder" -> holder;
                    case "getSize" -> size;
                    case "getType" -> InventoryType.CHEST;
                    case "toString" -> "FakeInventory(" + size + ", " + holder + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static InventoryView fakeView(Inventory top, Inventory bottom, Player player) {
        int topSize = top.getSize();
        return (InventoryView) Proxy.newProxyInstance(
                InventoryView.class.getClassLoader(),
                new Class<?>[] {InventoryView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getTopInventory" -> top;
                    case "getBottomInventory" -> bottom;
                    case "getPlayer" -> player;
                    case "getInventory" -> args != null && args.length == 1 && args[0] instanceof Integer raw
                            ? (raw >= 0 && raw < topSize ? top : bottom)
                            : null;
                    case "getType" -> InventoryType.CHEST;
                    case "getSlotType" -> InventoryType.SlotType.CONTAINER;
                    case "getTitle", "getOriginalTitle" -> "HOMES";
                    case "convertSlot" -> args != null && args.length == 1 ? args[0] : 0;
                    case "countSlots" -> topSize + bottom.getSize();
                    case "toString" -> "FakeInventoryView";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static final class ForeignHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private static final class RecordingView implements HomesMenuView {

        record Opened(Player player, HomesMenu menu, HomesMenuHolder holder) {
        }

        private final List<Opened> opened = new ArrayList<>();

        @Override
        public HomesMenuHolder open(Player player, HomesMenu menu) {
            HomesMenuHolder holder = new HomesMenuHolder(menu);
            opened.add(new Opened(player, menu, holder));
            return holder;
        }

        Opened last() {
            return opened.get(opened.size() - 1);
        }

        int openedCount() {
            return opened.size();
        }
    }
}
