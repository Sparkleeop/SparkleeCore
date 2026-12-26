package dev.sparklee.core.module.modules.lagclearer;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;

/**
 * Clears dropped item entities only, chunk by chunk on the region thread that
 * owns each chunk.
 *
 * <p>On Folia a world's entities cannot be scanned from the global thread, so
 * the global task only snapshots the loaded chunks. Each chunk is then cleared
 * by a region task scheduled at that chunk's location; non-item entities
 * (mobs, armor stands, item frames, experience orbs, ...) are never touched.
 */
public final class LagClearer {

    /** {@code items} dropped items removed, {@code chunks} loaded chunks scanned. */
    public record Result(int items, int chunks) {
    }

    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Supplier<? extends Collection<? extends World>> worlds;
    private final AtomicBoolean active = new AtomicBoolean(false);
    private volatile ScheduledTask nextTask;
    private volatile long intervalTicks;

    public LagClearer(SparkleeScheduler scheduler, Logger logger) {
        this(scheduler, logger, Bukkit::getWorlds);
    }

    /** Test seam: supplies worlds without needing a running server. */
    LagClearer(SparkleeScheduler scheduler, Logger logger,
            Supplier<? extends Collection<? extends World>> worlds) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
    }

    /**
     * Starts the automatic clearing loop. The first clear runs after
     * {@code intervalTicks}, and the next one is scheduled when it finishes.
     */
    public void start(long intervalTicks) {
        if (intervalTicks < 1) {
            throw new IllegalArgumentException("intervalTicks must be at least 1, was " + intervalTicks);
        }
        this.intervalTicks = intervalTicks;
        active.set(true);
        scheduleNext();
    }

    /** Stops the automatic loop and cancels the pending clear task. */
    public void stop() {
        active.set(false);
        ScheduledTask task = nextTask;
        nextTask = null;
        if (task != null) {
            task.cancel();
        }
    }

    /**
     * Clears every dropped item in every loaded chunk of every loaded world.
     * The chunk snapshot is taken on the global thread; each chunk's items are
     * removed on that chunk's region thread. {@code onCompletion} runs once
     * after the last chunk has been processed, on whichever thread finished it.
     */
    public void clear(Consumer<Result> onCompletion) {
        Objects.requireNonNull(onCompletion, "onCompletion");
        scheduler.executeGlobal(() -> beginClear(onCompletion));
    }

    private void beginClear(Consumer<Result> onCompletion) {
        List<Chunk> chunks = new ArrayList<>();
        for (World world : worlds.get()) {
            if (world == null) {
                continue;
            }
            for (Chunk chunk : world.getLoadedChunks()) {
                if (chunk != null) {
                    chunks.add(chunk);
                }
            }
        }
        if (chunks.isEmpty()) {
            onCompletion.accept(new Result(0, 0));
            return;
        }

        AtomicInteger remaining = new AtomicInteger(chunks.size());
        AtomicInteger cleared = new AtomicInteger();
        for (Chunk chunk : chunks) {
            int x = chunk.getX() << 4;
            int z = chunk.getZ() << 4;
            World world = chunk.getWorld();
            if (world == null) {
                chunkFinished(remaining, chunks.size(), cleared, onCompletion);
                continue;
            }
            Location location = new Location(world, x, 0, z);
            try {
                scheduler.executeAtLocation(location, () -> {
                    try {
                        for (Entity entity : chunk.getEntities()) {
                            // Dropped items only: never touch other entity types.
                            if (entity instanceof Item) {
                                entity.remove();
                                cleared.incrementAndGet();
                            }
                        }
                    } catch (RuntimeException ex) {
                        logger.log(Level.WARNING, "lagclearer: could not clear chunk " + x + "," + z
                                + " in world " + world.getName(), ex);
                    } finally {
                        chunkFinished(remaining, chunks.size(), cleared, onCompletion);
                    }
                });
            } catch (RuntimeException ex) {
                logger.log(Level.WARNING, "lagclearer: could not schedule region clear for chunk "
                        + x + "," + z + " in world " + world.getName(), ex);
                chunkFinished(remaining, chunks.size(), cleared, onCompletion);
            }
        }
    }

    private static void chunkFinished(AtomicInteger remaining, int totalChunks, AtomicInteger cleared,
            Consumer<Result> onCompletion) {
        if (remaining.decrementAndGet() == 0) {
            onCompletion.accept(new Result(cleared.get(), totalChunks));
        }
    }

    private void scheduleNext() {
        if (!active.get()) {
            return;
        }
        long delay = intervalTicks;
        ScheduledTask task = scheduler.scheduleGlobalDelayed(() -> {
            if (!active.get()) {
                return;
            }
            clear(result -> {
                if (!active.get()) {
                    return;
                }
                logger.info("lagclearer cleared " + result.items() + " dropped item(s) from "
                        + result.chunks() + " chunk(s)");
                scheduleNext();
            });
        }, delay);
        nextTask = task;
        if (!active.get() && task != null) {
            task.cancel();
        }
    }
}
