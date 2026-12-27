package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.core.module.modules.economy.MoneyProvider;
import dev.sparklee.core.text.TextService;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.FakeWorld;
import dev.sparklee.core.testsupport.TestScheduler;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Shared fakes and builders for the RTP unit tests. */
final class RtpTestSupport {

    static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.rtp");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private RtpTestSupport() {
    }

    /** Writes {@code features/rtp.yml} with {@code body} (prefixed with enabled: true) and loads a state. */
    static RtpState state(Path pluginFolder, String body, EconomyServiceLike economy) throws IOException {
        Path features = pluginFolder.resolve("features");
        Files.createDirectories(features);
        Path file = features.resolve("rtp.yml");
        if (body != null) {
            String text = body.contains("enabled:") ? body : "enabled: true\n" + body;
            Files.writeString(file, text, StandardCharsets.UTF_8);
        }
        return rebuildState(pluginFolder, economy);
    }

    /** Re-reads the config file and a fresh language bundle from disk, like a reload does. */
    static RtpState rebuildState(Path pluginFolder, EconomyServiceLike economy) throws IOException {
        RtpConfig config = RtpConfig.loadOrCreate(pluginFolder.resolve("features/rtp.yml"));
        TextService text = new TextService(pluginFolder, LOGGER, "en");
        text.load();
        Function<Double, String> money = economy != null && economy.service().available()
                ? economy.service()::format
                : RtpTime::plainMoney;
        return new RtpState(config, text.bundle("rtp"), money);
    }

    /**
     * Test-side holder around the real shared {@code EconomyService} so tests
     * can publish or leave unavailable a provider without depending on the
     * economy module.
     */
    record EconomyServiceLike(dev.sparklee.core.module.modules.economy.EconomyService service) {
        static EconomyServiceLike of(FakeEconomy provider) {
            dev.sparklee.core.module.modules.economy.EconomyService service =
                    new dev.sparklee.core.module.modules.economy.EconomyService();
            service.publish(provider);
            return new EconomyServiceLike(service);
        }

        static EconomyServiceLike unavailable() {
            return new EconomyServiceLike(new dev.sparklee.core.module.modules.economy.EconomyService());
        }
    }

    // ---- fakes -------------------------------------------------------------

    static final class FakeMenuView implements RtpMenuView {
        record MenuOpen(Player player, RtpMenuModel model, RtpMenuHolder holder) {
        }

        final List<MenuOpen> openings = new ArrayList<>();

        @Override
        public RtpMenuHolder open(Player player, RtpMenuModel model) {
            RtpMenuHolder holder = new RtpMenuHolder(model);
            openings.add(new MenuOpen(player, model, holder));
            return holder;
        }

        MenuOpen last() {
            return openings.isEmpty() ? null : openings.get(openings.size() - 1);
        }
    }

    static final class FakeWarmupScheduler implements RtpWarmupScheduler {
        static final class Pending {
            final Player player;
            final Runnable task;
            final Runnable retired;
            final long delayTicks;
            boolean cancelled;
            boolean ran;

            Pending(Player player, Runnable task, Runnable retired, long delayTicks) {
                this.player = player;
                this.task = task;
                this.retired = retired;
                this.delayTicks = delayTicks;
            }
        }

        final List<Pending> all = new ArrayList<>();

        @Override
        public Handle schedule(Player player, Runnable task, Runnable retired, long delayTicks) {
            Pending pending = new Pending(player, task, retired, delayTicks);
            all.add(pending);
            return () -> pending.cancelled = true;
        }

        boolean hasPending() {
            return all.stream().anyMatch(p -> !p.cancelled && !p.ran);
        }

        Pending last() {
            return all.isEmpty() ? null : all.get(all.size() - 1);
        }

        int runNext() {
            Pending pending = all.stream().filter(p -> !p.cancelled && !p.ran).findFirst().orElse(null);
            if (pending == null) {
                return 0;
            }
            pending.ran = true;
            pending.task.run();
            return 1;
        }

        int runTicks(int count) {
            int ran = 0;
            for (int i = 0; i < count; i++) {
                ran += runNext();
            }
            return ran;
        }

        /** Fires the retired callback of the latest scheduled tick (player removed). */
        void fireRetired() {
            Pending pending = last();
            if (pending != null) {
                pending.retired.run();
            }
        }

        int scheduledCount() {
            return all.size();
        }

        int cancelledCount() {
            return (int) all.stream().filter(p -> p.cancelled).count();
        }
    }

    static final class FakeWorldAccess implements RtpWorldAccess {
        final Map<String, World> worlds = new LinkedHashMap<>();
        final Map<String, Location> spawns = new HashMap<>();
        final List<String> chunkRequests = new ArrayList<>();
        final List<int[]> scans = new ArrayList<>();
        final List<Location> runAtLocations = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        final List<String> scannedWorlds = new ArrayList<>();
        int findSpotCalls;
        int centerCalls;
        Function<int[], Optional<SafetyInspector.Spot>> spotLookup =
                position -> Optional.of(new SafetyInspector.Spot(position[0], 64, position[1]));
        IntFunction<CompletableFuture<Boolean>> chunkAnswer =
                index -> CompletableFuture.completedFuture(true);

        FakeWorldAccess addWorld(String name) {
            worlds.put(name, RtpTestSupport.world(name));
            return this;
        }

        @Override
        public World world(String name) {
            return worlds.get(name);
        }

        @Override
        public CompletableFuture<Boolean> chunkReady(World world, int chunkX, int chunkZ) {
            int index = chunkRequests.size();
            chunkRequests.add(world.getName() + "@" + chunkX + "," + chunkZ);
            events.add("chunk");
            return chunkAnswer.apply(index);
        }

        @Override
        public void runAt(Location location, Runnable task) {
            events.add("runAt");
            runAtLocations.add(location.clone());
            worlds.putIfAbsent(location.getWorld().getName(), location.getWorld());
            task.run();
        }

        @Override
        public Optional<SafetyInspector.Spot> findSpot(World world, int x, int z, SafetyInspector.Rules rules) {
            findSpotCalls++;
            scans.add(new int[] {x, z});
            scannedWorlds.add(world.getName());
            events.add("scan");
            Optional<SafetyInspector.Spot> found = spotLookup.apply(new int[] {x, z});
            return found == null ? Optional.empty() : found;
        }

        @Override
        public Location center(World world, Destination destination) {
            centerCalls++;
            if (destination.hasCustomCenter()) {
                return new Location(world, destination.centerX(), 0, destination.centerZ());
            }
            return spawns.getOrDefault(world.getName(), new Location(world, 0, 0, 0));
        }
    }

    static final class FakeEconomy implements MoneyProvider {
        String id = "test";
        double balanceValue;
        double withdrawnTotal;
        double depositedTotal;
        int balanceCalls;
        int withdrawCalls;
        int depositCalls;
        boolean failBalance;
        boolean failWithdraw;
        boolean failDeposit;
        boolean returnFalseWithdraw;
        boolean returnFalseDeposit;

        FakeEconomy balance(double amount) {
            this.balanceValue = amount;
            return this;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return "Fake RTP Economy";
        }

        @Override
        public String format(double amount) {
            return String.format(java.util.Locale.ROOT, "$%.2f", amount);
        }

        @Override
        public CompletableFuture<Double> balance(UUID account, String name) {
            balanceCalls++;
            if (failBalance) {
                return CompletableFuture.failedFuture(new IllegalStateException("balance backend down"));
            }
            return CompletableFuture.completedFuture(balanceValue);
        }

        @Override
        public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
            withdrawCalls++;
            if (failWithdraw) {
                return CompletableFuture.failedFuture(new IllegalStateException("withdraw backend down"));
            }
            if (returnFalseWithdraw || balanceValue + 1e-9 < amount) {
                return CompletableFuture.completedFuture(false);
            }
            balanceValue -= amount;
            withdrawnTotal += amount;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
            depositCalls++;
            if (failDeposit) {
                return CompletableFuture.failedFuture(new IllegalStateException("deposit backend down"));
            }
            if (returnFalseDeposit) {
                return CompletableFuture.completedFuture(false);
            }
            balanceValue += amount;
            depositedTotal += amount;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
            balanceValue = amount;
            return CompletableFuture.completedFuture(true);
        }
    }

    static final class MemoryStore implements RtpCooldowns {
        final Map<String, Cooldown> rows = new LinkedHashMap<>();
        int setCalls;
        int findCalls;
        boolean failFind;
        boolean failSet;

        private static String key(UUID playerId, String destination) {
            return playerId + "/" + destination;
        }

        void put(UUID playerId, String destination, String name, long expiresAt) {
            rows.put(key(playerId, destination), new Cooldown(playerId, destination, name, expiresAt));
        }

        @Override
        public String table() {
            return "sparklee_rtp_cooldowns";
        }

        @Override
        public CompletableFuture<Void> ready() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Optional<Cooldown>> find(UUID playerId, String destination) {
            findCalls++;
            if (failFind) {
                return CompletableFuture.failedFuture(new IllegalStateException("cooldown database down"));
            }
            return CompletableFuture.completedFuture(Optional.ofNullable(rows.get(key(playerId, destination))));
        }

        @Override
        public CompletableFuture<Map<String, Long>> findForPlayer(UUID playerId) {
            return find(playerId, "__all__").thenApply(ignored -> {
                Map<String, Long> out = new LinkedHashMap<>();
                for (Cooldown cooldown : rows.values()) {
                    if (cooldown.playerId().equals(playerId)) {
                        out.put(cooldown.destination(), cooldown.expiresAt());
                    }
                }
                return out;
            });
        }

        @Override
        public CompletableFuture<Void> set(UUID playerId, String playerName, String destination, long expiresAt) {
            setCalls++;
            if (failSet) {
                return CompletableFuture.failedFuture(new IllegalStateException("cooldown write failed"));
            }
            put(playerId, destination, playerName, expiresAt);
            return CompletableFuture.completedFuture(null);
        }
    }

    static final class FakeAdminStore implements RtpAdminStore {
        final List<Destination> writes = new ArrayList<>();
        int refreshes;
        boolean failWrite;
        boolean failRefresh;
        CompletableFuture<Void> pending;
        String writeError = "disk full";
        String refreshError = "bad config";

        @Override
        public CompletableFuture<Void> write(Destination updated) {
            writes.add(updated);
            if (pending != null) {
                return pending;
            }
            if (failWrite) {
                return CompletableFuture.failedFuture(new IllegalStateException(writeError));
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void refresh() throws Exception {
            refreshes++;
            if (failRefresh) {
                throw new IllegalStateException(refreshError);
            }
        }
    }

    /**
     * Strong references to fake worlds. {@code Location} only keeps a weak
     * reference to its world, so without pinning these a GC during a long test
     * run makes {@code Location.getWorld()} throw "World unloaded".
     */
    private static final List<World> PINNED_WORLDS = new ArrayList<>();

    /** Fake world pinned for the lifetime of the test JVM. */
    static World world(String name) {
        World world = FakeWorld.named(name);
        PINNED_WORLDS.add(world);
        return world;
    }

    /** Player with a world location, created through the shared fake player. */
    static FakePlayer player(String name, String worldName) {
        World world = world(worldName);
        return new FakePlayer(name).at(new Location(world, 0.5, 100, 0.5, 90f, 10f));
    }

    static TestScheduler inlineScheduler() {
        return new TestScheduler();
    }

    /** Everything one controller needs, wired to fakes and an in-memory cooldown store by default. */
    static final class Harness {
        final Path dir;
        final TestScheduler scheduler = new TestScheduler();
        final FakeMenuView view = new FakeMenuView();
        final FakeWorldAccess access = new FakeWorldAccess()
                .addWorld("world").addWorld("world_nether").addWorld("world_the_end");
        final FakeWarmupScheduler warmup = new FakeWarmupScheduler();
        final MemoryStore memoryStore = new MemoryStore();
        final FakeAdminStore adminStore = new FakeAdminStore();
        final AtomicReference<RtpState> stateRef = new AtomicReference<>();
        final AtomicLong clock = new AtomicLong(1_000_000L);

        RtpCooldowns store;
        RtpController controller;
        EconomyServiceLike economy;
        FakeEconomy provider;

        Harness(Path dir) {
            this.dir = dir;
        }

        Path configFile() {
            return dir.resolve("features/rtp.yml");
        }

        /** Loads state from {@code body}, resets all fakes and builds a controller. */
        RtpState start(String body, EconomyServiceLike economyLike) throws IOException {
            return start(body, economyLike, null);
        }

        RtpState start(String body, EconomyServiceLike economyLike, RtpCooldowns storeOverride) throws IOException {
            economy = economyLike;
            provider = economyLike == null
                    ? null
                    : economyLike.service().provider() instanceof FakeEconomy fake ? fake : null;
            RtpState state = RtpTestSupport.state(dir, body, economyLike);
            stateRef.set(state);
            store = storeOverride == null ? memoryStore : storeOverride;
            controller = build(adminStore, store);
            return state;
        }

        RtpController build(RtpAdminStore admin, RtpCooldowns cooldowns) {
            return new RtpController(stateRef::get, cooldowns,
                    economy == null ? null : economy.service(),
                    scheduler, LOGGER, view, access, warmup, admin, clock::get, new Random(12345L));
        }

        RtpState state() {
            return stateRef.get();
        }

        /** Rebuilds state from the current config file and swaps it, like a reload. */
        RtpState refreshState() throws IOException {
            RtpState fresh = RtpTestSupport.rebuildState(dir, economy);
            stateRef.set(fresh);
            return fresh;
        }

        /** A player with sparklee.rtp.use plus any extra permissions. */
        FakePlayer user(String name, String... extraPermissions) {
            FakePlayer player = RtpTestSupport.player(name, "world");
            player.grant(RtpController.PERM_USE);
            if (extraPermissions.length > 0) {
                player.grant(extraPermissions);
            }
            return player;
        }

        FakePlayer admin(String name) {
            return user(name, RtpController.PERM_ADMIN);
        }
    }
}
