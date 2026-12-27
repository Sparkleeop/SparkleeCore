package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.module.modules.kits.KitsService.ClaimOutcome;
import dev.sparklee.core.module.modules.kits.KitsService.ClaimResult;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsServiceTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.service");
    private static final long START = 1_700_000_000_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static final String CONFIG_YAML = """
            enabled: true
            kits:
              starter:
                name: "&6Starter"
                icon: CHEST
                items:
                  - { material: STONE_SWORD, amount: 1 }
                  - { material: APPLE, amount: 2 }
                commands:
                  - "say <player> claimed starter"
                  - "give %player% diamond 1"
                one-time: true
              daily:
                name: "Daily"
                icon: DIAMOND
                items:
                  - { material: APPLE, amount: 3 }
                cooldown-seconds: 3600
              free:
                name: "Free"
                icon: STONE
                items:
                  - { material: DIRT, amount: 1 }
                permission: ""
              vip:
                name: "VIP"
                icon: GOLD_INGOT
                items:
                  - { material: DIAMOND, amount: 1 }
                permission: "custom.vip"
              reusable:
                name: "Reusable"
                icon: EMERALD
                items:
                  - { material: EMERALD, amount: 1 }
                permission: ""
                cooldown-seconds: 0
              commanding:
                name: "Commanding"
                icon: BOOK
                items:
                  - { material: EMERALD, amount: 1 }
                commands:
                  - "cmd one"
                  - "cmd two <player>"
                  - "%player% three"
                permission: ""
                cooldown-seconds: 0
            """;

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private KitStore store;
    private QueueingEntityScheduler scheduler;
    private KitsConfig config;
    private AtomicLong clock;
    private List<String> dispatched;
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
        scheduler = new QueueingEntityScheduler();
        clock = new AtomicLong(START);
        dispatched = Collections.synchronizedList(new ArrayList<>());
        service = new KitsService(config, store, stubFactory(), scheduler, LOGGER, clock::get,
                command -> {
                    dispatched.add(command);
                    return true;
                });
        player = new FakePlayer("Alice")
                .grant(KitsModule.PERMISSION_USE, "sparklee.kits.starter", "sparklee.kits.daily");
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

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private ClaimResult claim(FakePlayer who, String requested) throws Exception {
        return claimWith(service, who, requested);
    }

    private ClaimResult claimWith(KitsService target, FakePlayer who, String requested) throws Exception {
        CompletableFuture<ClaimResult> future = target.claim(who.player(), requested);
        scheduler.runAll();
        return future.get(5, TimeUnit.SECONDS);
    }

    private FakePlayer granted(String name, String... permissions) {
        FakePlayer fresh = new FakePlayer(name);
        fresh.grant(KitsModule.PERMISSION_USE);
        fresh.grant(permissions);
        return fresh;
    }

    // ---- successful claim / commands / entity thread ----------------------

    @Test
    void claimGrantsWholeKitPersistsRowAndRunsCommandsOnEntityThread() throws Exception {
        CompletableFuture<ClaimResult> future = service.claim(player.player(), "starter");

        assertFalse(future.isDone(), "live state must wait for the player's entity thread");
        assertEquals(1, scheduler.entityRequests().size(), "only the entity-thread precheck is queued");
        assertEquals(1, scheduler.queued());
        assertEquals(0, player.countTag("starter:APPLE"));
        assertTrue(await(store.find(player.id(), "starter")).isEmpty());
        assertTrue(dispatched.isEmpty());

        scheduler.runAll();
        ClaimResult result = future.get(5, TimeUnit.SECONDS);

        assertEquals(ClaimOutcome.CLAIMED, result.outcome());
        assertEquals("starter", result.kit().id());
        assertEquals("starter", result.requested());
        assertEquals(1, player.countTag("starter:STONE_SWORD"));
        assertEquals(2, player.countTag("starter:APPLE"));
        assertEquals(List.of("say Alice claimed starter", "give Alice diamond 1"), dispatched);
        assertTrue(scheduler.entityRequests().size() >= 2);
        for (Entity entity : scheduler.entityRequests()) {
            assertTrue(entity == player.player(), "only the claiming player's entity tasks are scheduled");
        }
        KitClaim row = await(store.find(player.id(), "starter")).orElseThrow();
        assertEquals(new KitClaim(player.id(), "Alice", "starter", START), row);
        assertTrue(scheduler.queued() == 0);
    }

    @Test
    void claimResolvesKitIdsIgnoringCaseAndTrimmedSpaces() throws Exception {
        ClaimResult result = claim(player, "  DAILY ");
        assertEquals(ClaimOutcome.CLAIMED, result.outcome());
        assertEquals("daily", result.kit().id());
        assertEquals(3, player.countTag("daily:APPLE"));
        assertEquals(START, await(store.find(player.id(), "daily")).orElseThrow().claimedAt());
    }

    // ---- permissions ------------------------------------------------------

    @Test
    void claimRequiresBaseAndPerKitPermissions() throws Exception {
        FakePlayer nobody = new FakePlayer("Nobody");
        assertEquals(ClaimOutcome.NO_PERMISSION, claim(nobody, "free").outcome());
        assertEquals(ClaimOutcome.NOT_FOUND, claim(nobody, "missing").outcome());
        assertTrue(scheduler.entityRequests().isEmpty(), "permission and lookup stop before live state");
        assertEquals(0, nobody.countTag("free:DIRT"));

        FakePlayer baseOnly = new FakePlayer("BaseOnly").grant(KitsModule.PERMISSION_USE);
        assertEquals(ClaimOutcome.NO_PERMISSION, claim(baseOnly, "starter").outcome(),
                "the default per-kit node sparklee.kits.starter is required");
        assertEquals(ClaimOutcome.NO_PERMISSION, claim(baseOnly, "vip").outcome());
        ClaimResult free = claim(baseOnly, "free");
        assertEquals(ClaimOutcome.CLAIMED, free.outcome(), "empty permission means base use permission only");
        assertEquals(1, baseOnly.countTag("free:DIRT"));

        FakePlayer vip = granted("Vip", "custom.vip");
        assertEquals(ClaimOutcome.CLAIMED, claim(vip, "vip").outcome());
        assertEquals(1, vip.countTag("vip:DIAMOND"));

        FakePlayer starter = granted("Starter", "sparklee.kits.starter");
        assertEquals(ClaimOutcome.CLAIMED, claim(starter, "starter").outcome());

        assertTrue(KitsService.hasClaimPermission(baseOnly.player(), config.kits().get("free")));
        assertFalse(KitsService.hasClaimPermission(baseOnly.player(), config.kits().get("starter")));
        assertFalse(KitsService.hasClaimPermission(nobody.player(), config.kits().get("free")));
        assertTrue(KitsService.hasClaimPermission(vip.player(), config.kits().get("vip")));
    }

    @Test
    void oneTimeClaimsArePerPlayerAndPersistAcrossRestart() throws Exception {
        FakePlayer other = granted("Bob", "sparklee.kits.starter");

        assertEquals(ClaimOutcome.CLAIMED, claim(player, "starter").outcome());
        assertEquals(ClaimOutcome.CLAIMED, claim(other, "starter").outcome(),
                "another player has an independent one-time claim");
        assertEquals(1, other.countTag("starter:APPLE") / 2);

        KitsService restarted = new KitsService(config, new KitStore(database), stubFactory(), scheduler,
                LOGGER, clock::get, command -> {
                    dispatched.add(command);
                    return true;
                });
        ClaimResult second = claimWith(restarted, player, "starter");
        assertEquals(ClaimOutcome.ONE_TIME_CLAIMED, second.outcome());
        assertEquals(1, player.countTag("starter:STONE_SWORD"));
        assertEquals(2, player.countTag("starter:APPLE"));
        assertEquals(START, await(store.find(player.id(), "starter")).orElseThrow().claimedAt());
        assertEquals(List.of("say Alice claimed starter", "give Alice diamond 1", "say Bob claimed starter",
                "give Bob diamond 1"), dispatched, "rejected claims must not run commands");

        clock.addAndGet(5000);
        assertEquals(1, await(restarted.reset("Alice", "starter")));
        ClaimResult third = claimWith(restarted, player, "starter");
        assertEquals(ClaimOutcome.CLAIMED, third.outcome(), "admin reset clears one-time state");
        assertEquals(2, player.countTag("starter:STONE_SWORD"));
        assertEquals(4, player.countTag("starter:APPLE"));
        assertEquals(START + 5000, await(store.find(player.id(), "starter")).orElseThrow().claimedAt());
    }

    @Test
    void cooldownReportsRemainingTimeAndPersistsUntilExpiry() throws Exception {
        ClaimResult first = claim(player, "daily");
        assertEquals(ClaimOutcome.CLAIMED, first.outcome());
        assertEquals(3, player.countTag("daily:APPLE"));

        clock.addAndGet(3_000_000L); // 50 minutes later
        ClaimResult cooling = claim(player, "daily");
        assertEquals(ClaimOutcome.COOLDOWN, cooling.outcome());
        assertEquals(600_000L, cooling.cooldownRemainingMillis());
        assertEquals("10m 0s", KitsTime.formatRemaining(cooling.cooldownRemainingMillis()));
        assertEquals(3, player.countTag("daily:APPLE"));
        assertEquals(START, await(store.find(player.id(), "daily")).orElseThrow().claimedAt());

        KitsService restarted = new KitsService(config, new KitStore(database), stubFactory(), scheduler,
                LOGGER, clock::get, command -> true);
        ClaimResult afterRestart = claimWith(restarted, player, "daily");
        assertEquals(ClaimOutcome.COOLDOWN, afterRestart.outcome());
        assertEquals(600_000L, afterRestart.cooldownRemainingMillis());

        clock.addAndGet(600_000L); // exactly at expiry
        ClaimResult again = claimWith(restarted, player, "daily");
        assertEquals(ClaimOutcome.CLAIMED, again.outcome());
        assertEquals(6, player.countTag("daily:APPLE"));
        assertEquals(START + 3_600_000L, await(store.find(player.id(), "daily")).orElseThrow().claimedAt());

        ClaimResult immediately = claimWith(restarted, player, "daily");
        assertEquals(ClaimOutcome.COOLDOWN, immediately.outcome());
        assertEquals(3_600_000L, immediately.cooldownRemainingMillis());
    }

    @Test
    void kitWithoutCooldownCanBeClaimedRepeatedly() throws Exception {
        assertEquals(ClaimOutcome.CLAIMED, claim(player, "reusable").outcome());
        assertEquals(1, player.countTag("reusable:EMERALD"));
        clock.addAndGet(10_000);
        assertEquals(ClaimOutcome.CLAIMED, claim(player, "reusable").outcome());
        assertEquals(2, player.countTag("reusable:EMERALD"));
        assertEquals(START + 10_000, await(store.find(player.id(), "reusable")).orElseThrow().claimedAt());
    }

    // ---- inventory space --------------------------------------------------

    @Test
    void inventoryFullDeniesWholeKitAndLeavesStateUnchanged() throws Exception {
        player.fillInventory(new StubItem("junk"));

        ClaimResult result = claim(player, "starter");

        assertEquals(ClaimOutcome.INVENTORY_FULL, result.outcome());
        assertEquals(0, player.countTag("starter:STONE_SWORD"));
        assertEquals(36, player.countTag("junk"), "nothing was replaced or dropped");
        assertEquals(1, scheduler.entityRequests().size(), "only the precheck ran");
        assertTrue(dispatched.isEmpty());
        assertTrue(await(store.find(player.id(), "starter")).isEmpty(), "no claim row on denied inventory");
    }

    @Test
    void multiItemKitNeedsRoomForEveryItemAndNeverGrantsPartially() throws Exception {
        FakePlayer cramped = granted("Cramped", "sparklee.kits.starter");
        for (int slot = 0; slot < cramped.storage().length; slot++) {
            cramped.storage()[slot] = (slot == 35) ? null : new StubItem("junk");
        }
        // 35 junk stacks + 1 empty slot; the kit needs one slot for the sword
        // and two apples. Only the sword fits, so the whole claim is denied.
        ClaimResult result = claimWith(service, cramped, "starter");
        assertEquals(ClaimOutcome.INVENTORY_FULL, result.outcome());
        assertEquals(0, cramped.countTag("starter:STONE_SWORD"));
        assertEquals(0, cramped.countTag("starter:APPLE"));
        assertTrue(cramped.storage()[35] == null, "the free slot stayed free");
        assertTrue(await(store.find(cramped.id(), "starter")).isEmpty());
        assertTrue(dispatched.isEmpty());
    }

    @Test
    void fillingPartialMatchingStackMakesRoomForTheWholeKit() throws Exception {
        for (int slot = 0; slot < player.storage().length; slot++) {
            player.storage()[slot] = (slot == 0) ? new StubItem("starter:APPLE", 62)
                    : (slot == 35) ? null : new StubItem("junk");
        }

        ClaimResult result = claim(player, "starter");

        assertEquals(ClaimOutcome.CLAIMED, result.outcome(), result.outcome().name());
        assertEquals(1, player.countTag("starter:STONE_SWORD"));
        assertEquals(64, player.countTag("starter:APPLE"), "62 existing + 2 from the kit");
        assertTrue(await(store.find(player.id(), "starter")).isPresent());
    }

    // ---- database failures ------------------------------------------------

    @Test
    void databaseReadFailureReportsErrorWithoutGrantingOrCommands() throws Exception {
        database.close();

        ClaimResult result = claim(player, "starter");

        assertEquals(ClaimOutcome.ERROR, result.outcome());
        assertEquals(0, player.countTag("starter:STONE_SWORD"));
        assertEquals(0, player.countTag("starter:APPLE"));
        assertTrue(dispatched.isEmpty());
        assertTrue(scheduler.entityRequests().isEmpty(), "no live state is touched when the read fails");
    }

    @Test
    void databaseClaimFailureReportsErrorAndLeavesStateAndRowUnchanged() throws Exception {
        ControllableStore failing = new ControllableStore(database);
        failing.ready().get(5, TimeUnit.SECONDS);
        failing.failClaim = true;
        KitsService failingService = new KitsService(config, failing, stubFactory(), scheduler, LOGGER,
                clock::get, command -> {
                    dispatched.add(command);
                    return true;
                });

        ClaimResult result = claimWith(failingService, player, "starter");

        assertEquals(ClaimOutcome.ERROR, result.outcome());
        assertEquals(1, failing.claimCalls);
        assertEquals(0, player.countTag("starter:STONE_SWORD"));
        assertEquals(0, player.countTag("starter:APPLE"));
        assertTrue(dispatched.isEmpty());
        assertTrue(await(store.find(player.id(), "starter")).isEmpty());
    }

    @Test
    void databaseReadFailureFromControllableStoreAlsoLeavesStateUnchanged() throws Exception {
        ControllableStore failing = new ControllableStore(database);
        failing.ready().get(5, TimeUnit.SECONDS);
        failing.failFind = true;
        KitsService failingService = new KitsService(config, failing, stubFactory(), scheduler, LOGGER,
                clock::get, command -> {
                    dispatched.add(command);
                    return true;
                });

        ClaimResult result = claimWith(failingService, player, "daily");

        assertEquals(ClaimOutcome.ERROR, result.outcome());
        assertEquals(0, failing.claimCalls);
        assertEquals(0, player.countTag("daily:APPLE"));
        assertTrue(await(store.find(player.id(), "daily")).isEmpty());
    }

    @Test
    void inventoryBecomingFullAfterPersistRollsTheClaimBackAndGrantsNothing() throws Exception {
        ControllableStore racing = new ControllableStore(database);
        racing.ready().get(5, TimeUnit.SECONDS);
        racing.fillOnClaim = player;
        KitsService racingService = new KitsService(config, racing, stubFactory(), scheduler, LOGGER,
                clock::get, command -> {
                    dispatched.add(command);
                    return true;
                });

        ClaimResult result = claimWith(racingService, player, "starter");

        assertEquals(ClaimOutcome.INVENTORY_FULL, result.outcome());
        assertEquals(0, player.countTag("starter:STONE_SWORD"));
        assertEquals(0, player.countTag("starter:APPLE"));
        assertEquals(36, player.countTag("junk"));
        assertTrue(dispatched.isEmpty());
        assertTrue(await(store.find(player.id(), "starter")).isEmpty(),
                "the persisted claim row was rolled back");
    }

    @Test
    void rollbackDatabaseFailureIsReportedAsErrorNotAsSuccess() throws Exception {
        ControllableStore rollbackFails = new ControllableStore(database);
        rollbackFails.ready().get(5, TimeUnit.SECONDS);
        rollbackFails.fillOnClaim = player;
        rollbackFails.failRevert = true;
        KitsService failingService = new KitsService(config, rollbackFails, stubFactory(), scheduler, LOGGER,
                clock::get, command -> {
                    dispatched.add(command);
                    return true;
                });

        ClaimResult result = claimWith(failingService, player, "starter");

        assertEquals(ClaimOutcome.ERROR, result.outcome(),
                "a failed rollback must report an error, never pretend the claim was cleanly denied");
        assertEquals(0, player.countTag("starter:STONE_SWORD"));
        assertEquals(36, player.countTag("junk"));
        assertTrue(dispatched.isEmpty());
    }

    // ---- command robustness ----------------------------------------------

    @Test
    void commandFailuresDoNotLoseItemsOrClaim() throws Exception {
        List<String> attempts = Collections.synchronizedList(new ArrayList<>());
        KitsService robust = new KitsService(config, store, stubFactory(), new TestScheduler(), LOGGER,
                clock::get, command -> {
                    attempts.add(command);
                    if (command.equals("cmd one")) {
                        throw new IllegalStateException("boom");
                    }
                    if (command.equals("cmd two Alice")) {
                        return false;
                    }
                    return true;
                });

        CompletableFuture<ClaimResult> future = robust.claim(player.player(), "commanding");
        ClaimResult result = future.get(5, TimeUnit.SECONDS);

        assertEquals(ClaimOutcome.CLAIMED, result.outcome());
        assertEquals(List.of("cmd one", "cmd two Alice", "Alice three"), attempts);
        assertEquals(1, player.countTag("commanding:EMERALD"));
        assertTrue(await(store.find(player.id(), "commanding")).isPresent());
    }

    // ---- concurrency ------------------------------------------------------

    @Test
    void concurrentDoubleClaimOnRealDatabaseGrantsExactlyOnce() throws Exception {
        database.close();
        ExecutorService dbPool = Executors.newFixedThreadPool(2);
        ExecutorService callers = Executors.newFixedThreadPool(2);
        DatabaseService asyncDatabase = new DatabaseService(
                dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler(dbPool));
        database = asyncDatabase;
        asyncDatabase.start();
        try {
            KitStore asyncStore = new KitStore(asyncDatabase);
            asyncStore.ready().get(5, TimeUnit.SECONDS);
            KitsService asyncService = new KitsService(config, asyncStore, stubFactory(), new TestScheduler(),
                    LOGGER, clock::get, command -> true);

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<ClaimResult>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(callers.submit(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    return asyncService.claim(player.player(), "daily").get(10, TimeUnit.SECONDS);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();

            Set<ClaimOutcome> outcomes = new HashSet<>();
            for (Future<ClaimResult> future : futures) {
                outcomes.add(future.get(15, TimeUnit.SECONDS).outcome());
            }
            assertEquals(Set.of(ClaimOutcome.CLAIMED, ClaimOutcome.COOLDOWN), outcomes);
            assertEquals(3, player.countTag("daily:APPLE"), "only one claim may grant items");
            assertTrue(await(asyncStore.find(player.id(), "daily")).isPresent());
        } finally {
            callers.shutdownNow();
            dbPool.shutdownNow();
        }
    }

    // ---- test seams -------------------------------------------------------

    /** Store double that can fail reads/writes or fill the inventory mid-write. */
    private static final class ControllableStore extends KitStore {

        boolean failFind;
        boolean failClaim;
        boolean failRevert;
        FakePlayer fillOnClaim;
        int claimCalls;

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
            claimCalls++;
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

    /** Entity tasks are queued so tests can prove live state waits for them. */
    private static final class QueueingEntityScheduler implements SparkleeScheduler {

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
            return List.copyOf(entityRequests);
        }
    }
}
