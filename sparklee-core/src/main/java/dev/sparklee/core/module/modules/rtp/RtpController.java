package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * Drives the RTP menus and every teleport: destination checks, cooldown
 * lookup (memory plus database), optional safe payment, warmup countdown with
 * action bar, capped asynchronous landing search, teleport, cooldown
 * persistence and /adminrtp edits.
 *
 * <p>Threading rule: every public method runs on the player's entity thread
 * (commands and inventory/move/damage listeners are dispatched there). Work
 * that leaves the entity thread hops back through
 * {@link SparkleeScheduler#executeForEntity}; chunk loading is asynchronous
 * and each landing-column scan runs on the column's region thread. Only plain
 * values and copied locations cross threads.
 */
public final class RtpController {

    public static final String PERM_USE = "sparklee.rtp.use";
    public static final String PERM_ADMIN = "sparklee.rtp.admin";
    public static final String PERM_BYPASS_COOLDOWN = "sparklee.rtp.bypass.cooldown";
    public static final String PERM_BYPASS_WARMUP = "sparklee.rtp.bypass.warmup";
    public static final String PERM_BYPASS_COST = "sparklee.rtp.bypass.cost";
    public static final String PERM_BYPASS_WORLDS = "sparklee.rtp.bypass.worlds";

    private enum Phase {
        STARTING,
        WARMING,
        SEARCHING,
        TELEPORTING
    }

    private record CooldownKey(UUID playerId, String destination) {
    }

    /** One teleport attempt from pre-checks through warmup, search and teleport. */
    private static final class Attempt {
        final UUID playerId;
        final Player player;
        final String playerName;
        final RtpState state;
        final Destination destination;
        final World world;
        final AtomicBoolean finished = new AtomicBoolean();
        final AtomicBoolean charged = new AtomicBoolean();
        final AtomicBoolean refunded = new AtomicBoolean();
        final AtomicReference<RtpWarmupScheduler.Handle> tick = new AtomicReference<>();
        volatile Phase phase = Phase.STARTING;
        volatile double cost;
        volatile String costText;
        volatile int totalTicks;
        volatile int elapsedTicks;
        volatile Location startLocation;
        volatile int searchTried;
        volatile SafetyInspector.Rules rules;
        volatile double centerX;
        volatile double centerZ;

        Attempt(Player player, RtpState state, Destination destination, World world) {
            this.player = player;
            this.playerId = player.getUniqueId();
            this.playerName = player.getName();
            this.state = state;
            this.destination = destination;
            this.world = world;
        }
    }

    private final Supplier<RtpState> states;
    private final RtpCooldowns store;
    private final EconomyService economy;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final RtpMenuView view;
    private final RtpWorldAccess worldAccess;
    private final RtpWarmupScheduler warmupScheduler;
    private final RtpAdminStore adminStore;
    private final LongSupplier now;
    private final Random random;

    private final Map<UUID, RtpMenuHolder> openMenus = new ConcurrentHashMap<>();
    private final Map<UUID, Attempt> active = new ConcurrentHashMap<>();
    private final Map<CooldownKey, Long> memoryCooldowns = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> busyAdmins = ConcurrentHashMap.newKeySet();

    public RtpController(
            Supplier<RtpState> states,
            RtpCooldowns store,
            EconomyService economy,
            SparkleeScheduler scheduler,
            Logger logger,
            RtpMenuView view,
            RtpWorldAccess worldAccess,
            RtpWarmupScheduler warmupScheduler,
            RtpAdminStore adminStore) {
        this(states, store, economy, scheduler, logger, view, worldAccess, warmupScheduler, adminStore,
                System::currentTimeMillis, new Random());
    }

    RtpController(
            Supplier<RtpState> states,
            RtpCooldowns store,
            EconomyService economy,
            SparkleeScheduler scheduler,
            Logger logger,
            RtpMenuView view,
            RtpWorldAccess worldAccess,
            RtpWarmupScheduler warmupScheduler,
            RtpAdminStore adminStore,
            LongSupplier now,
            Random random) {
        this.states = Objects.requireNonNull(states, "states");
        this.store = Objects.requireNonNull(store, "store");
        this.economy = economy;
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.view = Objects.requireNonNull(view, "view");
        this.worldAccess = Objects.requireNonNull(worldAccess, "worldAccess");
        this.warmupScheduler = Objects.requireNonNull(warmupScheduler, "warmupScheduler");
        this.adminStore = Objects.requireNonNull(adminStore, "adminStore");
        this.now = Objects.requireNonNull(now, "now");
        this.random = Objects.requireNonNull(random, "random");
    }

    // ---- opening menus -----------------------------------------------------

    /** Opens the destination menu after loading the player's cooldown rows asynchronously. */
    public void openMenu(Player player) {
        RtpState state = states.get();
        if (!player.hasPermission(PERM_USE)) {
            state.messages().send(player, "no-permission");
            play(state, player, state.config().settings().sounds().error());
            return;
        }
        if (worldBlocked(state, player)) {
            return;
        }
        UUID playerId = player.getUniqueId();
        List<Destination> destinations = new ArrayList<>(state.config().destinations().values());
        List<CompletableFuture<Optional<RtpCooldowns.Cooldown>>> lookups = new ArrayList<>(destinations.size());
        for (Destination destination : destinations) {
            lookups.add(store.find(playerId, destination.id()));
        }
        CompletableFuture<Void> all = CompletableFuture.allOf(lookups.toArray(CompletableFuture[]::new));
        all.whenComplete((ignored, error) -> runOnEntity(player, () -> {
            RtpState current = states.get();
            if (error != null) {
                failed("load cooldowns for the menu", playerId, error);
                current.messages().send(player, "cooldown-error");
                play(current, player, current.config().settings().sounds().error());
                return;
            }
            long nowMs = now.getAsLong();
            Map<String, Long> expires = new LinkedHashMap<>();
            for (int i = 0; i < destinations.size(); i++) {
                String destinationId = destinations.get(i).id();
                Optional<RtpCooldowns.Cooldown> row;
                try {
                    row = lookups.get(i).getNow(Optional.empty());
                } catch (RuntimeException ex) {
                    row = Optional.empty();
                }
                long dbExpiry = row.map(RtpCooldowns.Cooldown::expiresAt).orElse(0L);
                long memoryExpiry = memoryExpiry(playerId, destinationId, nowMs);
                long expiry = Math.max(dbExpiry, memoryExpiry);
                if (dbExpiry > nowMs) {
                    remember(playerId, destinationId, dbExpiry);
                }
                if (current.config().destinations().containsKey(destinationId)) {
                    expires.put(destinationId, expiry);
                }
            }
            show(player, RtpMenu.main(current, player, nowMs, expires));
        }));
    }

    /** Opens the /adminrtp destination list. */
    public void openAdmin(Player player) {
        RtpState state = states.get();
        if (!player.hasPermission(PERM_ADMIN)) {
            state.messages().send(player, "no-permission");
            play(state, player, state.config().settings().sounds().error());
            return;
        }
        show(player, RtpMenu.adminList(state));
    }

    private void show(Player player, RtpMenuModel model) {
        RtpMenuHolder holder;
        try {
            holder = view.open(player, model);
        } catch (Throwable ex) {
            failed("open menu", player.getUniqueId(), ex);
            RtpState state = states.get();
            state.messages().send(player, "error");
            play(state, player, state.config().settings().sounds().error());
            return;
        }
        if (holder != null) {
            openMenus.put(player.getUniqueId(), holder);
        }
    }

    private void closeMenu(Player player, RtpMenuHolder holder) {
        if (openMenus.remove(player.getUniqueId(), holder)) {
            player.closeInventory();
        }
    }

    // ---- teleporting -------------------------------------------------------

    /** Runs {@code /rtp <destination>} or a main-menu destination click. Call on the entity thread. */
    public void teleport(Player player, String destinationId) {
        RtpState state = states.get();
        String id = destinationId == null ? "" : destinationId.trim().toLowerCase(Locale.ROOT);
        Destination destination = state.config().destinations().get(id);
        if (destination == null) {
            state.messages().send(player, "unknown-destination", "destination", id);
            play(state, player, state.config().settings().sounds().error());
            return;
        }
        if (!accessible(state, player, destination)) {
            return;
        }
        startTeleport(player, state, destination);
    }

    /**
     * Checks everything that can be checked without loading data: use
     * permission, the player's current world, the destination switch, its
     * mapped world and any per-destination permission. Sends the matching
     * language message and error sound when something blocks the teleport.
     */
    private boolean accessible(RtpState state, Player player, Destination destination) {
        Messages messages = state.messages();
        String name = state.displayName(player, destination);
        String error = state.config().settings().sounds().error();
        if (!player.hasPermission(PERM_USE)) {
            messages.send(player, "no-permission");
            play(state, player, error);
            return false;
        }
        if (worldBlocked(state, player)) {
            return false;
        }
        if (!destination.enabled()) {
            messages.send(player, "destination-disabled", "destination", name);
            play(state, player, error);
            return false;
        }
        if (RtpConfig.isBlockedWorld(state.config(), destination.world())) {
            messages.send(player, "destination-world-blocked",
                    "destination", name, "world", destination.world());
            play(state, player, error);
            return false;
        }
        if (!destination.permission().isEmpty() && !player.hasPermission(destination.permission())) {
            messages.send(player, "destination-locked", "destination", name);
            play(state, player, error);
            return false;
        }
        return true;
    }

    /** Sends the world-blocked message when the player's current world is on the blocked list. */
    private boolean worldBlocked(RtpState state, Player player) {
        Location location = player.getLocation();
        World world = location == null ? null : location.getWorld();
        if (world == null || !RtpConfig.isBlockedWorld(state.config(), world.getName())) {
            return false;
        }
        if (player.hasPermission(PERM_BYPASS_WORLDS)) {
            return false;
        }
        state.messages().send(player, "world-blocked", "world", world.getName());
        play(state, player, state.config().settings().sounds().error());
        return true;
    }

    private void startTeleport(Player player, RtpState state, Destination destination) {
        UUID playerId = player.getUniqueId();
        Attempt existing = active.get(playerId);
        if (existing != null && !existing.finished.get()) {
            state.messages().send(player, "already-teleporting");
            return;
        }
        World world;
        try {
            world = worldAccess.world(destination.world());
        } catch (Throwable ex) {
            failed("resolve world '" + destination.world() + "'", playerId, ex);
            world = null;
        }
        if (world == null) {
            state.messages().send(player, "search.world-missing",
                    "destination", state.displayName(player, destination), "world", destination.world());
            play(state, player, state.config().settings().sounds().error());
            return;
        }
        boolean needsPay = destination.cost() > 0d && !player.hasPermission(PERM_BYPASS_COST);
        if (needsPay && !economyAvailable()) {
            state.messages().send(player, "economy-unavailable",
                    "destination", state.displayName(player, destination),
                    "cost", RtpTime.plainMoney(destination.cost()));
            play(state, player, state.config().settings().sounds().error());
            return;
        }
        Attempt attempt = new Attempt(player, state, destination, world);
        active.put(playerId, attempt);
        prepare(attempt);
    }

    /** Step 1: cooldown lookup (skipped when the destination has no cooldown or the player bypasses it). */
    private void prepare(Attempt attempt) {
        if (attempt.finished.get()) {
            return;
        }
        int cooldownSeconds = attempt.destination.effectiveCooldownSeconds(attempt.state.config().settings());
        boolean checkCooldown = cooldownSeconds > 0 && !attempt.player.hasPermission(PERM_BYPASS_COOLDOWN);
        if (!checkCooldown) {
            chargeAndContinue(attempt);
            return;
        }
        store.find(attempt.playerId, attempt.destination.id()).whenComplete((row, error) ->
                runOnEntity(attempt, () -> {
                    if (attempt.finished.get()) {
                        return;
                    }
                    if (unwrap(error) != null) {
                        failed("check cooldown", attempt.playerId, error);
                        failAttempt(attempt, "cooldown-error", null, "error", false);
                        return;
                    }
                    long nowMs = now.getAsLong();
                    long dbExpiry = row == null ? 0L : row.map(RtpCooldowns.Cooldown::expiresAt).orElse(0L);
                    long memoryExpiry = memoryExpiry(attempt.playerId, attempt.destination.id(), nowMs);
                    long expiry = Math.max(dbExpiry, memoryExpiry);
                    if (expiry > nowMs) {
                        remember(attempt.playerId, attempt.destination.id(), expiry);
                        failAttempt(attempt, "cooldown", new String[] {
                                "destination", attempt.state.displayName(attempt.player, attempt.destination),
                                "time", RtpTime.format(expiry - nowMs)}, "error", false);
                        return;
                    }
                    chargeAndContinue(attempt);
                }));
    }

    /** Step 2: optional economy charge; the cost is refunded on every failure or cancellation. */
    private void chargeAndContinue(Attempt attempt) {
        if (attempt.finished.get()) {
            return;
        }
        Player player = attempt.player;
        RtpState state = attempt.state;
        Destination destination = attempt.destination;
        boolean needsPay = destination.cost() > 0d && !player.hasPermission(PERM_BYPASS_COST);
        if (!needsPay) {
            startWarmupOrSearch(attempt);
            return;
        }
        if (!economyAvailable()) {
            failAttempt(attempt, "economy-unavailable", new String[] {
                    "destination", state.displayName(player, destination),
                    "cost", RtpTime.plainMoney(destination.cost())}, "error", false);
            return;
        }
        attempt.cost = destination.cost();
        attempt.costText = economy.format(destination.cost());
        UUID playerId = player.getUniqueId();
        String playerName = player.getName();
        economy.balance(playerId, playerName).whenComplete((balance, balanceError) ->
                runOnEntity(attempt, () -> {
                    if (attempt.finished.get()) {
                        return;
                    }
                    if (balanceError != null) {
                        failed("check balance", playerId, balanceError);
                        failAttempt(attempt, "payment-failed", null, "error", false);
                        return;
                    }
                    double current = balance == null ? 0d : balance;
                    if (current + 1e-9 < attempt.cost) {
                        failAttempt(attempt, "insufficient-funds", new String[] {
                                "destination", state.displayName(player, destination),
                                "cost", attempt.costText,
                                "balance", economy.format(current)}, "error", false);
                        return;
                    }
                    economy.withdraw(playerId, playerName, attempt.cost).whenComplete((paid, payError) ->
                            runOnEntity(attempt, () -> {
                                if (payError != null || !Boolean.TRUE.equals(paid)) {
                                    if (payError != null) {
                                        failed("withdraw teleport cost", playerId, payError);
                                    }
                                    failAttempt(attempt, "payment-failed", null, "error", false);
                                    return;
                                }
                                attempt.charged.set(true);
                                if (attempt.finished.get()) {
                                    // Quit or module disable raced with the payment: give it back.
                                    refund(attempt);
                                    return;
                                }
                                startWarmupOrSearch(attempt);
                            }));
                }));
    }

    /** Step 3: warmup countdown when configured, otherwise straight to the landing search. */
    private void startWarmupOrSearch(Attempt attempt) {
        if (attempt.finished.get()) {
            return;
        }
        Player player = attempt.player;
        RtpState state = attempt.state;
        int warmupSeconds = attempt.destination.effectiveWarmupSeconds(state.config().settings());
        if (warmupSeconds > 0 && !player.hasPermission(PERM_BYPASS_WARMUP)) {
            attempt.phase = Phase.WARMING;
            attempt.totalTicks = warmupSeconds * 20;
            attempt.elapsedTicks = 0;
            Location start = player.getLocation();
            attempt.startLocation = start == null ? null : start.clone();
            state.messages().send(player, "warmup.start",
                    "destination", state.displayName(player, attempt.destination),
                    "seconds", String.valueOf(warmupSeconds));
            play(state, player, state.config().settings().sounds().tick());
            sendWarmupActionBar(attempt, warmupSeconds);
            scheduleWarmupTick(attempt);
        } else {
            beginSearch(attempt);
        }
    }

    private void sendWarmupActionBar(Attempt attempt, int secondsLeft) {
        RtpState state = attempt.state;
        Component bar = state.messages().renderTemplate(attempt.player,
                state.config().settings().warmupActionBar(),
                "seconds", String.valueOf(secondsLeft),
                "destination", state.displayName(attempt.player, attempt.destination));
        attempt.player.sendActionBar(bar);
    }

    private void scheduleWarmupTick(Attempt attempt) {
        if (attempt.finished.get() || attempt.phase != Phase.WARMING) {
            return;
        }
        int remainingTicks = attempt.totalTicks - attempt.elapsedTicks;
        long delay = Math.max(1L, Math.min(20L, remainingTicks));
        RtpWarmupScheduler.Handle handle;
        try {
            handle = warmupScheduler.schedule(attempt.player, () -> onWarmupTick(attempt),
                    () -> onWarmupRetired(attempt), delay);
        } catch (Throwable ex) {
            failed("schedule warmup", attempt.playerId, ex);
            onWarmupRetired(attempt);
            return;
        }
        if (handle == null) {
            onWarmupRetired(attempt);
            return;
        }
        attempt.tick.set(handle);
        if (attempt.finished.get() || attempt.phase != Phase.WARMING) {
            RtpWarmupScheduler.Handle stale = attempt.tick.getAndSet(null);
            if (stale != null) {
                stale.cancel();
            }
        }
    }

    /** One warmup second elapsed on the entity thread. */
    private void onWarmupTick(Attempt attempt) {
        if (attempt.finished.get() || attempt.phase != Phase.WARMING) {
            return;
        }
        attempt.tick.set(null);
        int remainingTicks = attempt.totalTicks - attempt.elapsedTicks;
        long step = Math.max(1L, Math.min(20L, remainingTicks));
        attempt.elapsedTicks += (int) step;
        int secondsLeft = (attempt.totalTicks - attempt.elapsedTicks) / 20;
        if (secondsLeft <= 0) {
            beginSearch(attempt);
            return;
        }
        RtpState state = attempt.state;
        play(state, attempt.player, state.config().settings().sounds().tick());
        sendWarmupActionBar(attempt, secondsLeft);
        scheduleWarmupTick(attempt);
    }

    private void onWarmupRetired(Attempt attempt) {
        cancelWarmup(attempt, null);
    }

    /** Warms up may be cancelled by movement; keeps the attempt untouched otherwise. */
    public void handleMove(Player player, Location from, Location to) {
        Attempt attempt = active.get(player.getUniqueId());
        if (attempt == null || attempt.finished.get() || attempt.phase != Phase.WARMING
                || from == null || to == null) {
            return;
        }
        RtpConfig.Settings settings = attempt.state.config().settings();
        if (!settings.cancelOnMove()) {
            return;
        }
        World fromWorld = from.getWorld();
        World toWorld = to.getWorld();
        if (fromWorld == null || toWorld == null) {
            return;
        }
        if (!fromWorld.equals(toWorld) || from.distanceSquared(to) > settings.moveTolerance() * settings.moveTolerance()) {
            cancelWarmup(attempt, "warmup.cancelled-move");
        }
    }

    /** Warmup may be cancelled by damage. */
    public void handleDamage(Player player) {
        Attempt attempt = active.get(player.getUniqueId());
        if (attempt == null || attempt.finished.get() || attempt.phase != Phase.WARMING) {
            return;
        }
        if (attempt.state.config().settings().cancelOnDamage()) {
            cancelWarmup(attempt, "warmup.cancelled-damage");
        }
    }

    /** Player left or was removed: abort silently and refund any charge. */
    public void handleQuit(Player player) {
        UUID playerId = player.getUniqueId();
        openMenus.remove(playerId);
        busyAdmins.remove(playerId);
        Attempt attempt = active.get(playerId);
        if (attempt != null) {
            cancelWarmup(attempt, null);
        }
    }

    /** Cancels an active warmup, tells the player why and refunds a charged cost. */
    private void cancelWarmup(Attempt attempt, String messageKey) {
        if (!finish(attempt)) {
            return;
        }
        if (messageKey != null && attempt.player.isOnline()) {
            attempt.state.messages().send(attempt.player, messageKey);
            play(attempt.state, attempt.player, attempt.state.config().settings().sounds().cancel());
        }
        refund(attempt);
    }

    /** Marks the attempt terminal exactly once, removes it and cancels any pending warmup tick. */
    private boolean finish(Attempt attempt) {
        if (!attempt.finished.compareAndSet(false, true)) {
            return false;
        }
        active.remove(attempt.playerId, attempt);
        RtpWarmupScheduler.Handle handle = attempt.tick.getAndSet(null);
        if (handle != null) {
            try {
                handle.cancel();
            } catch (Throwable ignored) {
                // Already cancelled or retired.
            }
        }
        return true;
    }

    /** Ends the attempt with a language message, an optional sound and an optional refund. */
    private void failAttempt(Attempt attempt, String messageKey, String[] placeholders,
            String sound, boolean refund) {
        if (!finish(attempt)) {
            return;
        }
        if (attempt.player.isOnline()) {
            if (messageKey != null) {
                attempt.state.messages().send(attempt.player, messageKey,
                        placeholders == null ? new String[0] : placeholders);
            }
            play(attempt.state, attempt.player, sound(attempt.state, sound));
        }
        if (refund) {
            refund(attempt);
        }
    }

    /** Refunds a charged teleport cost exactly once. */
    private void refund(Attempt attempt) {
        if (attempt.cost <= 0d || !attempt.charged.get()) {
            return;
        }
        if (!attempt.refunded.compareAndSet(false, true)) {
            return;
        }
        if (!economyAvailable()) {
            failed("refund teleport cost: no active economy provider", attempt.playerId, null);
            notifyRefundFailed(attempt);
            return;
        }
        try {
            economy.deposit(attempt.playerId, attempt.playerName, attempt.cost).whenComplete((done, error) -> {
                if (error != null || !Boolean.TRUE.equals(done)) {
                    failed("refund teleport cost", attempt.playerId,
                            error == null ? new IllegalStateException("economy deposit returned false") : error);
                    scheduler.executeForEntity(attempt.player, () -> notifyRefundFailed(attempt));
                }
            });
        } catch (Throwable ex) {
            failed("refund teleport cost", attempt.playerId, ex);
            notifyRefundFailed(attempt);
        }
    }

    private void notifyRefundFailed(Attempt attempt) {
        if (attempt.player.isOnline()) {
            attempt.state.messages().send(attempt.player, "cost.refund-failed");
        }
    }

    // ---- landing search ----------------------------------------------------

    /** Step 4: tries at most {@code settings.search-attempts} random columns. */
    private void beginSearch(Attempt attempt) {
        if (attempt.finished.get()) {
            return;
        }
        attempt.phase = Phase.SEARCHING;
        attempt.searchTried = 0;
        attempt.rules = attempt.state.rules();
        Location center = null;
        try {
            center = worldAccess.center(attempt.world, attempt.destination);
        } catch (Throwable ex) {
            failed("resolve search center", attempt.playerId, ex);
        }
        attempt.centerX = center == null ? 0d : center.getX();
        attempt.centerZ = center == null ? 0d : center.getZ();
        searchNext(attempt);
    }

    private int[] randomSpot(Attempt attempt) {
        double min = attempt.destination.minRadius();
        double max = attempt.destination.maxRadius();
        double angle = random.nextDouble() * Math.PI * 2d;
        double minSq = min * min;
        double maxSq = max * max;
        double distance = Math.sqrt(minSq + random.nextDouble() * (maxSq - minSq));
        int x = (int) Math.floor(attempt.centerX + Math.cos(angle) * distance);
        int z = (int) Math.floor(attempt.centerZ + Math.sin(angle) * distance);
        return new int[] {x, z};
    }

    private void searchNext(Attempt attempt) {
        if (attempt.finished.get()) {
            return;
        }
        int limit = attempt.state.config().settings().searchAttempts();
        if (attempt.searchTried >= limit) {
            failAttempt(attempt, "search.failed", new String[] {
                    "destination", attempt.state.displayName(attempt.player, attempt.destination),
                    "attempts", String.valueOf(attempt.searchTried)}, "error", true);
            return;
        }
        attempt.searchTried++;
        int[] position = randomSpot(attempt);
        int x = position[0];
        int z = position[1];
        CompletableFuture<Boolean> ready;
        try {
            ready = worldAccess.chunkReady(attempt.world, x >> 4, z >> 4);
        } catch (Throwable ex) {
            logger.log(Level.FINE, "rtp: chunk load request failed, trying another spot", ex);
            ready = CompletableFuture.failedFuture(ex);
        }
        if (ready == null) {
            ready = CompletableFuture.completedFuture(false);
        }
        ready.whenComplete((ok, chunkError) -> {
            if (attempt.finished.get()) {
                return;
            }
            if (chunkError != null || !Boolean.TRUE.equals(ok)) {
                runOnEntity(attempt, () -> searchNext(attempt));
                return;
            }
            try {
                worldAccess.runAt(new Location(attempt.world, x, 0, z), () -> scanColumn(attempt, x, z));
            } catch (Throwable ex) {
                logger.log(Level.FINE, "rtp: region scan task rejected, trying another spot", ex);
                runOnEntity(attempt, () -> searchNext(attempt));
            }
        });
    }

    /** Runs on the region thread owning the column; the world is read synchronously only here. */
    private void scanColumn(Attempt attempt, int x, int z) {
        Optional<SafetyInspector.Spot> found = Optional.empty();
        if (!attempt.finished.get()) {
            try {
                found = worldAccess.findSpot(attempt.world, x, z, attempt.rules);
            } catch (Throwable ex) {
                logger.log(Level.FINE, "rtp: column scan failed, trying another spot", ex);
            }
        }
        Optional<SafetyInspector.Spot> spot = found == null ? Optional.empty() : found;
        runOnEntity(attempt, () -> {
            if (attempt.finished.get()) {
                return;
            }
            if (spot.isPresent()) {
                teleportToSpot(attempt, spot.get());
            } else {
                searchNext(attempt);
            }
        });
    }

    private void teleportToSpot(Attempt attempt, SafetyInspector.Spot spot) {
        attempt.phase = Phase.TELEPORTING;
        Location current = attempt.player.getLocation();
        float yaw = current == null ? 0f : current.getYaw();
        float pitch = current == null ? 0f : current.getPitch();
        Location target = new Location(attempt.world, spot.x() + 0.5d, spot.y(), spot.z() + 0.5d, yaw, pitch);
        CompletableFuture<Boolean> teleport;
        try {
            teleport = attempt.player.teleportAsync(target);
        } catch (Throwable ex) {
            teleport = CompletableFuture.failedFuture(ex);
        }
        if (teleport == null) {
            teleport = CompletableFuture.completedFuture(false);
        }
        teleport.whenComplete((moved, error) -> {
            if (attempt.finished.get()) {
                return;
            }
            boolean accepted;
            try {
                accepted = scheduler.executeForEntity(attempt.player, () -> {
                    if (attempt.finished.get()) {
                        return;
                    }
                    if (error != null || !Boolean.TRUE.equals(moved)) {
                        if (error != null) {
                            failed("teleport", attempt.playerId, error);
                        }
                        failAttempt(attempt, "teleport.failed", new String[] {
                                "destination", attempt.state.displayName(attempt.player, attempt.destination)},
                                "error", true);
                        return;
                    }
                    onTeleportSuccess(attempt);
                });
            } catch (Throwable ex) {
                failed("continue after teleport", attempt.playerId, ex);
                accepted = false;
            }
            if (!accepted && (error != null || !Boolean.TRUE.equals(moved))) {
                // Player left before the failed teleport result arrived: clean up and refund.
                if (finish(attempt)) {
                    refund(attempt);
                }
            }
        });
    }

    private void onTeleportSuccess(Attempt attempt) {
        if (!finish(attempt)) {
            return;
        }
        RtpState state = attempt.state;
        Player player = attempt.player;
        Destination destination = attempt.destination;
        state.messages().send(player, "teleport.success", "destination", state.displayName(player, destination));
        play(state, player, state.config().settings().sounds().teleport());
        if (attempt.charged.get() && attempt.costText != null) {
            state.messages().send(player, "cost.charged", "cost", attempt.costText);
        }
        int cooldownSeconds = destination.effectiveCooldownSeconds(state.config().settings());
        if (cooldownSeconds > 0 && !player.hasPermission(PERM_BYPASS_COOLDOWN)) {
            long expiresAt = now.getAsLong() + cooldownSeconds * 1000L;
            remember(attempt.playerId, destination.id(), expiresAt);
            try {
                store.set(attempt.playerId, attempt.playerName, destination.id(), expiresAt)
                        .whenComplete((ignored, error) -> {
                            if (error != null) {
                                logger.log(Level.WARNING, "rtp: could not save cooldown for player "
                                        + attempt.playerId + " and destination '" + destination.id()
                                        + "'; it stays enforced in memory until restart", unwrap(error));
                            }
                        });
            } catch (Throwable ex) {
                logger.log(Level.WARNING, "rtp: could not schedule cooldown save for player "
                        + attempt.playerId, ex);
            }
        }
    }

    // ---- cooldown memory ---------------------------------------------------

    private long memoryExpiry(UUID playerId, String destination, long nowMs) {
        CooldownKey key = new CooldownKey(playerId, destination);
        Long expiry = memoryCooldowns.get(key);
        if (expiry == null) {
            return 0L;
        }
        if (expiry <= nowMs) {
            memoryCooldowns.remove(key, expiry);
            return 0L;
        }
        return expiry;
    }

    private void remember(UUID playerId, String destination, long expiry) {
        CooldownKey key = new CooldownKey(playerId, destination);
        memoryCooldowns.merge(key, expiry, Math::max);
    }

    // ---- clicks and closes ------------------------------------------------

    /** Routes a click in an RTP menu. Call on the player's entity thread; only top-inventory slots reach here. */
    public void handleClick(Player player, RtpMenuHolder holder, int rawSlot, ClickType click) {
        RtpState state = states.get();
        RtpMenuModel model = holder.model();
        RtpMenuModel.Entry entry = model.entryAt(rawSlot);
        if (entry == null) {
            return;
        }
        switch (model.type()) {
            case MAIN -> {
                if (entry.kind() == RtpMenuModel.Kind.DESTINATION && entry.destinationId() != null) {
                    clickMain(player, holder, entry.destinationId(), state);
                }
            }
            case ADMIN_LIST -> {
                if (entry.kind() == RtpMenuModel.Kind.DESTINATION && entry.destinationId() != null) {
                    clickAdminList(player, entry.destinationId(), state);
                }
            }
            case ADMIN_EDIT -> clickAdminEdit(player, holder, entry, click, state);
        }
    }

    private void clickMain(Player player, RtpMenuHolder holder, String destinationId, RtpState state) {
        Destination destination = state.config().destinations().get(destinationId);
        if (destination == null) {
            openMenu(player);
            return;
        }
        if (!accessible(state, player, destination)) {
            return;
        }
        closeMenu(player, holder);
        startTeleport(player, state, destination);
    }

    private void clickAdminList(Player player, String destinationId, RtpState state) {
        if (!player.hasPermission(PERM_ADMIN)) {
            state.messages().send(player, "no-permission");
            play(state, player, state.config().settings().sounds().error());
            return;
        }
        Destination destination = state.config().destinations().get(destinationId);
        if (destination == null) {
            show(player, RtpMenu.adminList(state));
            return;
        }
        show(player, RtpMenu.adminEdit(state, destination));
    }

    private void clickAdminEdit(Player player, RtpMenuHolder holder, RtpMenuModel.Entry entry, ClickType click,
            RtpState state) {
        if (!player.hasPermission(PERM_ADMIN)) {
            state.messages().send(player, "no-permission");
            play(state, player, state.config().settings().sounds().error());
            return;
        }
        String destinationId = holder.model().destinationId();
        Destination destination = destinationId == null
                ? null
                : state.config().destinations().get(destinationId);
        if (destination == null) {
            show(player, RtpMenu.adminList(state));
            return;
        }
        RtpConfig.AdminConfig admin = state.config().admin();
        boolean right = click != null && click.isRightClick();
        switch (entry.kind()) {
            case TOGGLE -> applyAdmin(player, holder, destination.withEnabled(!destination.enabled()), state);
            case MIN_RADIUS -> {
                long raw = right
                        ? (long) destination.minRadius() + admin.minRadius().step()
                        : (long) destination.minRadius() - admin.minRadius().step();
                int value = (int) Math.max(0L, Math.min(RtpConfig.MAX_RADIUS, raw));
                if (value > destination.maxRadius()) {
                    adminError(player, state, "admin.min-too-large",
                            "max_radius", String.valueOf(destination.maxRadius()));
                    return;
                }
                applyAdmin(player, holder, destination.withMinRadius(value), state);
            }
            case MAX_RADIUS -> {
                long raw = right
                        ? (long) destination.maxRadius() + admin.maxRadius().step()
                        : (long) destination.maxRadius() - admin.maxRadius().step();
                int value = (int) Math.max(0L, Math.min(RtpConfig.MAX_RADIUS, raw));
                if (value < destination.minRadius()) {
                    adminError(player, state, "admin.max-too-small",
                            "min_radius", String.valueOf(destination.minRadius()));
                    return;
                }
                applyAdmin(player, holder, destination.withMaxRadius(value), state);
            }
            case COOLDOWN -> {
                long current = destination.effectiveCooldownSeconds(state.config().settings());
                long raw = right ? current + admin.cooldown().step() : current - admin.cooldown().step();
                int value = (int) Math.max(0L, Math.min(RtpConfig.MAX_COOLDOWN_SECONDS, raw));
                applyAdmin(player, holder, destination.withCooldownSeconds(value), state);
            }
            case BACK -> show(player, RtpMenu.adminList(state));
            default -> {
                // Fillers do nothing.
            }
        }
    }

    private void adminError(Player player, RtpState state, String key, String placeholder, String value) {
        state.messages().send(player, key, placeholder, value);
        play(state, player, state.config().settings().sounds().error());
    }

    /**
     * Saves one admin edit instantly: the YAML write runs asynchronously, then
     * the module state is rebuilt from disk and the edit screen is refreshed.
     * Nothing is swapped when the write or the rebuilt config is invalid.
     */
    private void applyAdmin(Player player, RtpMenuHolder holder, Destination updated, RtpState state) {
        UUID playerId = player.getUniqueId();
        if (!busyAdmins.add(playerId)) {
            return;
        }
        String updatedName = state.displayName(player, updated);
        CompletableFuture<Void> write;
        try {
            write = adminStore.write(updated);
        } catch (Throwable ex) {
            write = CompletableFuture.failedFuture(ex);
        }
        if (write == null) {
            write = CompletableFuture.completedFuture(null);
        }
        write.whenComplete((ignored, writeError) -> scheduler.executeForEntity(player, () -> {
            busyAdmins.remove(playerId);
            Throwable failure = unwrap(writeError);
            if (failure == null) {
                try {
                    adminStore.refresh();
                } catch (Throwable ex) {
                    failure = ex;
                }
            }
            RtpState current = states.get();
            if (failure != null) {
                failed("save admin settings for destination '" + updated.id() + "'", playerId, failure);
                current.messages().send(player, "admin.save-failed", "reason", reason(failure));
                play(current, player, current.config().settings().sounds().error());
            } else {
                current.messages().send(player, "admin.updated", "destination", updatedName);
                play(current, player, current.config().settings().sounds().click());
            }
            if (openMenus.get(playerId) == holder && holder.model().type() == RtpMenuModel.Type.ADMIN_EDIT) {
                Destination fresh = current.config().destinations().get(updated.id());
                if (fresh != null) {
                    show(player, RtpMenu.adminEdit(current, fresh));
                } else {
                    show(player, RtpMenu.adminList(current));
                }
            }
        }));
    }

    /** Drops the tracked menu when its inventory closes. Call on the player's entity thread. */
    public void handleClose(Player player, RtpMenuHolder holder) {
        if (!holder.markClosing()) {
            return;
        }
        openMenus.remove(player.getUniqueId(), holder);
    }

    /** Cancels every active attempt, refunds charged costs and forgets memory state on module disable. */
    public void deactivate() {
        for (Attempt attempt : List.copyOf(active.values())) {
            if (finish(attempt)) {
                refund(attempt);
            }
        }
        active.clear();
        openMenus.clear();
        busyAdmins.clear();
        memoryCooldowns.clear();
    }

    // ---- diagnostics for listeners and tests -------------------------------

    /** Whether the player currently has a tracked RTP menu open. */
    boolean isOpen(UUID playerId) {
        return openMenus.containsKey(playerId);
    }

    /** Whether the player is in the warmup countdown (used by the move listener to avoid needless work). */
    public boolean isWarmingUp(UUID playerId) {
        Attempt attempt = active.get(playerId);
        return attempt != null && !attempt.finished.get() && attempt.phase == Phase.WARMING;
    }

    /** Number of teleport attempts currently in flight, warmup or search. */
    int activeAttempts() {
        return active.size();
    }

    // ---- plumbing ----------------------------------------------------------

    /** Runs {@code task} on the player's entity thread; cleans up and refunds if the player is already gone. */
    private void runOnEntity(Player player, Runnable task) {
        boolean accepted;
        try {
            accepted = scheduler.executeForEntity(player, task);
        } catch (Throwable ex) {
            failed("schedule entity task", player.getUniqueId(), ex);
            accepted = false;
        }
        if (!accepted) {
            Attempt attempt = active.get(player.getUniqueId());
            if (attempt != null) {
                cancelWarmup(attempt, null);
            }
        }
    }

    private void runOnEntity(Attempt attempt, Runnable task) {
        if (attempt.finished.get()) {
            return;
        }
        boolean accepted;
        try {
            accepted = scheduler.executeForEntity(attempt.player, task);
        } catch (Throwable ex) {
            failed("schedule entity task", attempt.playerId, ex);
            accepted = false;
        }
        if (!accepted) {
            cancelWarmup(attempt, null);
        }
    }

    private boolean economyAvailable() {
        return economy != null && economy.available();
    }

    private String sound(RtpState state, String key) {
        if (key == null) {
            return null;
        }
        RtpConfig.Sounds sounds = state.config().settings().sounds();
        return switch (key) {
            case "error" -> sounds.error();
            case "cancel" -> sounds.cancel();
            case "tick" -> sounds.tick();
            case "teleport" -> sounds.teleport();
            case "click" -> sounds.click();
            default -> null;
        };
    }

    private void play(RtpState state, Player player, String soundName) {
        if (soundName == null || soundName.isBlank() || Bukkit.getServer() == null) {
            return;
        }
        try {
            Sound sound = Sound.valueOf(soundName);
            Location location = player.getLocation();
            if (sound != null && location != null) {
                player.playSound(location, sound, 1.0f, 1.0f);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Unknown sounds are silent; sounds are cosmetic.
        }
    }

    private void failed(String action, UUID playerId, Throwable error) {
        if (error == null) {
            logger.warning("rtp: " + action + " failed for player " + playerId);
        } else {
            logger.log(Level.WARNING, "rtp: " + action + " failed for player " + playerId, unwrap(error));
        }
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while ((current instanceof java.util.concurrent.CompletionException || current instanceof ExecutionException)
                && current.getCause() != null && depth++ < 8) {
            current = current.getCause();
        }
        return current;
    }

    private static String reason(Throwable error) {
        Throwable cause = unwrap(error);
        if (cause == null) {
            return "unknown error";
        }
        return cause.getMessage() == null || cause.getMessage().isBlank()
                ? cause.getClass().getSimpleName()
                : cause.getMessage();
    }
}
