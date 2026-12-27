package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.Objects;
import org.bukkit.entity.Player;

/**
 * Schedules the warmup countdown on the player's entity thread. Production
 * delegates to {@link SparkleeScheduler#scheduleForEntityDelayed}; tests
 * supply a manual scheduler so each countdown second can be fired on demand.
 */
public interface RtpWarmupScheduler {

    /** Handle that cancels the scheduled tick. */
    interface Handle {
        void cancel();
    }

    /**
     * Runs {@code task} on the player's entity thread after {@code delayTicks},
     * or {@code retired} when the player is removed before then.
     */
    Handle schedule(Player player, Runnable task, Runnable retired, long delayTicks);

    /** Production scheduler on top of the scheduler facade. */
    static RtpWarmupScheduler bukkit(SparkleeScheduler scheduler) {
        Objects.requireNonNull(scheduler, "scheduler");
        return (player, task, retired, delayTicks) -> {
            ScheduledTask scheduled = scheduler.scheduleForEntityDelayed(player, task, retired, delayTicks);
            if (scheduled == null) {
                // The player was already removed; let the caller clean up now.
                retired.run();
                return () -> {
                };
            }
            return scheduled::cancel;
        };
    }
}
