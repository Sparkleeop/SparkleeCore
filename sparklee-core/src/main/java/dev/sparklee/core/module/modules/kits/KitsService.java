package dev.sparklee.core.module.modules.kits;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Kit claim logic. Database work stays async; permission, requirement,
 * inventory-space and item checks, item grants, payments and actions run on
 * the player's entity thread through the scheduler facade, which works on
 * Paper and Folia.
 *
 * <p>A claim is written to the database before any item is granted, and the
 * write is conditional so concurrent claims cannot both win. If the database
 * write or delivery fails, nothing is granted, any charged price is refunded
 * and the state stays unchanged. Only plain values cross threads.
 */
public final class KitsService {

    public enum ClaimOutcome {
        CLAIMED, NOT_FOUND, NO_PERMISSION, ONE_TIME_CLAIMED, COOLDOWN, INVENTORY_FULL, CHANGED, ERROR,
        REQUIREMENT, PAYMENT_FAILED, NO_ECONOMY, SKIPPED
    }

    /**
     * Result of a claim attempt.
     *
     * @param outcome                  what happened
     * @param kit                      configured kit, or null for NOT_FOUND
     * @param cooldownRemainingMillis remaining cooldown when outcome is COOLDOWN
     * @param requested                the requested kit id/name as supplied by the player
     * @param detail                   failed requirement/custom message/payment detail, or empty
     * @param customMessage            whether {@code detail} is a configured message template to render
     */
    public record ClaimResult(
            ClaimOutcome outcome,
            KitDefinition kit,
            long cooldownRemainingMillis,
            String requested,
            String detail,
            boolean customMessage) {

        public ClaimResult(ClaimOutcome outcome, KitDefinition kit, long cooldownRemainingMillis, String requested) {
            this(outcome, kit, cooldownRemainingMillis, requested, "", false);
        }
    }

    /** Result of building a read-only preview of a kit. */
    public record PreviewResult(ClaimOutcome outcome, KitDefinition kit, List<ItemStack> items) {
    }

    /** Loaded claim rows and the current time, used to build a menu or list. */
    public record Snapshot(List<KitClaim> claims, long now) {
    }

    /** Runs a console command; returns the command's boolean result. */
    @FunctionalInterface
    public interface ConsoleCommands {
        boolean dispatch(String command);
    }

    /** Optional v2 collaborators; all may be null in legacy-only tests. */
    public record Extras(
            TextService text,
            EconomyService economy,
            Messages messages,
            KitActions.PlayerCommands playerCommands) {

        public static Extras builtIn() {
            return new Extras(null, null, null, (player, command) -> player.performCommand(command));
        }

        KitActions.PlayerCommands players() {
            return playerCommands == null ? (player, command) -> player.performCommand(command) : playerCommands;
        }
    }

    private volatile KitsConfig config;
    private final KitStore store;
    private final KitItemFactory itemFactory;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final LongSupplier clock;
    private final ConsoleCommands consoleCommands;
    private volatile Extras extras;
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final Object queueLock = new Object();
    private final Map<String, CompletableFuture<Void>> claimTails = new HashMap<>();

    public KitsService(
            KitsConfig config,
            KitStore store,
            KitItemFactory itemFactory,
            SparkleeScheduler scheduler,
            Logger logger) {
        this(config, store, itemFactory, scheduler, logger, System::currentTimeMillis,
                command -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command), Extras.builtIn());
    }

    /** Test seam with an injectable clock and console command runner. */
    KitsService(
            KitsConfig config,
            KitStore store,
            KitItemFactory itemFactory,
            SparkleeScheduler scheduler,
            Logger logger,
            LongSupplier clock,
            ConsoleCommands consoleCommands) {
        this(config, store, itemFactory, scheduler, logger, clock, consoleCommands, Extras.builtIn());
    }

    /** Full constructor with optional v2 collaborators. */
    public KitsService(
            KitsConfig config,
            KitStore store,
            KitItemFactory itemFactory,
            SparkleeScheduler scheduler,
            Logger logger,
            LongSupplier clock,
            ConsoleCommands consoleCommands,
            Extras extras) {
        this.config = Objects.requireNonNull(config, "config");
        this.store = Objects.requireNonNull(store, "store");
        this.itemFactory = Objects.requireNonNull(itemFactory, "itemFactory");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.consoleCommands = Objects.requireNonNull(consoleCommands, "consoleCommands");
        this.extras = extras == null ? Extras.builtIn() : extras;
    }

    public KitsConfig config() {
        return config;
    }

    /** Swaps the live configuration (used by reload, /kit edit, create and delete). */
    public void updateConfig(KitsConfig next) {
        this.config = Objects.requireNonNull(next, "config");
    }

    public KitItemFactory itemFactory() {
        return itemFactory;
    }

    public TextService textService() {
        return extras.text();
    }

    public EconomyService economy() {
        return extras.economy();
    }

    public Messages messages() {
        return extras.messages();
    }

    /** Swaps the text bundle/economy collaborators on reload, keeping the same store and scheduler. */
    public void updateExtras(Extras next) {
        this.extras = next == null ? Extras.builtIn() : next;
    }

    /** Runs a console command action/button through the injected console dispatcher. */
    public boolean dispatchConsole(String command) {
        return consoleCommands.dispatch(command);
    }

    /** Runs a player command action/button through the injected player dispatcher. */
    public boolean dispatchPlayerCommand(Player player, String command) {
        return extras.players().dispatch(player, command);
    }

    /** Stops scheduling entity work; persisted claim rows stay intact. */
    public void deactivate() {
        active.set(false);
    }

    public boolean isActive() {
        return active.get();
    }

    /** Whether {@code player} may claim {@code kit}: base use permission plus the kit's own node. */
    public static boolean hasClaimPermission(Player player, KitDefinition kit) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(kit, "kit");
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            return false;
        }
        return !kit.requiresPermission() || player.hasPermission(kit.permission());
    }

    /** Evaluates a kit's placeholder requirements against the player's current values. */
    public KitRequirements.Outcome checkRequirements(Player player, KitDefinition kit, boolean alreadyClaimed) {
        return KitRequirements.check(kit.requirements(), alreadyClaimed, player, extras.text());
    }

    /**
     * Resolves the display state for one kit in a menu. Requirements are
     * checked live; a failing one-time requirement or one-time kit shows the
     * dedicated requirements state.
     */
    public KitDisplayState displayState(Player player, KitDefinition kit, KitClaim previous, long now) {
        if (!hasClaimPermission(player, kit)) {
            return KitDisplayState.NO_PERMISSION;
        }
        if (previous != null && kit.oneTime()) {
            return KitDisplayState.ONE_TIME_CLAIMED;
        }
        if (previous != null && KitMenu.remainingMillis(kit, previous.claimedAt(), now) > 0) {
            return KitDisplayState.COOLDOWN;
        }
        if (!kit.requirements().isEmpty() && !checkRequirements(player, kit, previous != null).met()) {
            boolean oneTime = kit.oneTime()
                    || kit.requirements().stream().anyMatch(KitRequirement::oneTime);
            return oneTime ? KitDisplayState.ONE_TIME_REQUIREMENTS : KitDisplayState.DEFAULT;
        }
        return KitDisplayState.DEFAULT;
    }

    /** Loads this player's claim rows and the current clock reading. */
    public CompletableFuture<Snapshot> snapshot(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return store.listForPlayer(playerId).thenApply(claims -> new Snapshot(claims, clock.getAsLong()));
    }

    /** Clears stored claim/cooldown state for a player name or UUID and a kit id. */
    public CompletableFuture<Integer> reset(String playerNameOrId, String kitId) {
        return store.reset(playerNameOrId, kitId);
    }

    /**
     * Attempts to claim a kit for {@code player}. Safe to call from any thread;
     * all live player state is touched on the player's entity thread through
     * the scheduler. The future always completes with a {@link ClaimResult}.
     */
    public CompletableFuture<ClaimResult> claim(Player player, String requestedName) {
        Objects.requireNonNull(player, "player");
        String requested = requestedName == null ? "" : requestedName.trim();
        KitsConfig snapshot = this.config;
        KitDefinition kit = snapshot.find(requested).orElse(null);
        if (kit == null) {
            return CompletableFuture.completedFuture(
                    new ClaimResult(ClaimOutcome.NOT_FOUND, null, 0, requested));
        }
        if (!hasClaimPermission(player, kit)) {
            ClaimResult denied = new ClaimResult(ClaimOutcome.NO_PERMISSION, kit, 0, requested);
            scheduleErrorActions(player, kit);
            return CompletableFuture.completedFuture(denied);
        }
        UUID playerId = player.getUniqueId();
        String key = playerId + ":" + kit.id();
        return enqueue(key, kit, () -> doClaim(player, playerId, snapshot, kit, requested));
    }

    /**
     * Serializes claim attempts for the same player and kit in this server so
     * double clicks cannot race each other; the conditional SQL write still
     * guards against other servers sharing the database.
     */
    private CompletableFuture<ClaimResult> enqueue(
            String key, KitDefinition kit, Supplier<CompletableFuture<ClaimResult>> work) {
        CompletableFuture<ClaimResult> result = new CompletableFuture<>();
        CompletableFuture<Void> next = new CompletableFuture<>();
        CompletableFuture<Void> tail;
        synchronized (queueLock) {
            tail = claimTails.getOrDefault(key, CompletableFuture.completedFuture(null));
            claimTails.put(key, next);
        }
        tail.whenComplete((ignored, tailError) -> {
            CompletableFuture<ClaimResult> operation;
            try {
                operation = work.get();
            } catch (Throwable ex) {
                logger.log(Level.WARNING, "kits: claim setup failed for kit '" + kit.id() + "'", ex);
                result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, kit.id()));
                finishQueueEntry(key, next);
                return;
            }
            operation.whenComplete((claimResult, error) -> {
                if (error != null) {
                    logger.log(Level.WARNING, "kits: claim failed for kit '" + kit.id() + "'", error);
                    result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, kit.id()));
                } else if (claimResult == null) {
                    result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, kit.id()));
                } else {
                    result.complete(claimResult);
                }
                finishQueueEntry(key, next);
            });
        });
        return result;
    }

    private void finishQueueEntry(String key, CompletableFuture<Void> next) {
        synchronized (queueLock) {
            if (claimTails.get(key) == next) {
                claimTails.remove(key);
            }
        }
        next.complete(null);
    }

    private CompletableFuture<ClaimResult> doClaim(
            Player player, UUID playerId, KitsConfig snapshot, KitDefinition kit, String requested) {
        CompletableFuture<ClaimResult> result = new CompletableFuture<>();
        String playerName = truncateName(player.getName(), playerId);
        store.find(playerId, kit.id()).whenComplete((found, error) -> {
            if (error != null) {
                logger.log(Level.WARNING,
                        "kits: could not read claim state for " + playerName + " kit '" + kit.id() + "'", error);
                fail(result, player, kit, new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested), true);
                return;
            }
            KitClaim previous = found.orElse(null);
            if (previous != null && kit.oneTime()) {
                fail(result, player, kit,
                        new ClaimResult(ClaimOutcome.ONE_TIME_CLAIMED, kit, 0, requested), true);
                return;
            }
            long now = clock.getAsLong();
            long remaining = previous == null ? 0 : KitMenu.remainingMillis(kit, previous.claimedAt(), now);
            if (remaining > 0) {
                fail(result, player, kit,
                        new ClaimResult(ClaimOutcome.COOLDOWN, kit, remaining, requested), true);
                return;
            }
            runOnEntity(player,
                    () -> precheckAndWrite(
                            player, playerId, playerName, snapshot, kit, previous, now, requested, result),
                    () -> fail(result, player, kit,
                            new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested), true));
        });
        return result;
    }

    /** Entity-thread precheck, optional payment, and conditional database write. */
    private void precheckAndWrite(
            Player player,
            UUID playerId,
            String playerName,
            KitsConfig snapshot,
            KitDefinition kit,
            KitClaim previous,
            long now,
            String requested,
            CompletableFuture<ClaimResult> result) {
        try {
            if (!hasClaimPermission(player, kit)) {
                denyNow(result, player, kit,
                        new ClaimResult(ClaimOutcome.NO_PERMISSION, kit, 0, requested));
                return;
            }
            KitRequirements.Outcome requirements = checkRequirements(player, kit, previous != null);
            if (!requirements.met()) {
                KitRequirement failed = requirements.failed();
                String custom = failed == null ? null : failed.message();
                boolean hasCustom = custom != null && !custom.isBlank();
                String detail = hasCustom ? custom
                        : (failed == null ? "" : failed.raw());
                denyNow(result, player, kit, new ClaimResult(ClaimOutcome.REQUIREMENT, kit, 0, requested,
                        detail, hasCustom));
                return;
            }
            List<ItemStack> items;
            try {
                items = itemFactory.create(kit, player);
            } catch (RuntimeException ex) {
                logger.log(Level.WARNING,
                        "kits: cannot build items for kit '" + kit.id() + "'", ex);
                denyNow(result, player, kit, new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
                return;
            }
            KitDelivery.Plan plan = KitDelivery.plan(
                    player.getInventory(), kit, items, snapshot.defaultDropOnFull());
            if (!KitDelivery.canDeliver(player.getInventory(), plan)) {
                denyNow(result, player, kit,
                        new ClaimResult(ClaimOutcome.INVENTORY_FULL, kit, 0, requested));
                return;
            }
            if (kit.price() > 0d) {
                payAndWrite(player, playerId, playerName, snapshot, kit, previous, now, requested, result);
            } else {
                writeClaim(player, playerId, playerName, snapshot, kit, previous, now, requested,
                        result, false);
            }
        } catch (Throwable ex) {
            logger.log(Level.WARNING,
                    "kits: claim precheck failed for " + playerName + " kit '" + kit.id() + "'", ex);
            denyNow(result, player, kit, new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
        }
    }

    /** Charges a priced kit, then continues with the conditional database write. */
    private void payAndWrite(
            Player player,
            UUID playerId,
            String playerName,
            KitsConfig snapshot,
            KitDefinition kit,
            KitClaim previous,
            long now,
            String requested,
            CompletableFuture<ClaimResult> result) {
        EconomyService economy = extras.economy();
        if (economy == null || !economy.available()) {
            denyNow(result, player, kit, new ClaimResult(ClaimOutcome.NO_ECONOMY, kit, 0, requested,
                    KitsAdminService.money(kit.price()), false));
            return;
        }
        economy.withdraw(playerId, playerName, kit.price()).whenComplete((paid, error) -> {
            if (error != null) {
                logger.log(Level.WARNING,
                        "kits: could not charge " + playerName + " for kit '" + kit.id() + "'", error);
                fail(result, player, kit, new ClaimResult(ClaimOutcome.PAYMENT_FAILED, kit, 0, requested,
                        KitsAdminService.money(kit.price()), false), true);
                return;
            }
            if (!Boolean.TRUE.equals(paid)) {
                fail(result, player, kit, new ClaimResult(ClaimOutcome.PAYMENT_FAILED, kit, 0, requested,
                        KitsAdminService.money(kit.price()), false), true);
                return;
            }
            writeClaim(player, playerId, playerName, snapshot, kit, previous, now, requested, result, true);
        });
    }

    private void writeClaim(
            Player player,
            UUID playerId,
            String playerName,
            KitsConfig snapshot,
            KitDefinition kit,
            KitClaim previous,
            long now,
            String requested,
            CompletableFuture<ClaimResult> result,
            boolean charged) {
        long threshold = kit.oneTime() ? Long.MIN_VALUE : now - kit.cooldownMillis();
        store.claim(playerId, playerName, kit.id(), now, threshold).whenComplete((won, error) -> {
            if (error != null) {
                logger.log(Level.WARNING,
                        "kits: could not persist claim for " + playerName + " kit '" + kit.id() + "'", error);
                refund(playerId, playerName, kit, charged, () ->
                        fail(result, player, kit, new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested), true));
                return;
            }
            if (!Boolean.TRUE.equals(won)) {
                refund(playerId, playerName, kit, charged, () ->
                        fail(result, player, kit, new ClaimResult(ClaimOutcome.CHANGED, kit, 0, requested), true));
                return;
            }
            runOnEntity(player,
                    () -> finishClaim(player, playerId, playerName, snapshot, kit, previous, now, requested,
                            result, charged),
                    () -> rollback(playerId, playerName, kit, previous, now, requested,
                            ClaimOutcome.ERROR, result, charged));
        });
    }

    /** Entity-thread grant and action execution after the claim was persisted. */
    private void finishClaim(
            Player player,
            UUID playerId,
            String playerName,
            KitsConfig snapshot,
            KitDefinition kit,
            KitClaim previous,
            long writtenAt,
            String requested,
            CompletableFuture<ClaimResult> result,
            boolean charged) {
        try {
            if (!hasClaimPermission(player, kit)) {
                rollback(playerId, playerName, kit, previous, writtenAt, requested,
                        ClaimOutcome.NO_PERMISSION, result, charged);
                return;
            }
            List<ItemStack> items;
            try {
                items = itemFactory.create(kit, player);
            } catch (RuntimeException ex) {
                logger.log(Level.WARNING,
                        "kits: cannot build items for kit '" + kit.id() + "'", ex);
                rollback(playerId, playerName, kit, previous, writtenAt, requested,
                        ClaimOutcome.ERROR, result, charged);
                return;
            }
            KitDelivery.Plan plan = KitDelivery.plan(
                    player.getInventory(), kit, items, snapshot.defaultDropOnFull());
            if (!KitDelivery.canDeliver(player.getInventory(), plan)) {
                rollback(playerId, playerName, kit, previous, writtenAt, requested,
                        ClaimOutcome.INVENTORY_FULL, result, charged);
                return;
            }
            if (!KitDelivery.apply(player, player.getInventory(), plan)) {
                ClaimOutcome outcome = plan.dropOnFull() ? ClaimOutcome.ERROR : ClaimOutcome.INVENTORY_FULL;
                rollback(playerId, playerName, kit, previous, writtenAt, requested, outcome, result, charged);
                return;
            }
            runCommands(player, kit);
            runClaimActions(player, kit);
            result.complete(new ClaimResult(ClaimOutcome.CLAIMED, kit, 0, requested));
        } catch (Throwable ex) {
            logger.log(Level.WARNING,
                    "kits: claim delivery failed for " + playerName + " kit '" + kit.id() + "'", ex);
            rollback(playerId, playerName, kit, previous, writtenAt, requested,
                    ClaimOutcome.ERROR, result, charged);
        }
    }

    private void rollback(
            UUID playerId,
            String playerName,
            KitDefinition kit,
            KitClaim previous,
            long writtenAt,
            String requested,
            ClaimOutcome outcome,
            CompletableFuture<ClaimResult> result,
            boolean charged) {
        store.revert(playerId, playerName, kit.id(), writtenAt, previous).whenComplete((restored, error) -> {
            if (error != null) {
                logger.log(Level.WARNING,
                        "kits: could not roll back claim for " + playerName + " kit '" + kit.id() + "'", error);
                refund(playerId, playerName, kit, charged, () -> completeRollbackFailure(
                        result, playerName, kit, outcome, requested));
                return;
            } else if (!Boolean.TRUE.equals(restored)) {
                logger.warning("kits: claim state for " + playerName + " kit '" + kit.id()
                        + "' changed while rolling back");
            }
            refund(playerId, playerName, kit, charged, () -> {
                Player player = Bukkit.getServer() == null ? null : Bukkit.getPlayer(playerId);
                ClaimResult failed = new ClaimResult(outcome, kit, 0, requested);
                if (player != null) {
                    fail(result, player, kit, failed, true);
                } else {
                    result.complete(failed);
                }
            });
        });
    }

    private void completeRollbackFailure(
            CompletableFuture<ClaimResult> result,
            String playerName,
            KitDefinition kit,
            ClaimOutcome outcome,
            String requested) {
        result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
    }

    /** Refunds a charged price, then runs {@code next} even when the refund fails. */
    private void refund(UUID playerId, String playerName, KitDefinition kit, boolean charged, Runnable next) {
        EconomyService economy = extras.economy();
        if (!charged || kit.price() <= 0d || economy == null) {
            next.run();
            return;
        }
        try {
            economy.deposit(playerId, playerName, kit.price()).whenComplete((done, error) -> {
                if (error != null) {
                    logger.log(Level.WARNING,
                            "kits: could not refund " + playerName + " for kit '" + kit.id() + "'", error);
                }
                next.run();
            });
        } catch (Throwable ex) {
            logger.log(Level.WARNING,
                    "kits: could not refund " + playerName + " for kit '" + kit.id() + "'", ex);
            next.run();
        }
    }

    /**
     * Grants a kit through the admin {@code /kit give} path: ignores
     * permission, cooldown, one-time state, requirements and price, and does
     * not write claim state. Still honors the kit's drop-on-full setting.
     */
    public CompletableFuture<ClaimResult> give(Player target, String requestedName) {
        Objects.requireNonNull(target, "target");
        String requested = requestedName == null ? "" : requestedName.trim();
        KitsConfig snapshot = this.config;
        KitDefinition kit = snapshot.find(requested).orElse(null);
        if (kit == null) {
            return CompletableFuture.completedFuture(
                    new ClaimResult(ClaimOutcome.NOT_FOUND, null, 0, requested));
        }
        CompletableFuture<ClaimResult> result = new CompletableFuture<>();
        runOnEntity(target, () -> {
            try {
                List<ItemStack> items = itemFactory.create(kit, target);
                KitDelivery.Plan plan = KitDelivery.plan(
                        target.getInventory(), kit, items, snapshot.defaultDropOnFull());
                if (!KitDelivery.canDeliver(target.getInventory(), plan)
                        || !KitDelivery.apply(target, target.getInventory(), plan)) {
                    ClaimOutcome outcome = plan.dropOnFull() ? ClaimOutcome.ERROR : ClaimOutcome.INVENTORY_FULL;
                    result.complete(new ClaimResult(outcome, kit, 0, requested));
                    return;
                }
                result.complete(new ClaimResult(ClaimOutcome.CLAIMED, kit, 0, requested));
            } catch (Throwable ex) {
                logger.log(Level.WARNING, "kits: give failed for kit '" + kit.id() + "'", ex);
                result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
            }
        }, () -> result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested)));
        return result;
    }

    /**
     * Builds a read-only preview of a kit for {@code player}. No claim state,
     * economy, inventory or actions are touched.
     */
    public CompletableFuture<PreviewResult> preview(Player player, String requestedName) {
        Objects.requireNonNull(player, "player");
        String requested = requestedName == null ? "" : requestedName.trim();
        KitDefinition kit = this.config.find(requested).orElse(null);
        if (kit == null) {
            return CompletableFuture.completedFuture(
                    new PreviewResult(ClaimOutcome.NOT_FOUND, null, List.of()));
        }
        if (!hasClaimPermission(player, kit)) {
            return CompletableFuture.completedFuture(
                    new PreviewResult(ClaimOutcome.NO_PERMISSION, kit, List.of()));
        }
        CompletableFuture<PreviewResult> result = new CompletableFuture<>();
        runOnEntity(player, () -> {
            try {
                List<ItemStack> items = itemFactory.create(kit, player);
                result.complete(new PreviewResult(ClaimOutcome.CLAIMED, kit, List.copyOf(items)));
            } catch (Throwable ex) {
                logger.log(Level.WARNING, "kits: preview failed for kit '" + kit.id() + "'", ex);
                result.complete(new PreviewResult(ClaimOutcome.ERROR, kit, List.of()));
            }
        }, () -> result.complete(new PreviewResult(ClaimOutcome.ERROR, kit, List.of())));
        return result;
    }

    /**
     * Delivers the configured first-join kit exactly once per player. The
     * marker row is written atomically before delivery, returning players and
     * players already marked are skipped, and a failed delivery removes the
     * fresh marker so the kit can be attempted on a later join.
     */
    public CompletableFuture<ClaimResult> deliverFirstJoin(Player player, String kitId) {
        Objects.requireNonNull(player, "player");
        CompletableFuture<ClaimResult> result = new CompletableFuture<>();
        KitsConfig snapshot = this.config;
        KitDefinition kit = snapshot.find(kitId).orElse(null);
        if (kit == null) {
            result.complete(new ClaimResult(ClaimOutcome.NOT_FOUND, null, 0, kitId == null ? "" : kitId));
            return result;
        }
        if (player.hasPlayedBefore()) {
            result.complete(new ClaimResult(ClaimOutcome.SKIPPED, kit, 0, kit.id()));
            return result;
        }
        UUID playerId = player.getUniqueId();
        String playerName = truncateName(player.getName(), playerId);
        long joinedAt = clock.getAsLong();
        store.hasFirstJoin(playerId).whenComplete((seen, readError) -> {
            if (readError != null) {
                logger.log(Level.WARNING,
                        "kits: could not read first-join state for " + playerName, readError);
                result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, kit.id()));
                return;
            }
            if (Boolean.TRUE.equals(seen)) {
                result.complete(new ClaimResult(ClaimOutcome.SKIPPED, kit, 0, kit.id()));
                return;
            }
            store.markFirstJoin(playerId, playerName, kit.id(), joinedAt).whenComplete((won, markError) -> {
                if (markError != null) {
                    logger.log(Level.WARNING,
                            "kits: could not persist first-join marker for " + playerName, markError);
                    result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, kit.id()));
                    return;
                }
                if (!Boolean.TRUE.equals(won)) {
                    result.complete(new ClaimResult(ClaimOutcome.SKIPPED, kit, 0, kit.id()));
                    return;
                }
                runOnEntity(player,
                        () -> deliverFirstJoinNow(player, playerId, playerName, snapshot, kit, joinedAt, result),
                        () -> revertFirstJoin(playerId, kit, joinedAt,
                                () -> result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, kit.id()))));
            });
        });
        return result;
    }

    private void deliverFirstJoinNow(
            Player player,
            UUID playerId,
            String playerName,
            KitsConfig snapshot,
            KitDefinition kit,
            long joinedAt,
            CompletableFuture<ClaimResult> result) {
        try {
            List<ItemStack> items = itemFactory.create(kit, player);
            KitDelivery.Plan plan = KitDelivery.plan(
                    player.getInventory(), kit, items, snapshot.defaultDropOnFull());
            if (!KitDelivery.canDeliver(player.getInventory(), plan)
                    || !KitDelivery.apply(player, player.getInventory(), plan)) {
                revertFirstJoin(playerId, kit, joinedAt, () -> result.complete(
                        new ClaimResult(ClaimOutcome.INVENTORY_FULL, kit, 0, kit.id())));
                return;
            }
            runCommands(player, kit);
            runClaimActions(player, kit);
            result.complete(new ClaimResult(ClaimOutcome.CLAIMED, kit, 0, kit.id()));
        } catch (Throwable ex) {
            logger.log(Level.WARNING,
                    "kits: first-join delivery failed for " + playerName + " kit '" + kit.id() + "'", ex);
            revertFirstJoin(playerId, kit, joinedAt,
                    () -> result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, kit.id())));
        }
    }

    private void revertFirstJoin(UUID playerId, KitDefinition kit, long joinedAt, Runnable next) {
        store.revertFirstJoin(playerId, kit.id(), joinedAt).whenComplete((ignored, error) -> {
            if (error != null) {
                logger.log(Level.WARNING,
                        "kits: could not clear failed first-join marker for kit '" + kit.id() + "'", error);
            }
            next.run();
        });
    }

    /** Runs configured legacy console commands on the entity thread, best effort. */
    private void runCommands(Player player, KitDefinition kit) {
        if (kit.commands().isEmpty()) {
            return;
        }
        String playerName = player.getName() == null ? "" : player.getName();
        for (String template : kit.commands()) {
            String command = KitActions.replacePlaceholders(template, playerName, KitsReplies.plainName(kit.name()),
                    kit.id());
            try {
                if (!consoleCommands.dispatch(command)) {
                    logger.warning("kits: console command for kit '" + kit.id() + "' returned false: " + command);
                }
            } catch (Throwable ex) {
                logger.log(Level.WARNING, "kits: console command failed for kit '" + kit.id() + "': " + command, ex);
            }
        }
    }

    private void runClaimActions(Player player, KitDefinition kit) {
        if (kit.claimActions().isEmpty()) {
            return;
        }
        KitActions.run(kit.claimActions(), player, kit, extras.messages(), consoleCommands,
                extras.players(), logger);
    }

    private void scheduleErrorActions(Player player, KitDefinition kit) {
        if (kit.errorActions().isEmpty()) {
            return;
        }
        runOnEntity(player,
                () -> KitActions.run(kit.errorActions(), player, kit, extras.messages(), consoleCommands,
                        extras.players(), logger),
                () -> {
                });
    }

    /** Completes a denied claim synchronously on the entity thread and runs error actions. */
    private void denyNow(CompletableFuture<ClaimResult> result, Player player, KitDefinition kit, ClaimResult denied) {
        if (!kit.errorActions().isEmpty()) {
            KitActions.run(kit.errorActions(), player, kit, extras.messages(), consoleCommands,
                    extras.players(), logger);
        }
        result.complete(denied);
    }

    /** Completes a denied claim from an async callback; error actions run on the entity thread. */
    private void fail(
            CompletableFuture<ClaimResult> result, Player player, KitDefinition kit, ClaimResult denied, boolean schedule) {
        if (!kit.errorActions().isEmpty()) {
            if (schedule) {
                scheduleErrorActions(player, kit);
            } else {
                KitActions.run(kit.errorActions(), player, kit, extras.messages(), consoleCommands,
                        extras.players(), logger);
            }
        }
        result.complete(denied);
    }

    private void runOnEntity(Player player, Runnable task, Runnable retired) {
        if (!active.get()) {
            retired.run();
            return;
        }
        boolean scheduled;
        try {
            scheduled = scheduler.executeForEntity(player, () -> {
                if (!active.get()) {
                    retired.run();
                    return;
                }
                try {
                    task.run();
                } catch (Throwable ex) {
                    logger.log(Level.WARNING, "kits: entity task failed", ex);
                    retired.run();
                }
            });
        } catch (Throwable ex) {
            logger.log(Level.WARNING, "kits: could not schedule entity task", ex);
            retired.run();
            return;
        }
        if (!scheduled) {
            retired.run();
        }
    }

    static String truncateName(String name, UUID fallback) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            value = fallback.toString();
        }
        return value.length() <= 64 ? value : value.substring(0, 64);
    }
}
