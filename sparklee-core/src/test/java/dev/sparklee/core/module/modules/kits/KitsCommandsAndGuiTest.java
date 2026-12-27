package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.kits.KitMenu.Status;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsCommandsAndGuiTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.gui");
    private static final long START = 1_700_000_000_000L;
    private static final long HOUR = 3_600_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static final String CONFIG_YAML = """
            enabled: true
            kits:
              starter:
                name: "&6Starter Kit"
                icon:
                  material: CHEST
                  name: "&6Starter"
                  lore:
                    - "&7First join kit"
                items:
                  - { material: STONE_SWORD, amount: 1 }
                  - { material: APPLE, amount: 2 }
                commands:
                  - "say <player> claimed starter"
                one-time: true
                order: 1
              daily:
                name: "Daily"
                icon: DIAMOND
                items:
                  - { material: APPLE, amount: 2 }
                commands:
                  - "say <player> daily"
                cooldown-seconds: 3600
                order: 2
              vip:
                name: "VIP Kit"
                icon: GOLD_INGOT
                items:
                  - { material: DIAMOND, amount: 1 }
                permission: sparklee.kits.vip
                order: 3
            """;

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private KitStore store;
    private KitsConfig config;
    private AtomicLong clock;
    private List<String> dispatched;
    private KitsService service;
    private Messages messages;
    private RecordingView view;
    private KitsGuiController gui;
    private KitsCommands commands;
    private List<String> online;
    private FakePlayer alice;
    private FakePlayer bobUse;
    private FakePlayer bobNone;
    private FakePlayer bobVip;

    @BeforeEach
    void setUp() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Path file = features.resolve("kits.yml");
        Files.writeString(file, CONFIG_YAML);
        config = KitsConfig.loadOrCreate(file);
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle(KitsModule.ID);
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new KitStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
        clock = new AtomicLong(START);
        dispatched = Collections.synchronizedList(new ArrayList<>());
        TestScheduler scheduler = new TestScheduler();
        service = new KitsService(config, store, stubFactory(), scheduler, LOGGER, clock::get,
                command -> {
                    dispatched.add(command);
                    return true;
                });
        view = new RecordingView();
        gui = new KitsGuiController(service, messages, scheduler, LOGGER, view);
        online = new ArrayList<>(List.of("Alice", "Bob"));
        commands = new KitsCommands(service, gui, messages, scheduler, LOGGER, () -> online);
        alice = new FakePlayer("Alice")
                .grant(KitsModule.PERMISSION_USE, "sparklee.kits.starter", "sparklee.kits.daily");
        bobUse = new FakePlayer("BobUse").grant(KitsModule.PERMISSION_USE);
        bobNone = new FakePlayer("BobNone");
        bobVip = new FakePlayer("BobVip").grant(KitsModule.PERMISSION_USE, "sparklee.kits.vip");
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static KitItemFactory stubFactory() {
        return (kit, ignored) -> {
            List<ItemStack> out = new ArrayList<>();
            for (KitItem item : kit.items()) {
                out.add(new StubItem(kit.id() + ":" + item.material().name(), item.amount()));
            }
            return out;
        };
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static List<String> plain(List<Component> components) {
        return components.stream().map(KitsCommandsAndGuiTest::plain).toList();
    }

    private static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                return false;
            }

            @Override
            public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
                return List.of();
            }
        };
    }

    private boolean run(CommandSender sender, String name, String... args) {
        return commands.onCommand(sender, command(name), name, args);
    }

    private List<String> complete(CommandSender sender, String name, String... args) {
        return commands.onTabComplete(sender, command(name), name, args);
    }

    private FakePlayer.Sender adminConsole() {
        return new FakePlayer.Sender("Console").grant(KitsModule.PERMISSION_ADMIN);
    }

    // ---- pure menu model --------------------------------------------------

    @Test
    void kitMenuFiltersByPermissionSortsAndLabelsStates() {
        KitMenu empty = KitMenu.build(config, alice.player(), List.of(), START);
        assertEquals(2, empty.entries().size());
        assertEquals(List.of("starter", "daily"),
                empty.entries().stream().map(entry -> entry.kit().id()).toList());
        assertEquals(KitsConfig.MAX_KITS, empty.size());
        assertEquals(0, empty.entryAt(0).slot());
        assertEquals(Status.AVAILABLE, empty.entryAt(0).status());
        assertEquals(0, empty.entryAt(0).cooldownRemainingMillis());
        assertEquals(1, empty.entryAt(1).slot());
        assertNull(empty.entryAt(2), "locked VIP kit is left out");
        assertNull(empty.entryAt(-1));
        assertNull(empty.entryAt(53));

        KitClaim aliceStarter = new KitClaim(alice.id(), "Alice", "starter", START);
        KitClaim aliceDaily = new KitClaim(alice.id(), "Alice", "daily", START - 3_000_000L);
        KitClaim bobDaily = new KitClaim(bobUse.id(), "BobUse", "daily", START);
        KitMenu withStates = KitMenu.build(config, alice.player(),
                List.of(aliceStarter, aliceDaily, bobDaily), START);
        assertEquals(Status.CLAIMED, withStates.entryAt(0).status());
        assertEquals(0, withStates.entryAt(0).cooldownRemainingMillis());
        assertEquals(Status.COOLDOWN, withStates.entryAt(1).status());
        assertEquals(600_000L, withStates.entryAt(1).cooldownRemainingMillis());

        KitMenu expired = KitMenu.build(config, alice.player(),
                List.of(new KitClaim(alice.id(), "Alice", "daily", START - HOUR)), START);
        assertEquals(Status.AVAILABLE, expired.entryAt(1).status());
        assertEquals(0, expired.entryAt(1).cooldownRemainingMillis());

        // Another player's claim row never affects this viewer.
        KitMenu onlyBob = KitMenu.build(config, alice.player(), List.of(bobDaily), START);
        assertEquals(Status.AVAILABLE, onlyBob.entryAt(1).status());

        assertTrue(KitMenu.build(config, bobUse.player(), List.of(), START).entries().isEmpty(),
                "base use permission alone sees no kit that has its own permission node");
        assertTrue(KitMenu.build(config,
                new FakePlayer("StarterOnly").grant("sparklee.kits.starter").player(), List.of(), START)
                .entries().isEmpty(), "missing base permission hides every kit");

        KitMenu vipMenu = KitMenu.build(config, bobVip.player(), List.of(), START);
        assertEquals(List.of("vip"), vipMenu.entries().stream().map(entry -> entry.kit().id()).toList());
        assertEquals(2, vipMenu.entryAt(2).slot());

        KitDefinition starter = config.kits().get("starter");
        KitDefinition daily = config.kits().get("daily");
        assertEquals(0, KitMenu.remainingMillis(starter, START, START), "one-time kits never report cooldown");
        assertEquals(3_600_000L, KitMenu.remainingMillis(daily, START, START));
        assertEquals(0, KitMenu.remainingMillis(daily, START, START + HOUR));
        assertEquals(0, KitMenu.remainingMillis(config.kits().get("starter"), START, START));
    }

    @Test
    void kitMenuIconsRenderCustomLoreAndAvailabilityLines() {
        KitDefinition starter = config.kits().get("starter");
        KitDefinition daily = config.kits().get("daily");
        KitMenu.Entry availableStarter = new KitMenu.Entry(starter, 0, Status.AVAILABLE, 0);
        assertEquals("Starter", plain(KitMenuIcons.displayName(messages, alice.player(), availableStarter)));
        assertEquals(List.of("First join kit", "Available", "Click to claim"),
                plain(KitMenuIcons.lore(messages, alice.player(), availableStarter)));

        KitMenu.Entry availableDaily = new KitMenu.Entry(daily, 1, Status.AVAILABLE, 0);
        assertEquals("Daily", plain(KitMenuIcons.displayName(messages, alice.player(), availableDaily)),
                "kit name is used when the icon has no custom name");
        assertEquals(List.of("Available", "Click to claim"),
                plain(KitMenuIcons.lore(messages, alice.player(), availableDaily)));

        KitMenu.Entry cooling = new KitMenu.Entry(daily, 1, Status.COOLDOWN, 90_000);
        assertEquals(List.of("Cooldown: 1m 30s"),
                plain(KitMenuIcons.lore(messages, alice.player(), cooling)));

        KitMenu.Entry claimed = new KitMenu.Entry(starter, 0, Status.CLAIMED, 0);
        assertEquals(List.of("First join kit", "Already claimed"),
                plain(KitMenuIcons.lore(messages, alice.player(), claimed)));

        assertEquals("0s", KitsTime.formatRemaining(0));
        assertEquals("1s", KitsTime.formatRemaining(1));
        assertEquals("1s", KitsTime.formatRemaining(999));
        assertEquals("59m 59s", KitsTime.formatRemaining(3_599_000L));
        assertEquals("1h 0m", KitsTime.formatRemaining(HOUR));
        assertEquals("1d 1h", KitsTime.formatRemaining(90_000_000L));
    }

    // ---- GUI controller ---------------------------------------------------

    @Test
    void openMenuOpensChestWithVisibleKitsAndHandlesEmptyOrNoPermission() {
        gui.openMenu(alice.player());
        assertEquals(1, view.opened.size());
        assertEquals(alice.player(), view.last().player());
        assertEquals(List.of("starter", "daily"),
                view.last().menu().entries().stream().map(entry -> entry.kit().id()).toList());
        assertTrue(alice.takeMessages().isEmpty());

        gui.openMenu(bobUse.player());
        assertEquals(List.of("No kits are available to you."), bobUse.takeMessages());
        assertEquals(1, view.opened.size());

        gui.openMenu(bobNone.player());
        assertEquals(List.of("You do not have permission to use kits."), bobNone.takeMessages());
        assertEquals(1, view.opened.size());
    }

    @Test
    void clicksClaimRefreshAndReportEveryOutcome() throws Exception {
        gui.openMenu(alice.player());
        KitMenu first = view.last().menu();
        assertEquals(Status.AVAILABLE, first.entryAt(0).status());

        gui.handleClick(alice.player(), first, 0);
        assertEquals(List.of("You claimed kit Starter Kit."), alice.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE_SWORD"));
        assertEquals(2, alice.countTag("starter:APPLE"));
        assertEquals(List.of("say Alice claimed starter"), dispatched);
        assertEquals(2, view.opened.size());
        KitMenu second = view.last().menu();
        assertEquals(Status.CLAIMED, second.entryAt(0).status());
        assertEquals(Status.AVAILABLE, second.entryAt(1).status());

        gui.handleClick(alice.player(), second, 0);
        assertEquals(List.of("You have already claimed kit Starter Kit."), alice.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE_SWORD"));
        assertEquals(3, view.opened.size());

        gui.handleClick(alice.player(), view.last().menu(), 1);
        assertEquals(List.of("You claimed kit Daily."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
        assertEquals(List.of("say Alice claimed starter", "say Alice daily"), dispatched);
        KitMenu third = view.last().menu();
        assertEquals(Status.COOLDOWN, third.entryAt(1).status());
        assertEquals(HOUR, third.entryAt(1).cooldownRemainingMillis());

        int openedBefore = view.opened.size();
        gui.handleClick(alice.player(), third, 1);
        assertEquals(List.of("Kit Daily is on cooldown for another 1h 0m."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
        assertEquals(openedBefore + 1, view.opened.size());

        int openedAfter = view.opened.size();
        gui.handleClick(alice.player(), view.last().menu(), 2);
        gui.handleClick(alice.player(), view.last().menu(), 99);
        gui.handleClick(alice.player(), view.last().menu(), -1);
        assertTrue(alice.takeMessages().isEmpty());
        assertEquals(openedAfter, view.opened.size());
        assertTrue(await(store.find(bobVip.id(), "vip")).isEmpty());

        // A menu built for a VIP player cannot be used by a player without that permission.
        gui.openMenu(bobVip.player());
        KitMenu vipMenu = view.last().menu();
        assertEquals(Status.AVAILABLE, vipMenu.entryAt(2).status());
        int opened = view.opened.size();
        gui.handleClick(bobUse.player(), vipMenu, 2);
        assertEquals(List.of("You do not have permission to claim kit VIP Kit."), bobUse.takeMessages());
        assertEquals(0, bobUse.countTag("vip:DIAMOND"));
        assertEquals(opened, view.opened.size());
    }

    @Test
    void guiReportsDatabaseErrorsWithoutOpeningOrGranting() throws Exception {
        database.close();

        gui.openMenu(alice.player());
        assertEquals(List.of("Something went wrong with kits. Please try again in a moment."),
                alice.takeMessages());
        assertTrue(view.opened.isEmpty());

        KitMenu menu = KitMenu.build(config, alice.player(), List.of(), START);
        gui.handleClick(alice.player(), menu, 0);
        assertEquals(List.of("Something went wrong with kits. Please try again in a moment."),
                alice.takeMessages());
        assertTrue(view.opened.isEmpty());
        assertEquals(0, alice.countTag("starter:STONE_SWORD"));
        assertTrue(dispatched.isEmpty());
    }

    // ---- /kits and /kit commands -----------------------------------------

    @Test
    void kitsCommandGuardsPermissionsAndOpensMenu() {
        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        assertTrue(run(console.sender(), "kits"));
        assertEquals(List.of("Only players can use kit commands."), console.takeMessages());

        assertTrue(run(bobNone.player(), "kits"));
        assertEquals(List.of("You do not have permission to use kits."), bobNone.takeMessages());
        assertTrue(view.opened.isEmpty());

        assertTrue(run(bobUse.player(), "kits"));
        assertEquals(List.of("No kits are available to you."), bobUse.takeMessages());
        assertTrue(view.opened.isEmpty());

        assertTrue(run(alice.player(), "kits", "extra"));
        assertEquals(List.of("Usage: /kits"), alice.takeMessages());
        assertTrue(view.opened.isEmpty());

        assertTrue(run(alice.player(), "kits"));
        assertEquals(1, view.opened.size());
        assertEquals(alice.player(), view.last().player());

        assertFalse(run(alice.player(), "unknown"));
    }

    @Test
    void kitCommandClaimsDirectlyAndReportsEveryOutcome() throws Exception {
        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        assertTrue(run(console.sender(), "kit", "starter"));
        assertEquals(List.of("Only players can use kit commands."), console.takeMessages());

        assertTrue(run(alice.player(), "kit"));
        assertEquals(1, view.opened.size(), "bare /kit opens the kit menu");
        assertTrue(alice.takeMessages().isEmpty());

        assertTrue(run(alice.player(), "kit", "starter", "extra"));
        assertEquals(List.of("Usage: /kit <kit> | /kit claim <kit> | /kit list | /kit help"),
                alice.takeMessages());

        assertTrue(run(alice.player(), "kit", "missing"));
        assertEquals(List.of("There is no kit named missing."), alice.takeMessages());

        assertTrue(run(bobNone.player(), "kit", "starter"));
        assertEquals(List.of("You do not have permission to use kits."), bobNone.takeMessages());

        assertTrue(run(bobUse.player(), "kit", "starter"));
        assertEquals(List.of("You do not have permission to claim kit Starter Kit."),
                bobUse.takeMessages());
        assertEquals(0, bobUse.countTag("starter:STONE_SWORD"));
        assertTrue(await(store.find(bobUse.id(), "starter")).isEmpty());

        assertTrue(run(bobUse.player(), "kit", "vip"));
        assertEquals(List.of("You do not have permission to claim kit VIP Kit."),
                bobUse.takeMessages());

        assertTrue(run(alice.player(), "kit", "starter"));
        assertEquals(List.of("You claimed kit Starter Kit."), alice.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE_SWORD"));
        assertEquals(2, alice.countTag("starter:APPLE"));
        assertEquals(List.of("say Alice claimed starter"), dispatched);
        assertTrue(await(store.find(alice.id(), "starter")).isPresent());

        assertTrue(run(alice.player(), "kit", "starter"));
        assertEquals(List.of("You have already claimed kit Starter Kit."), alice.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE_SWORD"));

        assertTrue(run(alice.player(), "kit", "daily"));
        assertEquals(List.of("You claimed kit Daily."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
        assertEquals(List.of("say Alice claimed starter", "say Alice daily"), dispatched);

        assertTrue(run(alice.player(), "kit", " DAILY "));
        assertEquals(List.of("Kit Daily is on cooldown for another 1h 0m."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
    }

    @Test
    void kitListCommandShowsVisibleKitsAndStates() throws Exception {
        FakePlayer.Sender console = new FakePlayer.Sender("Console");
        assertTrue(run(console.sender(), "kit", "list"));
        assertEquals(List.of("Only players can use kit commands."), console.takeMessages());

        assertTrue(run(alice.player(), "kit", "list"));
        assertEquals(List.of("Kits (2):", "Starter Kit (starter) - available", "Daily (daily) - available"),
                alice.takeMessages());

        assertTrue(run(alice.player(), "kit", "list", "extra"));
        assertEquals(List.of("Usage: /kit <kit> | /kit claim <kit> | /kit list | /kit help"),
                alice.takeMessages());

        assertTrue(run(alice.player(), "kit", "starter"));
        alice.takeMessages();
        assertTrue(run(alice.player(), "kit", "list"));
        assertEquals(List.of("Kits (2):", "Starter Kit (starter) - already claimed",
                "Daily (daily) - available"), alice.takeMessages());

        assertTrue(run(alice.player(), "kit", "daily"));
        alice.takeMessages();
        assertTrue(run(alice.player(), "kit", "list"));
        assertEquals(List.of("Kits (2):", "Starter Kit (starter) - already claimed",
                "Daily (daily) - cooldown 1h 0m"), alice.takeMessages());

        clock.addAndGet(HOUR);
        assertTrue(run(alice.player(), "kit", "list"));
        assertEquals(List.of("Kits (2):", "Starter Kit (starter) - already claimed",
                "Daily (daily) - available"), alice.takeMessages());

        assertTrue(run(bobUse.player(), "kit", "list"));
        assertEquals(List.of("No kits are available to you."), bobUse.takeMessages());

        assertTrue(run(bobNone.player(), "kit", "list"));
        assertEquals(List.of("You do not have permission to use kits."), bobNone.takeMessages());
    }

    @Test
    void resetRequiresAdminAndClearsClaimsByNameOrUuid() throws Exception {
        assertTrue(run(alice.player(), "kit", "starter"));
        alice.takeMessages();
        assertTrue(await(store.find(alice.id(), "starter")).isPresent());

        assertTrue(run(alice.player(), "kit", "reset", "Alice", "starter"));
        assertEquals(List.of("You do not have permission to reset kit claims."), alice.takeMessages());
        assertTrue(await(store.find(alice.id(), "starter")).isPresent());

        FakePlayer.Sender plainConsole = new FakePlayer.Sender("Console");
        assertTrue(run(plainConsole.sender(), "kit", "reset", "Alice", "starter"));
        assertEquals(List.of("You do not have permission to reset kit claims."), plainConsole.takeMessages());
        assertTrue(await(store.find(alice.id(), "starter")).isPresent());

        FakePlayer.Sender admin = adminConsole();
        assertTrue(run(admin.sender(), "kit", "reset", "Alice"));
        assertEquals(List.of("Usage: /kit reset <player> <kit>"), admin.takeMessages());
        assertTrue(run(admin.sender(), "kit", "reset", "Alice", "starter", "extra"));
        assertEquals(List.of("Usage: /kit reset <player> <kit>"), admin.takeMessages());
        assertTrue(run(admin.sender(), "kit", "reset", "Alice", "missing"));
        assertEquals(List.of("There is no kit with id missing."), admin.takeMessages());

        assertTrue(run(admin.sender(), "kit", "reset", "Alice", "starter"));
        assertEquals(List.of("Reset kit starter for Alice (1 stored claim(s) removed)."),
                admin.takeMessages());
        assertTrue(await(store.find(alice.id(), "starter")).isEmpty());

        // A player whose inventory is full gets a clean denial and no one-time state is consumed.
        alice.fillInventory(new StubItem("junk"));
        assertTrue(run(alice.player(), "kit", "starter"));
        assertEquals(List.of(
                "Your inventory is full. Free enough space to hold the whole kit and try again."),
                alice.takeMessages());
        assertTrue(await(store.find(alice.id(), "starter")).isEmpty());
        alice.clearInventory();

        assertTrue(run(alice.player(), "kit", "starter"));
        assertEquals(List.of("You claimed kit Starter Kit."), alice.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE_SWORD"));

        assertTrue(run(admin.sender(), "kit", "reset", "Alice", "starter"));
        assertEquals(List.of("Reset kit starter for Alice (1 stored claim(s) removed)."),
                admin.takeMessages());
        assertTrue(run(admin.sender(), "kit", "reset", "Alice", "starter"));
        assertEquals(List.of("Kit starter has no stored claim for Alice."), admin.takeMessages());

        assertTrue(run(alice.player(), "kit", "daily"));
        alice.takeMessages();
        assertTrue(run(admin.sender(), "kit", "reset", alice.id().toString(), "daily"));
        assertEquals(List.of("Reset kit daily for " + alice.id() + " (1 stored claim(s) removed)."),
                admin.takeMessages());
        assertTrue(await(store.find(alice.id(), "daily")).isEmpty());

        assertTrue(run(alice.player(), "kit", "daily"));
        alice.takeMessages();
        FakePlayer adminPlayer = new FakePlayer("Admin").grant(KitsModule.PERMISSION_ADMIN);
        assertTrue(run(adminPlayer.player(), "kit", "reset", "alice", "daily"));
        assertEquals(List.of("Reset kit daily for alice (1 stored claim(s) removed)."),
                adminPlayer.takeMessages());
        assertTrue(await(store.find(alice.id(), "daily")).isEmpty());
    }

    @Test
    void resetViaPlayerAdminRunsOnEntityThreadAndReportsFailureCleanly() throws Exception {
        FakePlayer.Sender admin = adminConsole();
        FakePlayer adminPlayer = new FakePlayer("Admin").grant(KitsModule.PERMISSION_ADMIN);
        assertTrue(run(alice.player(), "kit", "starter"));
        alice.takeMessages();

        // A failing database reports a clean error without pretending the reset worked.
        database.close();
        assertTrue(run(adminPlayer.player(), "kit", "reset", "Alice", "starter"));
        assertEquals(List.of("Something went wrong with kits. Please try again in a moment."),
                adminPlayer.takeMessages());
        assertTrue(run(admin.sender(), "kit", "reset", "Alice", "starter"));
        assertEquals(List.of("Something went wrong with kits. Please try again in a moment."),
                admin.takeMessages());
    }

    // ---- tab completion ---------------------------------------------------

    @Test
    void tabCompletionIncludesLockedKitIdsAndAdminSubcommands() {
        FakePlayer.Sender admin = adminConsole();

        assertEquals(List.of("help", "list", "claim", "preview", "create", "edit", "give", "delete",
                        "reset", "reload", "starter", "daily", "vip"),
                complete(admin.sender(), "kit", ""));
        assertEquals(List.of("reset", "reload"), complete(admin.sender(), "kit", "r"));
        assertEquals(List.of("starter"), complete(admin.sender(), "kit", "s"));
        assertEquals(List.of("starter"), complete(admin.sender(), "kit", "ST"));

        assertEquals(List.of("help", "list", "claim", "preview", "starter", "daily", "vip"),
                complete(alice.player(), "kit", ""), "locked VIP kit id is still suggested");
        assertEquals(List.of("list"), complete(alice.player(), "kit", "l"));

        assertEquals(List.of("Alice", "Bob"), complete(admin.sender(), "kit", "reset", ""));
        assertEquals(List.of("Alice"), complete(admin.sender(), "kit", "reset", "a"));
        assertEquals(List.of(), complete(alice.player(), "kit", "reset", ""));

        assertEquals(List.of("starter", "daily", "vip"),
                complete(admin.sender(), "kit", "reset", "Alice", ""));
        assertEquals(List.of("vip"), complete(admin.sender(), "kit", "reset", "Alice", "v"));
        assertEquals(List.of(), complete(alice.player(), "kit", "reset", "Alice", ""));

        assertEquals(List.of(), complete(admin.sender(), "kit", "starter", ""));
        assertEquals(List.of(), complete(admin.sender(), "kit", "starter", "x", "y"));
        assertEquals(List.of(), complete(admin.sender(), "kits", ""));
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private static final class RecordingView implements KitMenuView {

        record Opened(Player player, KitMenu menu) {
        }

        final List<Opened> opened = new ArrayList<>();

        @Override
        public void open(Player player, KitMenu menu) {
            opened.add(new Opened(player, menu));
        }

        Opened last() {
            return opened.get(opened.size() - 1);
        }
    }
}
