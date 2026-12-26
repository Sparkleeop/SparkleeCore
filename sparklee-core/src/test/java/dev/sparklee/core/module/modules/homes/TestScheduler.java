package dev.sparklee.core.module.modules.homes;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

/** Minimal scheduler double: async tasks run on the given executor, everything else is unused. */
final class TestScheduler implements SparkleeScheduler {

    private final Executor executor;

    TestScheduler() {
        this(Runnable::run);
    }

    TestScheduler(Executor executor) {
        this.executor = executor;
    }

    @Override
    public PlatformType platform() {
        return PlatformType.PAPER;
    }

    @Override
    public void executeGlobal(Runnable task) {
        throw new UnsupportedOperationException();
    }

    @Override
    public ScheduledTask scheduleGlobalDelayed(Runnable task, long delayTicks) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void executeAtLocation(Location location, Runnable task) {
        throw new UnsupportedOperationException();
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
