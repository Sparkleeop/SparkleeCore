package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Collection;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.bukkit.entity.Player;

/**
 * Throttled action-bar announcements. The throttle check is thread-safe and
 * players are only touched inside a scheduled global task, so calls from async
 * completion threads are safe on Paper and Folia.
 */
public final class ActionBarAnnouncer {

    private final AnnouncementSettings settings;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Supplier<Collection<? extends Player>> onlinePlayers;
    private final LongSupplier clock;
    private final AtomicLong lastSentAt = new AtomicLong(Long.MIN_VALUE / 2);

    public ActionBarAnnouncer(
            AnnouncementSettings settings,
            Messages messages,
            SparkleeScheduler scheduler,
            Supplier<Collection<? extends Player>> onlinePlayers,
            LongSupplier clock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.onlinePlayers = Objects.requireNonNull(onlinePlayers, "onlinePlayers");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ActionBarAnnouncer(
            AnnouncementSettings settings, Messages messages, SparkleeScheduler scheduler, LongSupplier clock) {
        this(settings, messages, scheduler,
                () -> org.bukkit.Bukkit.getServer() == null ? java.util.List.of()
                        : org.bukkit.Bukkit.getOnlinePlayers(), clock);
    }

    public boolean enabled() {
        return settings.actionBarEnabled();
    }

    /** Announces a new listing or sale, at most once per configured throttle window. */
    public void announce(String key, String... placeholders) {
        if (!enabled()) {
            return;
        }
        long now = clock.getAsLong();
        long window = settings.throttleSeconds() * 1000L;
        while (true) {
            long previous = lastSentAt.get();
            if (now - previous < window) {
                return;
            }
            if (lastSentAt.compareAndSet(previous, now)) {
                break;
            }
        }
        try {
            scheduler.executeGlobal(() -> {
                Collection<? extends Player> players = onlinePlayers.get();
                if (players == null || players.isEmpty()) {
                    return;
                }
                for (Player player : players) {
                    try {
                        player.sendActionBar(messages.get(player, key, placeholders));
                    } catch (Throwable ignored) {
                        // A retiring player must not break announcements for others.
                    }
                }
            });
        } catch (Throwable ignored) {
            // Announcement failure never affects auction state.
        }
    }
}
