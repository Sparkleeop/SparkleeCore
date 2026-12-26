package dev.sparklee.api.scheduler;

import dev.sparklee.api.PlatformType;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

/**
 * Thread-safe scheduling facade shared by Paper and Folia.
 *
 * <p>One facade, four modes. Pick the mode by <em>what the task touches</em>:
 *
 * <ul>
 *   <li><b>global</b> - server-wide state (broadcasts, economy totals, commands
 *       bookkeeping). Runs on Folia's global region thread, on Paper's main
 *       thread.</li>
 *   <li><b>region</b> - blocks, chunks and world state at a {@link Location}.
 *       Runs on the Folia region thread owning that location, on Paper's main
 *       thread.</li>
 *   <li><b>entity</b> - a single {@link Entity} (teleports, velocity, inventory
 *       of a player). Runs on the Folia thread owning that entity, on Paper's
 *       main thread.</li>
 *   <li><b>async</b> - blocking work that touches no live server state (files,
 *       databases, HTTP). Runs on a shared async pool on both platforms.</li>
 * </ul>
 *
 * <p>Rules that keep Folia happy:
 *
 * <ul>
 *   <li>Touch an entity only inside its entity task; touch a location only
 *       inside its region task; touch server-wide state only inside the
 *       global task. Use async only for work with no live server objects
 *       (ids, strings and copies are fine), then hop back with one of the
 *       other modes.</li>
 *   <li>Entity tasks may never run if the entity was removed first. The
 *       delayed/execute entity calls take a retired callback for cleanup that
 *       must happen either way, and {@link #executeForEntity} returns
 *       {@code false} in that case.</li>
 *   <li>Tick delays are in server ticks (20 per second) and must be at
 *       least 1.</li>
 * </ul>
 *
 * <p>All tasks are owned by the SparkleeCore plugin, so Folia cancels them
 * when the core plugin disables - extensions never register as Bukkit
 * plugins of their own.
 */
public interface SparkleeScheduler {

    PlatformType platform();

    /** Runs {@code task} on the global region thread as soon as possible. */
    void executeGlobal(Runnable task);

    /** Runs {@code task} on the global region thread after {@code delayTicks}. */
    ScheduledTask scheduleGlobalDelayed(Runnable task, long delayTicks);

    /** Runs {@code task} on the region thread owning {@code location}. */
    void executeAtLocation(Location location, Runnable task);

    /** Runs {@code task} on the region thread owning {@code location} after {@code delayTicks}. */
    ScheduledTask scheduleAtLocationDelayed(Location location, Runnable task, long delayTicks);

    /**
     * Runs {@code task} on the thread owning {@code entity}.
     *
     * @return {@code false} when the entity was already removed and {@code task} will not run
     */
    boolean executeForEntity(Entity entity, Runnable task);

    /**
     * Runs {@code task} on the thread owning {@code entity} after {@code delayTicks},
     * or {@code retired} when the entity is gone before the delay elapses.
     *
     * @return the scheduled task, or {@code null} when the entity was already removed
     */
    ScheduledTask scheduleForEntityDelayed(Entity entity, Runnable task, Runnable retired, long delayTicks);

    /** Runs {@code task} on an async pool thread. Touch no live server state here. */
    void executeAsync(Runnable task);

    /** Runs {@code task} on an async pool thread after the given delay. */
    ScheduledTask scheduleAsyncDelayed(Runnable task, long delay, TimeUnit unit);
}
