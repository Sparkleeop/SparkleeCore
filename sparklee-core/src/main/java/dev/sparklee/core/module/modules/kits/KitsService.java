package dev.sparklee.core.module.modules.kits;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * Kit claim logic. Database work stays async; permission, inventory-space and
 * item checks, item grants and console commands run on the player's entity
 * thread through the scheduler facade, which works on Paper and Folia.
 *
 * <p>A claim is written to the database before any item is granted, and the
 * write is conditional so concurrent claims cannot both win. If the database
 * write fails, nothing is granted and the state stays unchanged; if the
 * inventory changed while the write was in flight, the write is rolled back
 * and nothing is granted either. Only plain values cross threads.
 */
public final class KitsService {

    public enum ClaimOutcome {
        CLAIMED, NOT_FOUND, NO_PERMISSION, ONE_TIME_CLAIMED, COOLDOWN, INVENTORY_FULL, CHANGED, ERROR
    }

    /**
     * Result of a claim attempt.
     *
     * @param outcome                  what happened
     * @param kit                      configured kit, or null for NOT_FOUND
     * @param cooldownRemainingMillis remaining cooldown when outcome is COOLDOWN
     * @param requested                the requested kit id/name as supplied by the player
     */
    public record ClaimResult(ClaimOutcome outcome, KitDefinition kit, long cooldownRemainingMillis, String requested) {
    }

    /** Loaded claim rows and the current time, used to build a menu or list. */
    public record Snapshot(List<KitClaim> claims, long now) {
    }

    /** Runs a console command; returns the command's boolean result. */
    @FunctionalInterface
    public interface ConsoleCommands {
        boolean dispatch(String command);
    }

    private final KitsConfig config;
    private final KitStore store;
    private final KitItemFactory itemFactory;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final LongSupplier clock;
    private final ConsoleCommands consoleCommands;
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
                command -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command));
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
        this.config = Objects.requireNonNull(config, "config");
        this.store = Objects.requireNonNull(store, "store");
        this.itemFactory = Objects.requireNonNull(itemFactory, "itemFactory");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.consoleCommands = Objects.requireNonNull(consoleCommands, "consoleCommands");
    }

    public KitsConfig config() {
        return config;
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
        KitDefinition kit = config.find(requested).orElse(null);
        if (kit == null) {
            return CompletableFuture.completedFuture(
                    new ClaimResult(ClaimOutcome.NOT_FOUND, null, 0, requested));
        }
        if (!hasClaimPermission(player, kit)) {
            return CompletableFuture.completedFuture(
                    new ClaimResult(ClaimOutcome.NO_PERMISSION, kit, 0, requested));
        }
        UUID playerId = player.getUniqueId();
        String key = playerId + ":" + kit.id();
        return enqueue(key, kit, () -> doClaim(player, playerId, kit, requested));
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
            Player player, UUID playerId, KitDefinition kit, String requested) {
        CompletableFuture<ClaimResult> result = new CompletableFuture<>();
        String playerName = truncateName(player.getName(), playerId);
        store.find(playerId, kit.id()).whenComplete((found, error) -> {
            if (error != null) {
                logger.log(Level.WARNING,
                        "kits: could not read claim state for " + playerName + " kit '" + kit.id() + "'", error);
                result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
                return;
            }
            KitClaim previous = found.orElse(null);
            if (previous != null && kit.oneTime()) {
                result.complete(new ClaimResult(ClaimOutcome.ONE_TIME_CLAIMED, kit, 0, requested));
                return;
            }
            long now = clock.getAsLong();
            long remaining = previous == null ? 0 : KitMenu.remainingMillis(kit, previous.claimedAt(), now);
            if (remaining > 0) {
                result.complete(new ClaimResult(ClaimOutcome.COOLDOWN, kit, remaining, requested));
                return;
            }
            runOnEntity(player,
                    () -> precheckAndWrite(
                            player, playerId, playerName, kit, previous, now, requested, result),
                    () -> result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested)));
        });
        return result;
    }

    /** Entity-thread precheck and conditional database write. */
    private void precheckAndWrite(
            Player player,
            UUID playerId,
            String playerName,
            KitDefinition kit,
            KitClaim previous,
            long now,
            String requested,
            CompletableFuture<ClaimResult> result) {
        try {
            if (!hasClaimPermission(player, kit)) {
                result.complete(new ClaimResult(ClaimOutcome.NO_PERMISSION, kit, 0, requested));
                return;
            }
            List<ItemStack> items;
            try {
                items = itemFactory.create(kit, player);
            } catch (RuntimeException ex) {
                logger.log(Level.WARNING,
                        "kits: cannot build items for kit '" + kit.id() + "'", ex);
                result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
                return;
            }
            if (!KitInventoryUtil.canFitAll(player.getInventory(), items)) {
                result.complete(new ClaimResult(ClaimOutcome.INVENTORY_FULL, kit, 0, requested));
                return;
            }
            long threshold = kit.oneTime() ? Long.MIN_VALUE : now - kit.cooldownMillis();
            store.claim(playerId, playerName, kit.id(), now, threshold).whenComplete((won, error) -> {
                if (error != null) {
                    logger.log(Level.WARNING,
                            "kits: could not persist claim for " + playerName + " kit '" + kit.id() + "'", error);
                    result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
                    return;
                }
                if (!Boolean.TRUE.equals(won)) {
                    result.complete(new ClaimResult(ClaimOutcome.CHANGED, kit, 0, requested));
                    return;
                }
                runOnEntity(player,
                        () -> finishClaim(player, playerId, playerName, kit, previous, now, requested, result),
                        () -> rollback(playerId, playerName, kit, previous, now, requested,
                                ClaimOutcome.ERROR, result));
            });
        } catch (Throwable ex) {
            logger.log(Level.WARNING,
                    "kits: claim precheck failed for " + playerName + " kit '" + kit.id() + "'", ex);
            result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
        }
    }

    /** Entity-thread grant and command execution after the claim was persisted. */
    private void finishClaim(
            Player player,
            UUID playerId,
            String playerName,
            KitDefinition kit,
            KitClaim previous,
            long writtenAt,
            String requested,
            CompletableFuture<ClaimResult> result) {
        try {
            if (!hasClaimPermission(player, kit)) {
                rollback(playerId, playerName, kit, previous, writtenAt, requested,
                        ClaimOutcome.NO_PERMISSION, result);
                return;
            }
            List<ItemStack> items;
            try {
                items = itemFactory.create(kit, player);
            } catch (RuntimeException ex) {
                logger.log(Level.WARNING,
                        "kits: cannot build items for kit '" + kit.id() + "'", ex);
                rollback(playerId, playerName, kit, previous, writtenAt, requested,
                        ClaimOutcome.ERROR, result);
                return;
            }
            if (!KitInventoryUtil.grantAll(player.getInventory(), items)) {
                rollback(playerId, playerName, kit, previous, writtenAt, requested,
                        ClaimOutcome.INVENTORY_FULL, result);
                return;
            }
            runCommands(player, kit);
            result.complete(new ClaimResult(ClaimOutcome.CLAIMED, kit, 0, requested));
        } catch (Throwable ex) {
            logger.log(Level.WARNING,
                    "kits: claim delivery failed for " + playerName + " kit '" + kit.id() + "'", ex);
            rollback(playerId, playerName, kit, previous, writtenAt, requested,
                    ClaimOutcome.ERROR, result);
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
            CompletableFuture<ClaimResult> result) {
        store.revert(playerId, playerName, kit.id(), writtenAt, previous).whenComplete((restored, error) -> {
            if (error != null) {
                logger.log(Level.WARNING,
                        "kits: could not roll back claim for " + playerName + " kit '" + kit.id() + "'", error);
                result.complete(new ClaimResult(ClaimOutcome.ERROR, kit, 0, requested));
                return;
            } else if (!Boolean.TRUE.equals(restored)) {
                logger.warning("kits: claim state for " + playerName + " kit '" + kit.id()
                        + "' changed while rolling back");
            }
            result.complete(new ClaimResult(outcome, kit, 0, requested));
        });
    }

    /** Runs configured console commands on the entity thread, best effort. */
    private void runCommands(Player player, KitDefinition kit) {
        if (kit.commands().isEmpty()) {
            return;
        }
        String playerName = player.getName() == null ? "" : player.getName();
        for (String template : kit.commands()) {
            String command = template.replace("<player>", playerName).replace("%player%", playerName);
            try {
                if (!consoleCommands.dispatch(command)) {
                    logger.warning("kits: console command for kit '" + kit.id() + "' returned false: " + command);
                }
            } catch (Throwable ex) {
                logger.log(Level.WARNING,
                        "kits: console command failed for kit '" + kit.id() + "': " + command, ex);
            }
        }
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
