package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.kits.KitsV2TestSupport.DropWorld;
import dev.sparklee.core.module.modules.kits.KitsV2TestSupport.RecordingGuiView;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsV2MenuGuiTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.v2menu");
    private static final long START = 1_700_000_000_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static final String CONFIG_YAML = """
            enabled: true
            settings:
              short-commands: true
              menus-folder: "kits"
              main-menu: "main"
            defaults:
              permission: "sparklee.kits.<kit>"
            kits:
              starter:
                name: "&6Starter"
                icon: CHEST
                permission: ""
                order: 1
                category: "default"
                items: [{ material: STONE, amount: 1 }]
                display:
                  default:
                    material: CHEST
                    name: "&6<kit>"
                    lore: ["&7For <player>", "&7State <state>", "&7Time <time>"]
                    status: "&aReady"
                  cooldown:
                    material: CLOCK
                    name: "&e<kit>"
                    lore: ["&7Wait <time>"]
                    status: "&c<time>"
              daily:
                name: "Daily"
                icon: DIAMOND
                permission: ""
                order: 2
                category: "default"
                cooldown-seconds: 3600
                items: [{ material: APPLE, amount: 2 }]
                display:
                  cooldown:
                    material: CLOCK
                    name: "&e<kit>"
                    lore: ["&7Cooldown <time>"]
                    status: "&cWait <time>"
              extra:
                name: Extra
                icon: IRON_INGOT
                permission: ""
                order: 3
                category: "default"
                items: [{ material: IRON_INGOT, amount: 1 }]
              bonus:
                name: Bonus
                icon: EMERALD
                permission: ""
                order: 4
                category: "default"
                items: [{ material: EMERALD, amount: 1 }]
              vip:
                name: VIP
                icon: GOLD_INGOT
                permission: "sparklee.kits.vip"
                order: 1
                category: "vip"
                items: [{ material: GOLD_INGOT, amount: 1 }]
                display:
                  no-permission:
                    material: BARRIER
                    name: "&cLocked <kit>"
                    status: "&cNo permission"
              event:
                name: Event
                icon: EMERALD
                permission: ""
                order: 2
                category: "vip"
                items: [{ material: EMERALD, amount: 2 }]
              dropful:
                name: Dropful
                icon: DIAMOND
                permission: ""
                category: "drop"
                drop-on-full: true
                items: [{ material: DIAMOND, amount: 2 }]
            """;

    private static final String MAIN_MENU = """
            title: "&6Kits <page>/<pages> <menu> <player>"
            size: 27
            filler:
              material: GRAY_STAINED_GLASS_PANE
              name: " "
            content-slots: [10, 11, 12]
            kits:
              category: "default"
            items:
              - { slot: 0, material: ARROW, name: "&ePrev <page>/<pages>", action: prev-page }
              - { slot: 1, material: ARROW, name: "&eNext <page>/<pages>", action: next-page }
              - { slot: 2, material: CHEST, name: "&6VIP", action: open-menu, menu: vip }
              - { slot: 3, material: PAPER, name: "&ePage 2", action: page, page: 1 }
              - slot: 4
                material: COMPASS
                name: "&eRun"
                action: run-command
                run-as: player
                commands: ["say <player> <menu> <page>/<pages>"]
              - slot: 5
                material: REDSTONE
                name: "&eConsole"
                action: run-command
                run-as: console
                commands: ["broadcast <player> : <menu>/<page>"]
              - { slot: 6, material: BARRIER, name: "&cClose", action: close }
              - { slot: 7, material: STONE, name: "&7Nothing", action: none }
              - { slot: 8, material: EMERALD, name: "&aSecret", action: close, permission: "sparklee.secret" }
            """;

    private static final String VIP_MENU = """
            title: "&6VIP <page>/<pages> <menu>"
            size: 27
            content-slots: [10, 11]
            kits:
              category: "vip"
            items:
              - { slot: 0, material: PAPER, name: "Back to page 2", action: page, menu: main, page: 1 }
              - { slot: 1, material: ARROW, name: "Prev", action: prev-page }
              - { slot: 2, material: ARROW, name: "Next", action: next-page }
            """;

    private static final String EXPLICIT_MENU = """
            title: "&6Explicit"
            size: 27
            content-slots: [0]
            kits:
              category: "drop"
            items:
              - { slot: 5, kit: vip, action: preview-kit }
              - { slot: 6, kit: daily, action: claim-kit }
              - { slot: 7, kit: starter, action: kit }
              - { slot: 8, material: CHEST, name: "Main", action: open-menu, menu: main }
            """;

    private static final String DROP_MENU = """
            title: "&6Drop"
            size: 27
            content-slots: [10]
            kits:
              category: "drop"
            items: []
            """;

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private KitStore store;
    private KitsConfig config;
    private TextService text;
    private Messages messages;
    private java.util.concurrent.atomic.AtomicLong clock;
    private List<String> dispatched;
    private List<String> playerCommands;
    private TestScheduler scheduler;
    private KitsService service;
    private KitMenus menus;
    private RecordingGuiView view;
    private KitsGuiController gui;
    private FakePlayer alice;
    private FakePlayer noVip;

    @BeforeEach
    void setUp() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Path file = features.resolve("kits.yml");
        Files.writeString(file, CONFIG_YAML);
        config = KitsConfig.loadOrCreate(file);
        Path menusFolder = dataFolder.resolve("kits");
        Files.createDirectories(menusFolder);
        Files.writeString(menusFolder.resolve("main.yml"), MAIN_MENU);
        Files.writeString(menusFolder.resolve("vip.yml"), VIP_MENU);
        Files.writeString(menusFolder.resolve("explicit.yml"), EXPLICIT_MENU);
        Files.writeString(menusFolder.resolve("drop.yml"), DROP_MENU);
        menus = KitsMenusLoader.load(dataFolder, config, false);

        text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle(KitsModule.ID);
        database = new DatabaseService(dataFolder.resolve("db"), LOGGER, DatabaseConfig.defaults(),
                new TestScheduler());
        database.start();
        store = new KitStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
        clock = new java.util.concurrent.atomic.AtomicLong(START);
        dispatched = Collections.synchronizedList(new ArrayList<>());
        playerCommands = Collections.synchronizedList(new ArrayList<>());
        scheduler = new TestScheduler();
        service = new KitsService(config, store, KitsV2TestSupport.stubFactory(), scheduler, LOGGER, clock::get,
                command -> {
                    dispatched.add(command);
                    return true;
                }, new KitsService.Extras(text, null, messages, (who, command) -> {
                    playerCommands.add(command);
                    return true;
                }));
        view = new RecordingGuiView();
        gui = new KitsGuiController(service, messages, scheduler, LOGGER, menus, view);
        alice = new FakePlayer("Alice").grant(KitsModule.PERMISSION_USE, "sparklee.kits.vip");
        noVip = new FakePlayer("NoVip").grant(KitsModule.PERMISSION_USE);
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.close();
        }
    }

    private KitGuiSession openMain(FakePlayer player) {
        gui.openConfiguredMenu(player.player(), "main", 0);
        return view.lastSession();
    }

    private static int kitSlot(KitGuiSession session, String kitId) {
        return session.slots().stream()
                .filter(slot -> kitId.equals(slot.kitId()))
                .findFirst().orElseThrow().slot();
    }

    // ---- menu loading and rendering ---------------------------------------

    @Test
    void loadedMenusRenderPagesCategoriesKitStatesAndStaticButtons() {
        assertEquals(4, menus.size());
        assertEquals("main", menus.mainMenu());

        gui.openConfiguredMenu(alice.player(), "main", 0);
        assertEquals(1, view.openCount());
        KitGuiSession page0 = view.lastSession();
        assertEquals("main", page0.menuId());
        assertEquals(0, page0.page());
        assertEquals(2, page0.totalPages());
        assertEquals(27, page0.size());
        assertEquals("Kits 1/2 main Alice", KitsV2TestSupport.plain(page0.title()));
        assertEquals(List.of("starter", "daily", "extra"), page0.visibleKitIds());

        KitGuiSession.Slot starter = page0.slotAt(10);
        assertEquals("starter", starter.kitId());
        assertEquals(KitDisplayState.DEFAULT, starter.state());
        assertEquals(Material.CHEST, starter.material());
        assertEquals("Starter", KitsV2TestSupport.plain(starter.name()));
        assertEquals(List.of("For Alice", "State default", "Time 0s", "Ready"),
                KitsV2TestSupport.plain(starter.lore()));

        KitGuiSession.Slot daily = page0.slotAt(11);
        assertEquals(Material.DIAMOND, daily.material(), "unconfigured state falls back to the kit icon");
        assertEquals("Daily", KitsV2TestSupport.plain(daily.name()));
        assertEquals(List.of("Available", "Click to claim"), KitsV2TestSupport.plain(daily.lore()));

        // Filler covers empty slots; static buttons render their templates.
        KitGuiSession.Slot filler = page0.slotAt(13);
        assertNull(filler.kitId());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, filler.material());
        assertEquals(" ", KitsV2TestSupport.plain(filler.name()));
        assertEquals(KitMenuItem.Action.NONE, filler.action());

        KitGuiSession.Slot prev = page0.slotAt(0);
        assertEquals(Material.ARROW, prev.material());
        assertEquals("Prev 1/2", KitsV2TestSupport.plain(prev.name()));
        assertEquals(KitMenuItem.Action.PREV_PAGE, prev.action());
        assertEquals("Next 1/2", KitsV2TestSupport.plain(page0.slotAt(1).name()));
        assertEquals(KitMenuItem.Action.NEXT_PAGE, page0.slotAt(1).action());
        assertEquals(KitMenuItem.Action.OPEN_MENU, page0.slotAt(2).action());
        assertEquals("vip", page0.slotAt(2).item().targetMenu());
        assertEquals(KitMenuItem.Action.PAGE, page0.slotAt(3).action());
        assertEquals(KitMenuItem.Action.RUN_COMMAND, page0.slotAt(4).action());
        assertTrue(page0.slotAt(4).item().runAsPlayer());
        assertEquals(KitMenuItem.Action.RUN_COMMAND, page0.slotAt(5).action());
        assertFalse(page0.slotAt(5).item().runAsPlayer());
        assertEquals(KitMenuItem.Action.CLOSE, page0.slotAt(6).action());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, page0.slotAt(8).material(),
                "static button without permission is hidden and filler takes its slot");
        assertEquals(KitMenuItem.Action.NONE, page0.slotAt(8).action());

        // Category menu shows only its kits.
        gui.openConfiguredMenu(alice.player(), "vip", 0);
        KitGuiSession vip = view.lastSession();
        assertEquals("vip", vip.menuId());
        assertEquals(1, vip.totalPages());
        assertEquals("VIP 1/1 vip", KitsV2TestSupport.plain(vip.title()));
        assertEquals(List.of("vip", "event"), vip.visibleKitIds());
        assertEquals("VIP", KitsV2TestSupport.plain(vip.slotAt(10).name()));
        assertEquals(List.of("Available", "Click to claim"), KitsV2TestSupport.plain(vip.slotAt(10).lore()));

        // A player without the kit permission sees the configured no-permission display.
        gui.openConfiguredMenu(noVip.player(), "vip", 0);
        KitGuiSession locked = view.lastSession();
        KitGuiSession.Slot vipSlot = locked.slotAt(10);
        assertEquals(KitDisplayState.NO_PERMISSION, vipSlot.state());
        assertEquals(Material.BARRIER, vipSlot.material());
        assertEquals("Locked VIP", KitsV2TestSupport.plain(vipSlot.name()));
        assertEquals(List.of("No permission"), KitsV2TestSupport.plain(vipSlot.lore()));
        assertEquals(KitDisplayState.DEFAULT, locked.slotAt(11).state(), "event only needs the base permission");
    }

    // ---- navigation and static buttons ------------------------------------

    @Test
    void pageNavigationMenuSwitchingCommandsCloseAndPermissionFilteringRouteCorrectly() throws Exception {
        KitGuiSession page0 = openMain(alice);

        // Next page.
        gui.handleGuiClick(alice.player(), page0, 1, false);
        assertEquals(2, view.openCount());
        KitGuiSession page1 = view.lastSession();
        assertEquals(1, page1.page());
        assertEquals(2, page1.totalPages());
        assertEquals("Kits 2/2 main Alice", KitsV2TestSupport.plain(page1.title()));
        assertEquals(List.of("bonus"), page1.visibleKitIds());
        // Page 2 has filler at unused content slots.
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, page1.slotAt(11).material());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, page1.slotAt(12).material());

        // Next on the last page clamps to the last page; prev goes back.
        gui.handleGuiClick(alice.player(), page1, 1, false);
        assertEquals(1, view.lastSession().page());
        gui.handleGuiClick(alice.player(), view.lastSession(), 0, false);
        assertEquals(0, view.lastSession().page());
        gui.handleGuiClick(alice.player(), view.lastSession(), 0, false);
        assertEquals(0, view.lastSession().page(), "prev on the first page stays clamped");

        // Explicit PAGE button jumps to page index 1.
        int before = view.openCount();
        gui.handleGuiClick(alice.player(), view.lastSession(), 3, false);
        assertEquals(before + 1, view.openCount());
        assertEquals(1, view.lastSession().page());

        // OPEN_MENU switches to the VIP category menu.
        gui.handleGuiClick(alice.player(), view.lastSession(), 2, false);
        KitGuiSession vip = view.lastSession();
        assertEquals("vip", vip.menuId());
        assertEquals(List.of("vip", "event"), vip.visibleKitIds());
        // PAGE button inside VIP targets page 2 of main.
        gui.handleGuiClick(alice.player(), vip, 0, false);
        assertEquals("main", view.lastSession().menuId());
        assertEquals(1, view.lastSession().page());

        // Prev/next inside a single-page menu stay on page 0.
        gui.openConfiguredMenu(alice.player(), "vip", 0);
        gui.handleGuiClick(alice.player(), view.lastSession(), 1, false);
        assertEquals("vip", view.lastSession().menuId());
        assertEquals(0, view.lastSession().page());
        gui.handleGuiClick(alice.player(), view.lastSession(), 2, false);
        assertEquals("vip", view.lastSession().menuId());
        assertEquals(0, view.lastSession().page());

        // RUN_COMMAND player and console buttons substitute placeholders.
        KitGuiSession main = openMain(alice);
        dispatched.clear();
        playerCommands.clear();
        gui.handleGuiClick(alice.player(), main, 4, false);
        gui.handleGuiClick(alice.player(), main, 5, false);
        assertEquals(List.of("say Alice main 1/2"), playerCommands);
        assertEquals(List.of("broadcast Alice : main/1"), dispatched);

        // CLOSE closes the player's open inventory.
        int closed = alice.closedInventoryCount();
        gui.handleGuiClick(alice.player(), main, 6, false);
        assertEquals(closed + 1, alice.closedInventoryCount());

        // NONE, filler, out-of-range and unrendered slots do nothing.
        int opened = view.openCount();
        gui.handleGuiClick(alice.player(), main, 7, false);
        gui.handleGuiClick(alice.player(), main, 13, false);
        gui.handleGuiClick(alice.player(), main, 99, false);
        gui.handleGuiClick(alice.player(), main, -1, false);
        assertEquals(opened, view.openCount());
        assertTrue(alice.takeMessages().isEmpty());
    }

    // ---- kit clicks: claim, shift preview, preview button -----------------

    @Test
    void kitClicksClaimRefreshShiftPreviewAndStayReadOnlyForPreview() throws Exception {
        KitGuiSession page0 = openMain(alice);

        // Shift-click previews without claiming.
        gui.handleGuiClick(alice.player(), page0, 10, true);
        assertEquals(1, view.previews.size());
        assertEquals("starter", view.previews.get(0).kit().id());
        assertEquals("starter:STONE", ((StubItem) view.previews.get(0).items().get(0)).tag());
        assertEquals(0, alice.countTag("starter:STONE"));
        assertTrue(store.listForPlayer(alice.id()).get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(alice.takeMessages().isEmpty());
        assertEquals(1, view.openCount(), "shift preview does not refresh the menu");

        // Normal click claims and refreshes the same page.
        int opened = view.openCount();
        gui.handleGuiClick(alice.player(), page0, 10, false);
        assertEquals(List.of("You claimed kit Starter."), alice.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE"));
        assertTrue(KitsV2TestSupport.await(store.find(alice.id(), "starter")).isPresent());
        assertEquals(opened + 1, view.openCount());
        assertEquals(0, view.lastSession().page());

        // Daily claims and refreshes into the live cooldown state.
        KitGuiSession current = view.lastSession();
        gui.handleGuiClick(alice.player(), current, kitSlot(current, "daily"), false);
        assertEquals(List.of("You claimed kit Daily."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
        KitGuiSession afterDaily = view.lastSession();
        KitGuiSession.Slot cooldown = afterDaily.slotAt(kitSlot(afterDaily, "daily"));
        assertEquals(KitDisplayState.COOLDOWN, cooldown.state());
        assertEquals(Material.CLOCK, cooldown.material());
        assertEquals(3_600_000L, cooldown.cooldownRemainingMillis());
        assertEquals("Daily", KitsV2TestSupport.plain(cooldown.name()));
        assertEquals(List.of("Cooldown 1h 0m", "Wait 1h 0m"), KitsV2TestSupport.plain(cooldown.lore()));

        // Advancing the clock updates the live remaining time.
        clock.addAndGet(15 * 60_000L);
        gui.openConfiguredMenu(alice.player(), "main", 0);
        KitGuiSession.Slot later = view.lastSession().slotAt(11);
        assertEquals(KitDisplayState.COOLDOWN, later.state());
        assertEquals(2_700_000L, later.cooldownRemainingMillis());
        assertEquals(List.of("Cooldown 45m 0s", "Wait 45m 0s"), KitsV2TestSupport.plain(later.lore()));

        // Clicking the cooling kit reports the formatted remaining time and does not grant items.
        gui.handleGuiClick(alice.player(), view.lastSession(), 11, false);
        assertEquals(List.of("Kit Daily is on cooldown for another 45m 0s."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
    }

    @Test
    void explicitKitSlotsAndPreviewButtonsRouteWithoutClaimingOrBypassingPermission() throws Exception {
        gui.openConfiguredMenu(alice.player(), "explicit", 0);
        KitGuiSession explicit = view.lastSession();
        assertEquals(List.of("dropful", "vip", "daily", "starter"), explicit.visibleKitIds());
        KitGuiSession.Slot previewButton = explicit.slotAt(5);
        assertEquals(KitMenuItem.Action.PREVIEW, previewButton.action());
        assertEquals(KitDisplayState.DEFAULT, previewButton.state());
        assertEquals(KitMenuItem.Action.CLAIM, explicit.slotAt(6).action());
        assertEquals(KitMenuItem.Action.KIT, explicit.slotAt(7).action());

        int opened = view.openCount();
        gui.handleGuiClick(alice.player(), explicit, 5, false);
        assertEquals(1, view.previews.size());
        assertEquals("vip", view.previews.get(0).kit().id());
        assertEquals("vip:GOLD_INGOT", ((StubItem) view.previews.get(0).items().get(0)).tag());
        assertTrue(KitsV2TestSupport.await(store.find(alice.id(), "vip")).isEmpty());
        assertTrue(store.listForPlayer(alice.id()).get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(alice.takeMessages().isEmpty());
        assertEquals(opened, view.openCount(), "preview does not claim or refresh");

        // Shift preview through an explicit kit slot also stays read-only.
        gui.handleGuiClick(alice.player(), explicit, 7, true);
        assertEquals(2, view.previews.size());
        assertEquals("starter", view.previews.get(1).kit().id());
        assertEquals(0, alice.countTag("starter:STONE"));

        // Explicit claim-kit button claims and refreshes; normal kit button uses the kit action.
        gui.handleGuiClick(alice.player(), explicit, 6, false);
        assertEquals(List.of("You claimed kit Daily."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
        KitGuiSession afterClaim = view.lastSession();
        assertEquals("explicit", afterClaim.menuId());
        assertEquals(KitDisplayState.COOLDOWN, afterClaim.slotAt(6).state());

        gui.handleGuiClick(alice.player(), afterClaim, 7, false);
        assertEquals(List.of("You claimed kit Starter."), alice.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE"));

        // A player without the kit permission cannot claim or preview through any click.
        gui.openConfiguredMenu(noVip.player(), "explicit", 0);
        KitGuiSession locked = view.lastSession();
        assertEquals(KitDisplayState.NO_PERMISSION, locked.slotAt(5).state());
        int previewsBefore = view.previews.size();
        int opensBefore = view.openCount();
        gui.handleGuiClick(noVip.player(), locked, 5, false);
        assertEquals(List.of("You do not have permission to claim kit VIP."), noVip.takeMessages());
        gui.handleGuiClick(noVip.player(), locked, 5, true);
        assertEquals(List.of("You do not have permission to claim kit VIP."), noVip.takeMessages());
        assertEquals(previewsBefore, view.previews.size());
        assertEquals(opensBefore, view.openCount());
        assertTrue(KitsV2TestSupport.await(store.find(noVip.id(), "vip")).isEmpty());
    }

    // ---- drop-on-full through the GUI -------------------------------------

    @Test
    void guiClicksFollowPerKitDropOnFullAndDenyWhenDisabled() throws Exception {
        DropWorld world = new DropWorld();
        FakePlayer full = new FakePlayer("GuiDropper")
                .grant(KitsModule.PERMISSION_USE, "sparklee.kits.vip")
                .at(new Location(world.world, 3, 64, 5))
                .fillInventory(new StubItem("junk"));
        gui.openConfiguredMenu(full.player(), "drop", 0);
        KitGuiSession drop = view.lastSession();
        assertEquals(List.of("dropful"), drop.visibleKitIds());
        gui.handleGuiClick(full.player(), drop, 10, false);
        assertEquals(List.of("You claimed kit Dropful."), full.takeMessages());
        assertEquals(36, full.countTag("junk"));
        assertEquals(1, world.drops.size());
        assertEquals("dropful:DIAMOND", ((StubItem) world.drops.get(0)).tag());
        assertEquals(2, world.drops.get(0).getAmount());
        assertTrue(KitsV2TestSupport.await(store.find(full.id(), "dropful")).isPresent());

        DropWorld deniedWorld = new DropWorld();
        FakePlayer denied = new FakePlayer("GuiDenied")
                .grant(KitsModule.PERMISSION_USE, "sparklee.kits.vip")
                .at(new Location(deniedWorld.world, 1, 64, 1))
                .fillInventory(new StubItem("junk"));
        gui.openConfiguredMenu(denied.player(), "main", 0);
        gui.handleGuiClick(denied.player(), view.lastSession(), 10, false);
        assertEquals(List.of("Your inventory is full. Free enough space to hold the whole kit and try again."),
                denied.takeMessages());
        assertTrue(deniedWorld.drops.isEmpty());
        assertEquals(0, denied.countTag("starter:STONE"));
        assertEquals(36, denied.countTag("junk"));
        assertTrue(KitsV2TestSupport.await(store.find(denied.id(), "starter")).isEmpty());
    }
}
