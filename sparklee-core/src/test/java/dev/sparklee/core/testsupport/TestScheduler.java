package dev.sparklee.core.testsupport;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

/**
 * Minimal scheduler double for unit tests: async work runs on the given
 * executor (inline by default), entity/global/location tasks run inline and
 * global delayed tasks are queued for explicit execution. Other scheduled
 * variants are not supported.
 */
public final class TestScheduler implements SparkleeScheduler {

    private final Executor executor;
    private final List<Location> atLocations = new ArrayList<>();
    private final List<DelayedGlobal> delayedGlobal = new ArrayList<>();

    public TestScheduler() {
        this(Runnable::run);
    }

    public TestScheduler(Executor executor) {
        this.executor = executor;
    }

    /** A global delayed task queued by the code under test. */
    public record DelayedGlobal(long delayTicks, Runnable task, ScheduledTask handle) {
    }

    @Override
    public PlatformType platform() {
        return PlatformType.PAPER;
    }

    @Override
    public void executeGlobal(Runnable task) {
        task.run();
    }

    @Override
    public ScheduledTask scheduleGlobalDelayed(Runnable task, long delayTicks) {
        Objects.requireNonNull(task, "task");
        if (delayTicks < 1) {
            throw new IllegalArgumentException("delayTicks must be at least 1, was " + delayTicks);
        }
        AtomicBoolean cancelled = new AtomicBoolean();
        ScheduledTask handle = (ScheduledTask) Proxy.newProxyInstance(
                ScheduledTask.class.getClassLoader(),
                new Class<?>[] {ScheduledTask.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "cancel" -> cancelled.getAndSet(true)
                            ? ScheduledTask.CancelledState.CANCELLED_ALREADY
                            : ScheduledTask.CancelledState.CANCELLED_BY_CALLER;
                    case "isCancelled" -> cancelled.get();
                    case "isRepeatingTask" -> false;
                    case "getExecutionState" -> cancelled.get()
                            ? ScheduledTask.ExecutionState.CANCELLED
                            : ScheduledTask.ExecutionState.IDLE;
                    case "toString" -> "TestSchedulerDelayed(" + delayTicks + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        delayedGlobal.add(new DelayedGlobal(delayTicks, task, handle));
        return handle;
    }

    /** Global delayed tasks currently queued, in scheduling order. */
    public List<DelayedGlobal> delayedGlobal() {
        return List.copyOf(delayedGlobal);
    }

    /**
     * Runs the global delayed tasks that are queued right now, in scheduling
     * order, skipping cancelled ones. Tasks scheduled while running stay queued
     * for a later call. Returns how many tasks ran.
     */
    public int runGlobalDelayed() {
        List<DelayedGlobal> due = new ArrayList<>(delayedGlobal);
        delayedGlobal.clear();
        int ran = 0;
        for (DelayedGlobal delayed : due) {
            if (!delayed.handle().isCancelled()) {
                delayed.task().run();
                ran++;
            }
        }
        return ran;
    }

    @Override
    public void executeAtLocation(Location location, Runnable task) {
        atLocations.add(location.clone());
        task.run();
    }

    /** Locations passed to {@link #executeAtLocation}, in call order. */
    public List<Location> atLocations() {
        return List.copyOf(atLocations);
    }

    @Override
    public ScheduledTask scheduleAtLocationDelayed(Location location, Runnable task, long delayTicks) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean executeForEntity(Entity entity, Runnable task) {
        task.run();
        return true;
    }

    @Override
    public ScheduledTask scheduleForEntityDelayed(Entity entity, Runnable task, Runnable retired, long delayTicks) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void executeAsync(Runnable task) {
        executor.execute(task);
    }

    @Override
    public ScheduledTask scheduleAsyncDelayed(Runnable task, long delay, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }
}
