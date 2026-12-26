package dev.sparklee.core.scheduler;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

/**
 * {@link SparkleeScheduler} on top of Paper's threaded-region schedulers.
 *
 * <p>Those schedulers exist on plain Paper too, where every sync task simply
 * runs on the main thread and async tasks on the async pool. That is why one
 * facade - and one plugin jar - serves both platforms with no branching.
 * Platform detection only reports which server is underneath.
 */
public final class FoliaSchedulerFacade implements SparkleeScheduler {

    private final Plugin owner;
    private final PlatformType platform;
    private final Logger logger;

    public FoliaSchedulerFacade(Plugin owner, PlatformType platform, Logger logger) {
        this.owner = Objects.requireNonNull(owner, "owner");
        this.platform = Objects.requireNonNull(platform, "platform");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    @Override
    public PlatformType platform() {
        return platform;
    }

    @Override
    public void executeGlobal(Runnable task) {
        Objects.requireNonNull(task, "task");
        Bukkit.getGlobalRegionScheduler().execute(owner, task);
    }

    @Override
    public ScheduledTask scheduleGlobalDelayed(Runnable task, long delayTicks) {
        Objects.requireNonNull(task, "task");
        requireDelay(delayTicks);
        return Bukkit.getGlobalRegionScheduler().runDelayed(owner, scheduled -> task.run(), delayTicks);
    }

    @Override
    public void executeAtLocation(Location location, Runnable task) {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(task, "task");
        if (location.getWorld() == null) {
            throw new IllegalArgumentException("location has no world: " + location);
        }
        Bukkit.getRegionScheduler().execute(owner, location, task);
    }

    @Override
    public ScheduledTask scheduleAtLocationDelayed(Location location, Runnable task, long delayTicks) {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(task, "task");
        requireDelay(delayTicks);
        if (location.getWorld() == null) {
            throw new IllegalArgumentException("location has no world: " + location);
        }
        return Bukkit.getRegionScheduler().runDelayed(owner, location, scheduled -> task.run(), delayTicks);
    }

    @Override
    public boolean executeForEntity(Entity entity, Runnable task) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(task, "task");
        // Capture the type now: the retirement callback runs later and must
        // not depend on reading a removed entity.
        String entityType = String.valueOf(entity.getType());
        return entity.getScheduler().execute(
                owner,
                task,
                () -> logger.warning("entity task dropped, entity already removed: " + entityType),
                1L);
    }

    @Override
    public ScheduledTask scheduleForEntityDelayed(
            Entity entity, Runnable task, Runnable retired, long delayTicks) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(retired, "retired");
        requireDelay(delayTicks);
        return entity.getScheduler().runDelayed(owner, scheduled -> task.run(), retired, delayTicks);
    }

    @Override
    public void executeAsync(Runnable task) {
        Objects.requireNonNull(task, "task");
        Bukkit.getAsyncScheduler().runNow(owner, scheduled -> task.run());
    }

    @Override
    public ScheduledTask scheduleAsyncDelayed(Runnable task, long delay, TimeUnit unit) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(unit, "unit");
        if (delay < 0) {
            throw new IllegalArgumentException("delay must not be negative: " + delay);
        }
        return Bukkit.getAsyncScheduler().runDelayed(owner, scheduled -> task.run(), delay, unit);
    }

    private static void requireDelay(long delayTicks) {
        if (delayTicks < 1) {
            throw new IllegalArgumentException("delayTicks must be at least 1, was " + delayTicks);
        }
    }
}
