package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.module.modules.economy.MoneyProvider;
import dev.sparklee.core.module.modules.kits.KitsService.ClaimOutcome;
import dev.sparklee.core.module.modules.kits.KitsService.ClaimResult;
import dev.sparklee.core.module.modules.kits.KitsService.PreviewResult;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsV2ServiceTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.v2service");
    private static final long START = 1_700_000_000_000L;
    private static final long MINUTE = 60_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static final String CONFIG_YAML = """
            enabled: true
            settings:
              short-commands: true
              first-join-kit: "first"
              drop-on-full: false
            defaults:
              cooldown-seconds: 0
              one-time: false
              permission: "sparklee.kits.<kit>"
              auto-armor: false
              auto-offhand: false
              drop-on-full: false
              price: 0
            kits:
              first:
                name: "&aFirst"
                icon: CHEST
                permission: ""
                one-time: true
                items:
                  - { material: STONE, amount: 1 }
              repeat:
                name: "Repeat"
                icon: DIAMOND
                permission: ""
                cooldown-seconds: 3600
                items:
                  - { material: APPLE, amount: 2 }
              once:
                name: "Once"
                icon: CHEST
                permission: ""
                one-time: true
                items:
                  - { material: EMERALD, amount: 1 }
                actions:
                  error:
                    - { type: console, command: "once-error <player> <kit>" }
                    - { type: message, text: "&c[once] <player> <kit>" }
              level:
                name: "Level"
                icon: EXPERIENCE_BOTTLE
                permission: ""
                requirements:
                  - "%player_level% >= 10"
                items:
                  - { material: DIRT, amount: 1 }
              levelcustom:
                name: "LevelCustom"
                icon: EXPERIENCE_BOTTLE
                permission: ""
                requirements:
                  - expression: "%player_level% >= 10"
                    message: "&cNeed level %player_level%"
                items:
                  - { material: DIRT, amount: 1 }
              unresolved:
                name: "Unresolved"
                icon: EXPERIENCE_BOTTLE
                permission: ""
                requirements:
                  - "%missing_placeholder% == anything"
                items:
                  - { material: DIRT, amount: 1 }
              onetime_req:
                name: "OneTimeReq"
                icon: BOOK
                permission: ""
                one-time-requirements:
                  - "%player_level% >= 10"
                items:
                  - { material: DIRT, amount: 1 }
              priced:
                name: "Priced"
                icon: GOLD_INGOT
                permission: ""
                price: 100
                items:
                  - { material: GOLD_INGOT, amount: 1 }
              actioned:
                name: "Actioned"
                icon: BLAZE_POWDER
                permission: ""
                cooldown-seconds: 60
                commands: ["legacy <player> <kit> <kit_id>"]
                actions:
                  claim:
                    - { type: console, command: "console-claim <player> <kit>" }
                    - { type: player, command: "player-claim <player> <kit>" }
                    - { type: message, text: "&aClaimed <kit>, <player>!" }
                    - { type: sound, sound: "ENTITY_PLAYER_LEVELUP", volume: 0.5, pitch: 1.5 }
                    - { type: title, title: "&6<kit>", subtitle: "&7<player>" }
                    - { type: actionbar, text: "&e<kit> ready" }
                  error:
                    - { type: console, command: "console-error <player> <kit>" }
                    - { type: message, text: "&cError for <player> on <kit>" }
                    - { type: sound, sound: "ENTITY_VILLAGER_NO" }
                items:
                  - { material: BLAZE_ROD, amount: 1 }
              locked:
                name: "Locked"
                icon: BARRIER
                permission: "sparklee.kits.locked"
                items:
                  - { material: BEDROCK, amount: 1 }
                actions:
                  error:
                    - { type: message, text: "&cLocked error for <player>" }
              armor:
                name: "Armor"
                icon: DIAMOND_CHESTPLATE
                permission: ""
                auto-armor: true
                auto-offhand: true
                items:
                  - { material: DIAMOND_BOOTS, amount: 1 }
                  - { material: DIAMOND_LEGGINGS, amount: 1 }
                  - { material: DIAMOND_CHESTPLATE, amount: 1 }
                  - { material: DIAMOND_HELMET, amount: 1 }
                  - { material: SHIELD, amount: 1, offhand: true }
              armor_elytra_first:
                name: "ElytraFirst"
                icon: ELYTRA
                permission: ""
                auto-armor: true
                items:
                  - { material: ELYTRA, amount: 1 }
                  - { material: DIAMOND_CHESTPLATE, amount: 1 }
                  - { material: DIAMOND_HELMET, amount: 1 }
              armor_chest_first:
                name: "ChestFirst"
                icon: DIAMOND_CHESTPLATE
                permission: ""
                auto-armor: true
                items:
                  - { material: DIAMOND_CHESTPLATE, amount: 1 }
                  - { material: ELYTRA, amount: 1 }
              manual_armor:
                name: "ManualArmor"
                icon: DIAMOND_HELMET
                permission: ""
                items:
                  - { material: DIAMOND_HELMET, amount: 1 }
              dropful:
                name: "Dropful"
                icon: DIAMOND
                permission: ""
                drop-on-full: true
                items:
                  - { material: DIAMOND, amount: 2 }
              styled:
                name: "&6Styled"
                icon: CHEST
                cooldown-seconds: 3600
                items:
                  - { material: STONE, amount: 1 }
                display:
                  default:
                    material: CHEST
                    name: "&6<kit>"
                    lore:
                      - "&7For <player>"
                      - "&aLevel %player_level%"
                      - "<gradient:#ff0000:#00ff00><bold>Gradient</bold></gradient>"
                      - "<red>Red</red>"
                      - "&#00ff00Hex"
                    status: "&aAvailable"
                  no-permission: { material: BARRIER, name: "&cLocked", status: "&cNo permission" }
                  cooldown: { material: CLOCK, name: "&e<kit>", lore: ["&7Wait <time>"], status: "&cCooldown: <time>" }
                  one-time-claimed: { material: HOPPER, name: "&8Claimed", status: "&8Already claimed" }
                  one-time-requirements: { material: BARRIER, name: "&cNeeds", lore: ["&7Level %player_level%"], status: "&cRequirements" }
            """;

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private KitStore store;
    private KitsConfig config;
    private AtomicLong clock;
    private List<String> dispatched;
    private List<String> playerCommands;
    private TextService text;
    private Messages messages;
    private EconomyService economy;
    private FakeBank bank;
    private Map<UUID, Integer> levels;
    private TestScheduler scheduler;
    private KitsService service;
    private FakePlayer player;

    @BeforeEach
    void setUp() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Path file = features.resolve("kits.yml");
        Files.writeString(file, CONFIG_YAML);
        config = KitsConfig.loadOrCreate(file);
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new KitStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
        clock = new AtomicLong(START);
        dispatched = Collections.synchronizedList(new ArrayList<>());
        playerCommands = Collections.synchronizedList(new ArrayList<>());
        levels = new HashMap<>();
        text = new TextService(dataFolder, LOGGER, "en", (who, template) ->
                template.replace("%player_level%", String.valueOf(levels.getOrDefault(who.getUniqueId(), 0)))
                        .replace("%player_name%", who.getName() == null ? "" : who.getName()));
        text.load();
        messages = text.bundle(KitsModule.ID);
        economy = new EconomyService();
        bank = new FakeBank();
        economy.publish(bank);
        scheduler = new TestScheduler();
        service = newService(scheduler, config, store, stubFactory(), economy, text, messages);
        player = grant("Alice", "sparklee.kits.locked", "sparklee.kits.styled");
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.close();
        }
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

    private FakePlayer grant(String name, String... extraPermissions) {
        FakePlayer created = new FakePlayer(name).grant(KitsModule.PERMISSION_USE);
        for (String permission : extraPermissions) {
            created.grant(permission);
        }
        return created;
    }

    private KitsService newService(
            SparkleeScheduler entityScheduler,
            KitsConfig cfg,
            KitStore kitStore,
            KitItemFactory factory,
            EconomyService econ,
            TextService textService,
            Messages bundle) {
        return new KitsService(cfg, kitStore, factory, entityScheduler, LOGGER, clock::get, command -> {
            dispatched.add(command);
            return true;
        }, new KitsService.Extras(textService, econ, bundle, (who, command) -> {
            playerCommands.add(command);
            return true;
        }));
    }

    private ClaimResult claim(KitsService svc, FakePlayer who, String kit) throws Exception {
        return svc.claim(who.player(), kit).get(5, TimeUnit.SECONDS);
    }

    private ClaimResult claim(FakePlayer who, String kit) throws Exception {
        return claim(service, who, kit);
    }

    private List<String> plainMessages(FakePlayer who) {
        List<String> taken = who.takeMessages();
        return taken;
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static List<String> plain(List<Component> components) {
        return components.stream().map(KitsV2ServiceTest::plain).toList();
    }

    private void reopenDatabase() throws Exception {
        database.close();
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new KitStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
    }

    // ---- requirements -----------------------------------------------------

    @Test
    void placeholderRequirementsGateClaimsWithClearNumericAndTextComparisons() throws Exception {
        levels.put(player.id(), 5);
        ClaimResult denied = claim(player, "level");
        assertEquals(ClaimOutcome.REQUIREMENT, denied.outcome());
        assertEquals("%player_level% >= 10", denied.detail());
        assertFalse(denied.customMessage());
        assertEquals(0, player.countTag("level:DIRT"));
        assertTrue(await(store.find(player.id(), "level")).isEmpty());
        KitsReplies.sendClaim(messages, player.player(), denied);
        assertEquals(List.of("You do not meet the requirements for kit Level: %player_level% >= 10"),
                plainMessages(player));

        levels.put(player.id(), 10);
        assertEquals(ClaimOutcome.CLAIMED, claim(player, "level").outcome());
        assertEquals(1, player.countTag("level:DIRT"));

        levels.put(player.id(), 9);
        ClaimResult again = claim(player, "level");
        assertEquals(ClaimOutcome.REQUIREMENT, again.outcome(),
                "a ordinary requirement is checked on every claim");
        assertTrue(await(store.find(player.id(), "level")).isPresent());

        levels.put(player.id(), 10);
        assertEquals(ClaimOutcome.CLAIMED, claim(player, "level").outcome());
        assertEquals(2, player.countTag("level:DIRT"));

        // Unresolved placeholders never pass.
        ClaimResult unresolved = claim(player, "unresolved");
        assertEquals(ClaimOutcome.REQUIREMENT, unresolved.outcome());
        assertEquals("%missing_placeholder% == anything", unresolved.detail());
        assertEquals(0, player.countTag("unresolved:DIRT"));

        // Configured deny messages support placeholders and formatting.
        levels.put(player.id(), 3);
        ClaimResult custom = claim(player, "levelcustom");
        assertEquals(ClaimOutcome.REQUIREMENT, custom.outcome());
        assertEquals("&cNeed level %player_level%", custom.detail());
        assertTrue(custom.customMessage());
        KitsReplies.sendClaim(messages, player.player(), custom);
        assertEquals(List.of("Need level 3"), plainMessages(player));
        assertTrue(await(store.find(player.id(), "levelcustom")).isEmpty());

        // Direct comparison semantics: numbers numerically, text case-insensitively.
        assertTrue(KitRequirements.passes(
                new KitRequirement("%x%", ">=", "10", false, null, null), "10"));
        assertTrue(KitRequirements.passes(
                new KitRequirement("%x%", "<", "10", false, null, null), "9.5"));
        assertFalse(KitRequirements.passes(
                new KitRequirement("%x%", ">=", "10", false, null, null), "9"));
        assertTrue(KitRequirements.passes(
                new KitRequirement("%x%", "==", "Alice", false, null, null), "alice"));
        assertTrue(KitRequirements.passes(
                new KitRequirement("%x%", "!=", "Alice", false, null, null), "Bob"));
        assertFalse(KitRequirements.passes(
                new KitRequirement("%x%", ">", "Alice", false, null, null), "Bob"));
    }

    @Test
    void oneTimeRequirementsAreHeldOnlyUntilTheFirstClaim() throws Exception {
        levels.put(player.id(), 5);
        ClaimResult before = claim(player, "onetime_req");
        assertEquals(ClaimOutcome.REQUIREMENT, before.outcome());
        assertEquals("%player_level% >= 10", before.detail());
        assertTrue(await(store.find(player.id(), "onetime_req")).isEmpty());
        assertEquals(0, player.countTag("onetime_req:DIRT"));

        levels.put(player.id(), 10);
        assertEquals(ClaimOutcome.CLAIMED, claim(player, "onetime_req").outcome());
        assertTrue(await(store.find(player.id(), "onetime_req")).isPresent());
        assertEquals(1, player.countTag("onetime_req:DIRT"));

        levels.put(player.id(), 0);
        ClaimResult after = claim(player, "onetime_req");
        assertEquals(ClaimOutcome.CLAIMED, after.outcome(),
                "once a claim row exists the one-time requirement is skipped");
        assertEquals(2, player.countTag("onetime_req:DIRT"));
        assertEquals(START, await(store.find(player.id(), "onetime_req")).orElseThrow().claimedAt());
    }

    // ---- persistence ------------------------------------------------------

    @Test
    void cooldownAndFirstJoinMarkerPersistAcrossRealSQLiteRestart() throws Exception {
        assertEquals(ClaimOutcome.CLAIMED, claim(player, "repeat").outcome());
        assertEquals(2, player.countTag("repeat:APPLE"));
        FakePlayer joined = new FakePlayer("Persisted").playedBefore(false);
        assertEquals(ClaimOutcome.CLAIMED, service.deliverFirstJoin(joined.player(), "first")
                .get(5, TimeUnit.SECONDS).outcome());
        assertEquals(1, joined.countTag("first:STONE"));

        clock.addAndGet(50 * MINUTE);
        ClaimResult cooling = claim(player, "repeat");
        assertEquals(ClaimOutcome.COOLDOWN, cooling.outcome());
        assertEquals(600_000L, cooling.cooldownRemainingMillis());
        KitsReplies.sendClaim(messages, player.player(), cooling);
        assertEquals(List.of("Kit Repeat is on cooldown for another 10m 0s."),
                plainMessages(player));
        assertEquals(2, player.countTag("repeat:APPLE"));

        reopenDatabase();
        KitsService restarted = newService(scheduler, config, store, stubFactory(), economy, text, messages);
        ClaimResult afterRestart = claim(restarted, player, "repeat");
        assertEquals(ClaimOutcome.COOLDOWN, afterRestart.outcome());
        assertEquals(600_000L, afterRestart.cooldownRemainingMillis());
        assertEquals(2, player.countTag("repeat:APPLE"));

        ClaimResult firstJoinAgain = restarted.deliverFirstJoin(joined.player(), "first")
                .get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.SKIPPED, firstJoinAgain.outcome(),
                "the persisted first-join marker prevents a second grant after restart");
        assertEquals(1, joined.countTag("first:STONE"));
        assertTrue(await(store.hasFirstJoin(joined.id())));

        clock.addAndGet(10 * MINUTE);
        assertEquals(ClaimOutcome.CLAIMED, claim(restarted, player, "repeat").outcome());
        assertEquals(4, player.countTag("repeat:APPLE"));
        assertEquals(START + 60 * MINUTE, await(store.find(player.id(), "repeat")).orElseThrow().claimedAt());
    }

    // ---- one-time and error actions --------------------------------------

    @Test
    void oneTimeAndPermissionDenialsRunConfiguredErrorActions() throws Exception {
        assertEquals(ClaimOutcome.CLAIMED, claim(player, "once").outcome());
        player.takeMessages();

        dispatched.clear();
        ClaimResult second = claim(player, "once");
        assertEquals(ClaimOutcome.ONE_TIME_CLAIMED, second.outcome());
        assertEquals(List.of("once-error Alice Once"), dispatched,
                "error actions run once when a claim fails");
        assertEquals(1, player.countTag("once:EMERALD"));
        KitsReplies.sendClaim(messages, player.player(), second);
        List<String> onceMessages = plainMessages(player);
        assertTrue(onceMessages.contains("[once] Alice Once"), onceMessages.toString());
        assertTrue(onceMessages.contains("You have already claimed kit Once."), onceMessages.toString());

        FakePlayer nobody = new FakePlayer("Nobody");
        ClaimResult locked = claim(nobody, "locked");
        assertEquals(ClaimOutcome.NO_PERMISSION, locked.outcome());
        assertEquals(List.of("Locked error for Nobody"), plainMessages(nobody));

        FakePlayer useOnly = grant("UseOnly");
        assertEquals(ClaimOutcome.NO_PERMISSION, claim(useOnly, "locked").outcome());
        assertEquals(0, useOnly.countTag("locked:BEDROCK"));
        assertEquals(List.of("Locked error for UseOnly"), plainMessages(useOnly));
    }

    @Test
    void claimAndErrorActionsRunEveryTypeWithPlaceholdersOnTheEntityThread() throws Exception {
        QueueingScheduler queue = new QueueingScheduler();
        KitsService queued = newService(queue, config, store, stubFactory(), economy, text, messages);

        CompletableFuture<ClaimResult> future = queued.claim(player.player(), "actioned");
        assertFalse(future.isDone(), "live player work waits for the entity thread");
        assertTrue(dispatched.isEmpty(), "no legacy command runs before the entity task");
        assertTrue(playerCommands.isEmpty());
        assertTrue(player.takeMessages().isEmpty());
        assertTrue(player.sounds().isEmpty());
        assertEquals(1, queue.queued());

        queue.runAll();
        ClaimResult result = future.get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, result.outcome());
        assertEquals(List.of("legacy Alice Actioned actioned", "console-claim Alice Actioned"), dispatched);
        assertEquals(List.of("player-claim Alice Actioned"), playerCommands);
        assertEquals(List.of("entity_player_levelup@0.5,1.5"), player.sounds());
        assertEquals(1, player.titles().size());
        assertEquals("Actioned", plain(player.titles().get(0).title()));
        assertEquals("Alice", plain(player.titles().get(0).subtitle()));
        assertEquals(List.of("Actioned ready"), player.takeActionBars());
        List<String> claimMessages = plainMessages(player);
        assertEquals(List.of("Claimed Actioned, Alice!"), claimMessages);
        for (Entity entity : queue.entityRequests()) {
            assertTrue(entity == player.player(), "actions really are scheduled on the player's entity thread");
        }

        // A cooldown denial schedules the configured error actions on the entity thread too.
        queue.entityRequests().clear();
        dispatched.clear();
        CompletableFuture<ClaimResult> deniedFuture = queued.claim(player.player(), "actioned");
        ClaimResult denied = deniedFuture.get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.COOLDOWN, denied.outcome());
        assertEquals(59_000L, denied.cooldownRemainingMillis() <= 60_000L ? 59_000L : 0L);
        assertTrue(dispatched.isEmpty(), "error actions were queued, not run inline");
        assertTrue(queue.queued() >= 1);
        queue.runAll();
        assertEquals(List.of("console-error Alice Actioned"), dispatched);
        assertEquals(List.of("entity_villager_no@1.0,1.0"), player.sounds().subList(1, 2));
        assertTrue(plainMessages(player).contains("Error for Alice on Actioned"));
    }

    // ---- economy ----------------------------------------------------------

    @Test
    void pricedKitChargesDeniesWhenRefusedAndFailsClearlyWithoutProvider() throws Exception {
        bank.balance = 150;
        ClaimResult claimed = claim(player, "priced");
        assertEquals(ClaimOutcome.CLAIMED, claimed.outcome());
        assertEquals(List.of(100.0), bank.withdraws);
        assertEquals(50.0, bank.balance);
        assertTrue(bank.deposits.isEmpty());
        assertEquals(1, player.countTag("priced:GOLD_INGOT"));
        assertEquals(START, await(store.find(player.id(), "priced")).orElseThrow().claimedAt());

        bank.withdraws.clear();
        ClaimResult refused = claim(player, "priced");
        assertEquals(ClaimOutcome.PAYMENT_FAILED, refused.outcome());
        assertEquals("100", refused.detail());
        assertEquals(List.of(100.0), bank.withdraws, "the withdrawal was attempted before denying");
        assertEquals(50.0, bank.balance);
        assertEquals(1, player.countTag("priced:GOLD_INGOT"));
        KitsReplies.sendClaim(messages, player.player(), refused);
        assertEquals(List.of("You cannot afford kit Priced (100)."), plainMessages(player));

        bank.withdraws.clear();
        bank.failWithdraw = true;
        FakePlayer bob = grant("Bob");
        ClaimResult failed = claim(bob, "priced");
        assertEquals(ClaimOutcome.PAYMENT_FAILED, failed.outcome());
        assertEquals("100", failed.detail());
        assertEquals(0, bob.countTag("priced:GOLD_INGOT"));
        assertTrue(await(store.find(bob.id(), "priced")).isEmpty());
        assertEquals(50.0, bank.balance);
        bank.failWithdraw = false;

        economy.clear(bank);
        bank.withdraws.clear();
        FakePlayer carol = grant("Carol");
        ClaimResult noEconomy = claim(carol, "priced");
        assertEquals(ClaimOutcome.NO_ECONOMY, noEconomy.outcome());
        assertEquals("100", noEconomy.detail());
        assertTrue(bank.withdraws.isEmpty());
        assertEquals(0, carol.countTag("priced:GOLD_INGOT"));
        assertTrue(await(store.find(carol.id(), "priced")).isEmpty());
        KitsReplies.sendClaim(messages, carol.player(), noEconomy);
        assertEquals(List.of("Kit Priced costs money, but no economy provider is available right now."),
                plainMessages(carol));
        economy.publish(bank);
    }

    @Test
    void pricedKitRefundsWhenStoreOrDeliveryFailsAndLeavesNoItemsOrClaim() throws Exception {
        bank.balance = 1000;
        ControllableStore failingWrite = new ControllableStore(database);
        failingWrite.ready().get(5, TimeUnit.SECONDS);
        failingWrite.failClaim = true;
        KitsService writeFailing = newService(scheduler, config, failingWrite, stubFactory(), economy, text,
                messages);
        ClaimResult writeError = claim(writeFailing, player, "priced");
        assertEquals(ClaimOutcome.ERROR, writeError.outcome());
        assertEquals(List.of(100.0), bank.withdraws);
        assertEquals(List.of(100.0), bank.deposits);
        assertEquals(1000.0, bank.balance);
        assertEquals(0, player.countTag("priced:GOLD_INGOT"));
        assertTrue(await(store.find(player.id(), "priced")).isEmpty());

        bank.withdraws.clear();
        bank.deposits.clear();
        ControllableStore racing = new ControllableStore(database);
        racing.ready().get(5, TimeUnit.SECONDS);
        racing.fillOnClaim = player;
        KitsService deliveryFailing = newService(scheduler, config, racing, stubFactory(), economy, text,
                messages);
        ClaimResult delivery = claim(deliveryFailing, player, "priced");
        assertEquals(ClaimOutcome.INVENTORY_FULL, delivery.outcome());
        assertEquals(List.of(100.0), bank.withdraws);
        assertEquals(List.of(100.0), bank.deposits, "failed delivery refunds the charged price");
        assertEquals(1000.0, bank.balance);
        assertEquals(0, player.countTag("priced:GOLD_INGOT"));
        assertEquals(36, player.countTag("junk"));
        assertTrue(await(store.find(player.id(), "priced")).isEmpty());
    }

    // ---- inventory, armor and drop-on-full --------------------------------

    @Test
    void autoArmorAndOffhandEquipFreeSlotsAndRespectExistingEquipment() throws Exception {
        ClaimResult result = claim(player, "armor");
        assertEquals(ClaimOutcome.CLAIMED, result.outcome());
        ItemStack[] equipment = player.equipment();
        assertEquals("armor:DIAMOND_BOOTS", ((StubItem) equipment[0]).tag());
        assertEquals("armor:DIAMOND_LEGGINGS", ((StubItem) equipment[1]).tag());
        assertEquals("armor:DIAMOND_CHESTPLATE", ((StubItem) equipment[2]).tag());
        assertEquals("armor:DIAMOND_HELMET", ((StubItem) equipment[3]).tag());
        assertEquals("armor:SHIELD", ((StubItem) equipment[4]).tag());
        assertEquals(0, player.countTag("junk"));
        assertEquals(36 - 0, emptyStorageSlots(player), "all armor pieces went to equipment");

        FakePlayer occupied = grant("Occupied").at(new Location(new DropWorld().world, 0, 64, 0));
        occupied.player().getInventory().setItem(39, new StubItem("existing_helmet"));
        assertEquals(ClaimOutcome.CLAIMED, claim(occupied, "armor").outcome());
        assertEquals("existing_helmet", ((StubItem) occupied.equipment()[3]).tag());
        assertEquals(1, occupied.countTag("existing_helmet"));
        assertEquals(1, occupied.countTag("armor:DIAMOND_HELMET"), "occupied helmet slot sends the kit helmet to storage");
        assertEquals("armor:DIAMOND_BOOTS", ((StubItem) occupied.equipment()[0]).tag());
        assertEquals("armor:SHIELD", ((StubItem) occupied.equipment()[4]).tag());

        FakePlayer manual = grant("Manual");
        assertEquals(ClaimOutcome.CLAIMED, claim(manual, "manual_armor").outcome());
        assertNull(manual.equipment()[3]);
        assertEquals(1, manual.countTag("manual_armor:DIAMOND_HELMET"));
    }

    @Test
    void autoArmorMapsElytraAndChestplateToTheSameChestSlot() throws Exception {
        FakePlayer first = grant("First");
        assertEquals(ClaimOutcome.CLAIMED, claim(first, "armor_elytra_first").outcome());
        assertEquals("armor_elytra_first:ELYTRA", ((StubItem) first.equipment()[2]).tag());
        assertEquals(1, first.countTag("armor_elytra_first:DIAMOND_CHESTPLATE"),
                "the second chest-slot piece stays in storage instead of overwriting");
        assertEquals(1, first.countTag("armor_elytra_first:DIAMOND_HELMET"));
        assertEquals("armor_elytra_first:DIAMOND_CHESTPLATE", ((StubItem) first.storage()[0]).tag());

        FakePlayer second = grant("Second");
        assertEquals(ClaimOutcome.CLAIMED, claim(second, "armor_chest_first").outcome());
        assertEquals("armor_chest_first:DIAMOND_CHESTPLATE", ((StubItem) second.equipment()[2]).tag());
        assertEquals(1, second.countTag("armor_chest_first:ELYTRA"));
        assertEquals("armor_chest_first:ELYTRA", ((StubItem) second.storage()[0]).tag());
    }

    @Test
    void autoArmorWorksWithFullStorageAndDisabledAutoKeepsItemsInInventory() throws Exception {
        FakePlayer full = grant("FullArmor");
        full.fillInventory(new StubItem("junk"));
        assertEquals(ClaimOutcome.CLAIMED, claim(full, "armor").outcome());
        assertEquals("armor:DIAMOND_BOOTS", ((StubItem) full.equipment()[0]).tag());
        assertEquals("armor:DIAMOND_HELMET", ((StubItem) full.equipment()[3]).tag());
        assertEquals("armor:SHIELD", ((StubItem) full.equipment()[4]).tag());
        assertEquals(36, full.countTag("junk"));
        assertEquals(1, full.countTag("armor:SHIELD"), "only the equipped offhand piece, none left in storage");
        for (ItemStack stored : full.storage()) {
            assertFalse(stored instanceof StubItem item && item.tag().equals("armor:SHIELD"));
        }

        FakePlayer manual = grant("ManualFull");
        assertEquals(ClaimOutcome.CLAIMED, claim(manual, "manual_armor").outcome());
        assertNull(manual.equipment()[3]);
        assertEquals(1, manual.countTag("manual_armor:DIAMOND_HELMET"));
        assertEquals(36 - 1, emptyStorageSlots(manual));
    }

    @Test
    void dropOnFullClaimsAndDropsOnlyTheLeftoversWithoutLossOrDuplication() throws Exception {
        DropWorld world = new DropWorld();
        FakePlayer full = grant("Dropper").at(new Location(world.world, 3, 64, 5));
        full.fillInventory(new StubItem("junk"));
        ClaimResult result = claim(full, "dropful");
        assertEquals(ClaimOutcome.CLAIMED, result.outcome());
        assertEquals(36, full.countTag("junk"));
        assertEquals(1, world.drops.size());
        assertEquals("dropful:DIAMOND", ((StubItem) world.drops.get(0)).tag());
        assertEquals(2, world.drops.get(0).getAmount());
        assertEquals(2, droppedTag(world, "dropful:DIAMOND"), "the whole kit is accounted for exactly once");
        assertTrue(await(store.find(full.id(), "dropful")).isPresent());

        DropWorld partialWorld = new DropWorld();
        FakePlayer partial = grant("Partial").at(new Location(partialWorld.world, 1, 64, 1));
        for (int slot = 0; slot < partial.storage().length; slot++) {
            partial.storage()[slot] = slot == 35 ? null : new StubItem("junk");
        }
        ClaimResult partialResult = claim(partial, "dropful");
        assertEquals(ClaimOutcome.CLAIMED, partialResult.outcome());
        assertTrue(partialWorld.drops.isEmpty(), "no drops when the leftover fits an empty slot");
        assertEquals(35, partial.countTag("junk"));
        assertEquals("dropful:DIAMOND", ((StubItem) partial.storage()[35]).tag());
        assertEquals(2, partial.countTag("dropful:DIAMOND"));

        DropWorld deniedWorld = new DropWorld();
        FakePlayer denied = grant("Denied").at(new Location(deniedWorld.world, 1, 64, 1));
        denied.fillInventory(new StubItem("junk"));
        ClaimResult deniedResult = claim(denied, "repeat");
        assertEquals(ClaimOutcome.INVENTORY_FULL, deniedResult.outcome());
        assertTrue(deniedWorld.drops.isEmpty());
        assertEquals(36, denied.countTag("junk"));
        assertEquals(0, denied.countTag("repeat:APPLE"));
        assertTrue(await(store.find(denied.id(), "repeat")).isEmpty());
    }

    @Test
    void failedDropOnFullDeliveryRollsBackTheClaimAndInventoryWithoutDuplicating() throws Exception {
        DropWorld failing = new DropWorld();
        failing.failDrops = true;
        FakePlayer target = grant("Rollback").at(new Location(failing.world, 0, 64, 0));
        target.fillInventory(new StubItem("junk"));

        ClaimResult result = claim(target, "dropful");
        assertEquals(ClaimOutcome.ERROR, result.outcome());
        assertTrue(failing.drops.isEmpty());
        assertEquals(36, target.countTag("junk"));
        assertEquals(0, target.countTag("dropful:DIAMOND"));
        assertNull(target.storage()[0] == null ? null : ((StubItem) target.storage()[0]).tag().startsWith("dropful")
                ? target.storage()[0] : null);
        assertTrue(await(store.find(target.id(), "dropful")).isEmpty(),
                "the claim row is rolled back when dropping leftovers fails");
    }

    // ---- preview and give -------------------------------------------------

    @Test
    void previewIsReadOnlyAndTouchesNoStateInventoryOrEconomy() throws Exception {
        bank.balance = 150;
        levels.put(player.id(), 5);
        PreviewResult preview = service.preview(player.player(), "priced").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, preview.outcome());
        assertEquals(1, preview.items().size());
        assertEquals("priced:GOLD_INGOT", ((StubItem) preview.items().get(0)).tag());
        assertTrue(await(store.find(player.id(), "priced")).isEmpty());
        assertEquals(150.0, bank.balance);
        assertTrue(bank.withdraws.isEmpty());
        assertEquals(0, player.countTag("priced:GOLD_INGOT"));

        PreviewResult noRequirementsChecked = service.preview(player.player(), "level").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, noRequirementsChecked.outcome(),
                "preview shows configured items and does not evaluate requirements");
        assertEquals(0, player.countTag("level:DIRT"));

        PreviewResult actioned = service.preview(player.player(), "actioned").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, actioned.outcome());
        assertTrue(dispatched.isEmpty());
        assertTrue(playerCommands.isEmpty());
        assertTrue(player.takeMessages().isEmpty());
        assertTrue(await(store.find(player.id(), "actioned")).isEmpty());

        FakePlayer nobody = new FakePlayer("NoOne");
        assertEquals(ClaimOutcome.NO_PERMISSION,
                service.preview(nobody.player(), "locked").get(5, TimeUnit.SECONDS).outcome());
        assertEquals(ClaimOutcome.NOT_FOUND,
                service.preview(player.player(), "missing").get(5, TimeUnit.SECONDS).outcome());

        // A preview did not consume or charge anything: the real claim still works.
        ClaimResult claim = claim(player, "priced");
        assertEquals(ClaimOutcome.CLAIMED, claim.outcome());
        assertEquals(50.0, bank.balance);
        assertEquals(1, player.countTag("priced:GOLD_INGOT"));
    }

    @Test
    void giveBypassesPermissionCooldownOneTimeRequirementsAndPrice() throws Exception {
        FakePlayer target = new FakePlayer("Givee");
        levels.put(target.id(), 0);
        economy.clear(bank);
        bank.withdraws.clear();

        ClaimResult repeat = service.give(target.player(), "repeat").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, repeat.outcome());
        assertEquals(2, target.countTag("repeat:APPLE"));
        ClaimResult firstGive = service.give(target.player(), "once").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, firstGive.outcome());
        ClaimResult secondGive = service.give(target.player(), "once").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, secondGive.outcome(), "give ignores one-time state");
        assertEquals(2, target.countTag("once:EMERALD"));
        ClaimResult level = service.give(target.player(), "level").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, level.outcome(), "give ignores placeholder requirements");
        assertEquals(1, target.countTag("level:DIRT"));
        ClaimResult priced = service.give(target.player(), "priced").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, priced.outcome(), "give ignores price and missing economy");
        assertEquals(1, target.countTag("priced:GOLD_INGOT"));
        assertTrue(bank.withdraws.isEmpty());
        assertTrue(await(store.listForPlayer(target.id())).isEmpty(),
                "give does not write claim rows, so it cannot consume cooldown or one-time state");

        assertEquals(ClaimOutcome.NOT_FOUND,
                service.give(target.player(), "missing").get(5, TimeUnit.SECONDS).outcome());
        FakePlayer full = new FakePlayer("GiveFull").fillInventory(new StubItem("junk"));
        ClaimResult denied = service.give(full.player(), "once").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.INVENTORY_FULL, denied.outcome());
        assertEquals(0, full.countTag("once:EMERALD"));
        economy.publish(bank);
    }

    // ---- first join -------------------------------------------------------

    @Test
    void firstJoinKitIsGivenExactlyOncePersistedAndRetriedAfterFailure() throws Exception {
        FakePlayer fresh = new FakePlayer("Fresh").playedBefore(false);
        ClaimResult first = service.deliverFirstJoin(fresh.player(), "first").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, first.outcome());
        assertEquals(1, fresh.countTag("first:STONE"));
        assertTrue(await(store.hasFirstJoin(fresh.id())));

        ClaimResult again = service.deliverFirstJoin(fresh.player(), "first").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.SKIPPED, again.outcome());
        assertEquals(1, fresh.countTag("first:STONE"));

        FakePlayer returning = new FakePlayer("Returning").playedBefore(true);
        ClaimResult skipped = service.deliverFirstJoin(returning.player(), "first").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.SKIPPED, skipped.outcome());
        assertEquals(0, returning.countTag("first:STONE"));
        assertFalse(await(store.hasFirstJoin(returning.id())));

        FakePlayer full = new FakePlayer("FirstFull").playedBefore(false).fillInventory(new StubItem("junk"));
        ClaimResult failed = service.deliverFirstJoin(full.player(), "first").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.INVENTORY_FULL, failed.outcome());
        assertFalse(await(store.hasFirstJoin(full.id())),
                "a failed delivery removes the fresh marker so a later join can retry");
        full.clearInventory();
        ClaimResult retried = service.deliverFirstJoin(full.player(), "first").get(5, TimeUnit.SECONDS);
        assertEquals(ClaimOutcome.CLAIMED, retried.outcome());
        assertEquals(1, full.countTag("first:STONE"));
        assertTrue(await(store.hasFirstJoin(full.id())));

        assertEquals(ClaimOutcome.NOT_FOUND,
                service.deliverFirstJoin(new FakePlayer("Unknown").player(), "missing")
                        .get(5, TimeUnit.SECONDS).outcome());
        assertFalse(await(store.find(fresh.id(), "first")).isPresent(),
                "the first-join marker lives in its own table; first join is not a one-time claim row");
        economy.publish(bank);
    }

    // ---- display states and renderer --------------------------------------

    @Test
    void displayStatesAndRenderedDisplaysCoverEveryStateAndFormat() {
        levels.put(player.id(), 10);
        KitDefinition styled = config.kits().get("styled");
        assertEquals(KitDisplayState.DEFAULT, service.displayState(player.player(), styled, null, START));

        // Permission state.
        FakePlayer noPerm = grant("NoPerm");
        assertEquals(KitDisplayState.NO_PERMISSION,
                service.displayState(noPerm.player(), styled, null, START));
        assertEquals(KitDisplayState.NO_PERMISSION,
                service.displayState(noPerm.player(), config.kits().get("locked"), null, START));

        // Cooldown state.
        long now = START + 50 * MINUTE;
        KitClaim styledClaim = new KitClaim(player.id(), "Alice", "styled", START);
        assertEquals(KitDisplayState.COOLDOWN,
                service.displayState(player.player(), styled, styledClaim, now));
        assertEquals(KitDisplayState.COOLDOWN,
                service.displayState(player.player(), config.kits().get("repeat"),
                        new KitClaim(player.id(), "Alice", "repeat", START), now));

        // One-time claimed state.
        KitClaim onceClaim = new KitClaim(player.id(), "Alice", "once", START);
        assertEquals(KitDisplayState.ONE_TIME_CLAIMED,
                service.displayState(player.player(), config.kits().get("once"), onceClaim, now));

        // Requirements states: one-time kits / one-time requirements use the dedicated state,
        // ordinary requirements keep the default state.
        levels.put(player.id(), 5);
        assertEquals(KitDisplayState.ONE_TIME_REQUIREMENTS,
                service.displayState(player.player(), config.kits().get("onetime_req"), null, now));
        assertEquals(KitDisplayState.DEFAULT,
                service.displayState(player.player(), config.kits().get("level"), null, now));

        // Render every styled state.
        levels.put(player.id(), 10);
        KitDisplayRenderer.display(styled, KitDisplayState.DEFAULT);
        assertEquals("Styled", plain(KitDisplayRenderer.name(messages, player.player(), styled,
                KitDisplayState.DEFAULT)));
        assertEquals(List.of("For Alice", "Level 10", "Gradient", "Red", "Hex", "Available"),
                plain(KitDisplayRenderer.lore(messages, player.player(), styled,
                        KitDisplayState.DEFAULT, 0)));

        assertEquals("Locked", plain(KitDisplayRenderer.name(messages, noPerm.player(), styled,
                KitDisplayState.NO_PERMISSION)));
        assertEquals(List.of("No permission"), plain(KitDisplayRenderer.lore(messages, noPerm.player(),
                styled, KitDisplayState.NO_PERMISSION, 0)));

        assertEquals("Styled", plain(KitDisplayRenderer.name(messages, player.player(), styled,
                KitDisplayState.COOLDOWN)));
        assertEquals(List.of("Wait 10m 0s", "Cooldown: 10m 0s"), plain(KitDisplayRenderer.lore(messages,
                player.player(), styled, KitDisplayState.COOLDOWN, 600_000L)));
        assertEquals(List.of("Wait 1m 30s", "Cooldown: 1m 30s"), plain(KitDisplayRenderer.lore(messages,
                player.player(), styled, KitDisplayState.COOLDOWN, 90_000L)));

        assertEquals("Claimed", plain(KitDisplayRenderer.name(messages, player.player(), styled,
                KitDisplayState.ONE_TIME_CLAIMED)));
        assertEquals(List.of("Already claimed"), plain(KitDisplayRenderer.lore(messages, player.player(),
                styled, KitDisplayState.ONE_TIME_CLAIMED, 0)));

        levels.put(player.id(), 5);
        assertEquals(List.of("Level 5", "Requirements"), plain(KitDisplayRenderer.lore(messages,
                player.player(), styled, KitDisplayState.ONE_TIME_REQUIREMENTS, 0)));

        // Fallback icons still use the default status lines and click hint.
        KitDefinition once = config.kits().get("once");
        assertEquals("Once", plain(KitDisplayRenderer.name(messages, player.player(), once,
                KitDisplayState.DEFAULT)));
        assertEquals(List.of("Available", "Click to claim"),
                plain(KitDisplayRenderer.lore(messages, player.player(), once, KitDisplayState.DEFAULT, 0)));
        assertEquals(List.of("No permission"), plain(KitDisplayRenderer.lore(messages, noPerm.player(),
                config.kits().get("locked"), KitDisplayState.NO_PERMISSION, 0)));

        assertEquals("0s", KitDisplayRenderer.timeText(0));
        assertEquals("1s", KitDisplayRenderer.timeText(999));
        assertEquals("59m 59s", KitDisplayRenderer.timeText(3_599_000L));
        assertEquals("1h 0m", KitDisplayRenderer.timeText(3_600_000L));
        assertEquals("1d 1h", KitDisplayRenderer.timeText(90_000_000L));
        assertEquals("10m 0s", KitDisplayRenderer.timeText(600_000L));
    }

    // ---- helpers ----------------------------------------------------------

    private static int emptyStorageSlots(FakePlayer player) {
        int empty = 0;
        for (ItemStack stack : player.storage()) {
            if (stack == null || stack.isEmpty()) {
                empty++;
            }
        }
        return empty;
    }

    private static int droppedTag(DropWorld world, String tag) {
        int total = 0;
        for (ItemStack stack : world.drops) {
            if (stack instanceof StubItem item && item.tag().equals(tag)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private static final class FakeBank implements MoneyProvider {

        double balance;
        boolean failWithdraw;
        final List<Double> withdraws = new ArrayList<>();
        final List<Double> deposits = new ArrayList<>();

        @Override
        public String id() {
            return "fake";
        }

        @Override
        public String displayName() {
            return "Fake Bank";
        }

        @Override
        public String format(double amount) {
            return "$" + amount;
        }

        @Override
        public CompletableFuture<Double> balance(UUID account, String name) {
            return CompletableFuture.completedFuture(balance);
        }

        @Override
        public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
            deposits.add(amount);
            balance += amount;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
            withdraws.add(amount);
            if (failWithdraw) {
                return CompletableFuture.failedFuture(new IllegalStateException("bank unavailable"));
            }
            if (amount > balance) {
                return CompletableFuture.completedFuture(false);
            }
            balance -= amount;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
            balance = amount;
            return CompletableFuture.completedFuture(true);
        }
    }

    private static final class ControllableStore extends KitStore {

        boolean failClaim;
        boolean failFind;
        boolean failRevert;
        FakePlayer fillOnClaim;

        ControllableStore(DatabaseService database) {
            super(database);
        }

        @Override
        public CompletableFuture<Optional<KitClaim>> find(UUID playerId, String kitId) {
            if (failFind) {
                return CompletableFuture.failedFuture(new IllegalStateException("read failed"));
            }
            return super.find(playerId, kitId);
        }

        @Override
        public CompletableFuture<Boolean> claim(
                UUID playerId, String playerName, String kitId, long claimedAt, long threshold) {
            if (fillOnClaim == null) {
                return failClaim
                        ? CompletableFuture.failedFuture(new IllegalStateException("write failed"))
                        : super.claim(playerId, playerName, kitId, claimedAt, threshold);
            }
            return super.claim(playerId, playerName, kitId, claimedAt, threshold).thenApply(won -> {
                fillOnClaim.fillInventory(new StubItem("junk"));
                return won;
            });
        }

        @Override
        public CompletableFuture<Boolean> revert(
                UUID playerId, String playerName, String kitId, long writtenClaimedAt, KitClaim previous) {
            if (failRevert) {
                return CompletableFuture.failedFuture(new IllegalStateException("rollback failed"));
            }
            return super.revert(playerId, playerName, kitId, writtenClaimedAt, previous);
        }
    }

    private static final class DropWorld {

        final List<ItemStack> drops = new ArrayList<>();
        boolean failDrops;
        boolean removeCalled;
        final World world;

        DropWorld() {
            this.world = (World) Proxy.newProxyInstance(
                    World.class.getClassLoader(),
                    new Class<?>[] {World.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getName" -> "dropworld";
                        case "dropItemNaturally" -> {
                            if (failDrops) {
                                yield null;
                            }
                            ItemStack stack = (ItemStack) args[1];
                            drops.add(stack.clone());
                            yield (Item) Proxy.newProxyInstance(
                                    Item.class.getClassLoader(),
                                    new Class<?>[] {Item.class},
                                    (itemProxy, itemMethod, itemArgs) -> switch (itemMethod.getName()) {
                                        case "remove" -> {
                                            removeCalled = true;
                                            yield null;
                                        }
                                        case "toString" -> "FakeDroppedItem(" + stack + ")";
                                        case "hashCode" -> System.identityHashCode(itemProxy);
                                        case "equals" -> itemProxy == itemArgs[0];
                                        default -> null;
                                    });
                        }
                        case "getPlayers", "getEntities" -> List.of();
                        case "toString" -> "DropWorld";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> null;
                    });
        }
    }

    /** Entity tasks are queued so tests can prove live state and actions wait for the entity thread. */
    private static final class QueueingScheduler implements SparkleeScheduler {

        private final TestScheduler delegate = new TestScheduler();
        private final Deque<Runnable> queue = new ArrayDeque<>();
        private final List<Entity> entityRequests = new ArrayList<>();

        @Override
        public PlatformType platform() {
            return delegate.platform();
        }

        @Override
        public void executeGlobal(Runnable task) {
            delegate.executeGlobal(task);
        }

        @Override
        public ScheduledTask scheduleGlobalDelayed(Runnable task, long delayTicks) {
            return delegate.scheduleGlobalDelayed(task, delayTicks);
        }

        @Override
        public void executeAtLocation(Location location, Runnable task) {
            delegate.executeAtLocation(location, task);
        }

        @Override
        public ScheduledTask scheduleAtLocationDelayed(Location location, Runnable task, long delayTicks) {
            return delegate.scheduleAtLocationDelayed(location, task, delayTicks);
        }

        @Override
        public boolean executeForEntity(Entity entity, Runnable task) {
            Objects.requireNonNull(entity, "entity");
            Objects.requireNonNull(task, "task");
            entityRequests.add(entity);
            queue.add(task);
            return true;
        }

        @Override
        public ScheduledTask scheduleForEntityDelayed(Entity entity, Runnable task, Runnable retired, long delayTicks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void executeAsync(Runnable task) {
            delegate.executeAsync(task);
        }

        @Override
        public ScheduledTask scheduleAsyncDelayed(Runnable task, long delay, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        void runAll() {
            while (!queue.isEmpty()) {
                queue.poll().run();
            }
        }

        int queued() {
            return queue.size();
        }

        List<Entity> entityRequests() {
            return entityRequests;
        }
    }
}
