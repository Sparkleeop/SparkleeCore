package dev.sparklee.core.module.modules.homes;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Drives the {@code /homes} chest menu: opening it from an async home list,
 * routing clicks, saving through the banner, teleporting through a freshly
 * re-read home, and cleaning up when the menu closes.
 *
 * <p>Database calls are async. Every reply, inventory open/close and teleport
 * happens back on the player's entity thread through the scheduler facade,
 * which is what Folia requires. Only plain values cross threads.
 */
public final class HomesMenuController {

    private static final int RESULT_LIMIT = -1;
    private static final int RESULT_EXISTS = -2;

    private final HomesConfig config;
    private final HomeStore store;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final HomesMenuView view;
    private final Function<String, World> worlds;
    /** Menu holder currently shown to each viewer; replaced on every open/refresh. */
    private final Map<UUID, HomesMenuHolder> openMenus = new ConcurrentHashMap<>();

    public HomesMenuController(
            HomesConfig config,
            HomeStore store,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger,
            HomesMenuView view) {
        this(config, store, messages, scheduler, logger, view, Bukkit::getWorld);
    }

    /** Test seam: resolves a world name without needing a running server. */
    HomesMenuController(
            HomesConfig config,
            HomeStore store,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger,
            HomesMenuView view,
            Function<String, World> worlds) {
        this.config = Objects.requireNonNull(config, "config");
        this.store = Objects.requireNonNull(store, "store");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.view = Objects.requireNonNull(view, "view");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
    }

    /** Loads the player's homes asynchronously, then opens the menu on page one. */
    public void openMenu(Player player) {
        UUID owner = player.getUniqueId();
        store.list(owner).whenComplete((homes, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("load menu", owner, error);
                messages.send(player, "error");
                return;
            }
            show(player, HomesMenu.build(config, homes == null ? List.of() : homes, 0));
        }));
    }

    /** Routes a click in a homes menu. Call on the player's entity thread. */
    public void handleClick(Player player, HomesMenuHolder holder, int rawSlot) {
        HomesMenu.Entry entry = holder.menu().entryAt(rawSlot);
        if (entry == null) {
            return;
        }
        switch (entry.kind()) {
            case NEW_HOME -> saveNewHome(player, holder);
            case PRIMARY_HOME, HOME -> teleport(player, holder, entry.home());
            case EMPTY -> messages.send(player, "menu.empty-slot");
            case PREVIOUS_PAGE -> show(player,
                    HomesMenu.build(config, holder.menu().homes(), holder.menu().page() - 1));
            case NEXT_PAGE -> show(player,
                    HomesMenu.build(config, holder.menu().homes(), holder.menu().page() + 1));
            default -> {
                // Filler and dye icons are decoration only.
            }
        }
    }

    /** Drops the tracked menu when its inventory closes. Call on the player's entity thread. */
    public void handleClose(Player player, HomesMenuHolder holder) {
        openMenus.remove(player.getUniqueId(), holder);
    }

    /** Forgets every tracked menu; called when the module disables. */
    public void deactivate() {
        openMenus.clear();
    }

    /** Whether the player currently has a tracked homes menu, for tests and diagnostics. */
    boolean isOpen(UUID playerId) {
        return openMenus.containsKey(playerId);
    }

    private void show(Player player, HomesMenu menu) {
        HomesMenuHolder holder = view.open(player, menu);
        if (holder != null) {
            openMenus.put(player.getUniqueId(), holder);
        }
    }

    /**
     * Saves the player's current position under the default name {@code home}.
     * Same rules as {@code /sethome}: overwriting never counts as a new home
     * and the limit blocks new names. The banner never overwrites an existing
     * {@code home}; it points the player at {@code /sethome} instead.
     */
    private void saveNewHome(Player player, HomesMenuHolder holder) {
        Location location = player.getLocation();
        if (location == null || location.getWorld() == null) {
            messages.send(player, "error");
            return;
        }
        UUID owner = player.getUniqueId();
        Home home = new Home(
                owner, Home.DEFAULT_NAME, location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch());

        CompletableFuture<Integer> save = store.find(owner, Home.DEFAULT_NAME).thenCompose(existing -> {
            if (existing.isPresent()) {
                return CompletableFuture.completedFuture(RESULT_EXISTS);
            }
            return store.count(owner).thenCompose(count -> {
                if (count >= config.maxHomes()) {
                    return CompletableFuture.completedFuture(RESULT_LIMIT);
                }
                return store.save(home);
            });
        });
        save.whenComplete((changed, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("menu new home", owner, error);
                messages.send(player, "error");
            } else if (changed != null && changed == RESULT_EXISTS) {
                messages.send(player, "menu.new-home-exists", "home", Home.DEFAULT_NAME);
            } else if (changed != null && changed == RESULT_LIMIT) {
                messages.send(player, "sethome.limit", "max", String.valueOf(config.maxHomes()));
            } else {
                messages.send(player, "sethome.saved", "home", Home.DEFAULT_NAME);
                refresh(player, holder, 0);
            }
        }));
    }

    /**
     * Teleports to a saved home bed. The home is re-read from the store on
     * click, so a stale menu entry can never teleport to a moved or deleted
     * home. A deleted home sends the missing message and refreshes the menu.
     */
    private void teleport(Player player, HomesMenuHolder holder, Home listed) {
        UUID owner = player.getUniqueId();
        store.find(owner, listed.name()).whenComplete((found, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("menu teleport", owner, error);
                messages.send(player, "error");
                return;
            }
            if (found == null || found.isEmpty()) {
                messages.send(player, "home.not-found", "home", listed.name());
                refresh(player, holder, holder.menu().page());
                return;
            }
            Home home = found.get();
            World world = worlds.apply(home.world());
            if (world == null) {
                messages.send(player, "home.world-missing", "home", home.name(), "world", home.world());
                return;
            }
            // Close the menu before teleporting; removing the tracking entry
            // keeps a late close event from touching a newer menu.
            if (openMenus.get(owner) == holder) {
                player.closeInventory();
                openMenus.remove(owner, holder);
            }
            messages.send(player, "home.teleporting", "home", home.name());
            Location target = new Location(world, home.x(), home.y(), home.z(), home.yaw(), home.pitch());
            // teleportAsync loads the destination chunk and is safe on Paper and Folia
            // when started from the player's own thread.
            player.teleportAsync(target).whenComplete((moved, teleportError) ->
                    scheduler.executeForEntity(player, () -> {
                        if (teleportError != null) {
                            failed("home teleport to " + home.name(), owner, teleportError);
                            messages.send(player, "home.teleport-failed", "home", home.name());
                        } else if (Boolean.TRUE.equals(moved)) {
                            messages.send(player, "home.teleported", "home", home.name());
                        } else {
                            messages.send(player, "home.teleport-failed", "home", home.name());
                        }
                    }));
        }));
    }

    /**
     * Re-reads the homes and reopens the menu on {@code page}, but only while
     * the same menu is still open. If the player closed it while the database
     * was busy, the late result is dropped instead of popping the menu back up.
     */
    private void refresh(Player player, HomesMenuHolder holder, int page) {
        UUID owner = player.getUniqueId();
        if (openMenus.get(owner) != holder) {
            return;
        }
        store.list(owner).whenComplete((homes, error) -> scheduler.executeForEntity(player, () -> {
            if (openMenus.get(owner) != holder) {
                return;
            }
            if (error != null) {
                failed("refresh menu", owner, error);
                messages.send(player, "error");
                return;
            }
            show(player, HomesMenu.build(config, homes == null ? List.of() : homes, page));
        }));
    }

    private void failed(String action, UUID owner, Throwable error) {
        logger.log(Level.WARNING, "homes: GUI " + action + " failed for player " + owner, error);
    }
}
