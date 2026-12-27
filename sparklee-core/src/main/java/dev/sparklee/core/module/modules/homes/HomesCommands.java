package dev.sparklee.core.module.modules.homes;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /sethome [name]}, {@code /home [name]}, {@code /delhome <name>} and
 * {@code /homes}.
 *
 * <p>Database calls are async; every reply and the teleport itself happen back
 * on the player's entity thread through the scheduler facade, which is what
 * Folia requires. Only plain values cross threads.
 */
public final class HomesCommands implements CommandExecutor {

    private final HomeStore store;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final int maxHomes;
    private final HomesMenuController menu;
    private final Function<String, World> worlds;

    public HomesCommands(HomeStore store, Messages messages, SparkleeScheduler scheduler, Logger logger, int maxHomes) {
        this(store, messages, scheduler, logger, maxHomes, null, Bukkit::getWorld);
    }

    /** Test seam: resolves a world name without needing a running server. */
    HomesCommands(HomeStore store, Messages messages, SparkleeScheduler scheduler, Logger logger, int maxHomes,
            Function<String, World> worlds) {
        this(store, messages, scheduler, logger, maxHomes, null, worlds);
    }

    /** Production constructor: {@code /homes} opens the menu; a null menu keeps the text list fallback. */
    public HomesCommands(HomeStore store, Messages messages, SparkleeScheduler scheduler, Logger logger, int maxHomes,
            HomesMenuController menu) {
        this(store, messages, scheduler, logger, maxHomes, menu, Bukkit::getWorld);
    }

    HomesCommands(HomeStore store, Messages messages, SparkleeScheduler scheduler, Logger logger, int maxHomes,
            HomesMenuController menu, Function<String, World> worlds) {
        this.store = Objects.requireNonNull(store, "store");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.maxHomes = maxHomes;
        this.menu = menu;
        this.worlds = Objects.requireNonNull(worlds, "worlds");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "sethome" -> setHome(player, args);
            case "home" -> goHome(player, args);
            case "delhome" -> deleteHome(player, args);
            case "homes" -> listHomes(player, args);
            default -> false;
        };
    }

    private boolean setHome(Player player, String[] args) {
        if (args.length > 1) {
            messages.send(player, "sethome.usage");
            return true;
        }
        String name = Home.normalizeName(args.length == 0 ? Home.DEFAULT_NAME : args[0]);
        if (name == null) {
            messages.send(player, "invalid-name");
            return true;
        }
        Location location = player.getLocation();
        if (location.getWorld() == null) {
            messages.send(player, "error");
            return true;
        }
        Home home = new Home(
                player.getUniqueId(), name, location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch());
        UUID owner = player.getUniqueId();

        CompletableFuture<Integer> save = store.find(owner, name).thenCompose(existing -> {
            if (existing.isPresent()) {
                return store.save(home); // overwriting your own home never counts as a new one
            }
            return store.count(owner).thenCompose(count -> {
                if (count >= maxHomes) {
                    return CompletableFuture.completedFuture(-1);
                }
                return store.save(home);
            });
        });

        save.whenComplete((changed, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("sethome", owner, error);
                messages.send(player, "error");
            } else if (changed != null && changed < 0) {
                messages.send(player, "sethome.limit", "max", String.valueOf(maxHomes));
            } else {
                messages.send(player, "sethome.saved", "home", name);
            }
        }));
        return true;
    }

    private boolean goHome(Player player, String[] args) {
        if (args.length > 1) {
            messages.send(player, "home.usage");
            return true;
        }
        String name = Home.normalizeName(args.length == 0 ? Home.DEFAULT_NAME : args[0]);
        if (name == null) {
            messages.send(player, "invalid-name");
            return true;
        }
        UUID owner = player.getUniqueId();

        store.find(owner, name).whenComplete((found, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("home", owner, error);
                messages.send(player, "error");
                return;
            }
            if (found == null || found.isEmpty()) {
                messages.send(player, "home.not-found", "home", name);
                return;
            }
            Home home = found.get();
            World world = worlds.apply(home.world());
            if (world == null) {
                messages.send(player, "home.world-missing", "home", home.name(), "world", home.world());
                return;
            }
            Location target = new Location(world, home.x(), home.y(), home.z(), home.yaw(), home.pitch());
            messages.send(player, "home.teleporting", "home", home.name());
            // teleportAsync loads the destination chunk and is safe on Paper and Folia
            // when started from the player's own thread.
            player.teleportAsync(target).whenComplete((moved, teleportError) -> scheduler.executeForEntity(player, () -> {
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
        return true;
    }

    private boolean deleteHome(Player player, String[] args) {
        if (args.length != 1) {
            messages.send(player, "delhome.usage");
            return true;
        }
        String name = Home.normalizeName(args[0]);
        if (name == null) {
            messages.send(player, "invalid-name");
            return true;
        }
        UUID owner = player.getUniqueId();

        store.delete(owner, name).whenComplete((removed, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("delhome", owner, error);
                messages.send(player, "error");
            } else if (removed == null || removed == 0) {
                messages.send(player, "delhome.not-found", "home", name);
            } else {
                messages.send(player, "delhome.deleted", "home", name);
            }
        }));
        return true;
    }

    private boolean listHomes(Player player, String[] args) {
        if (args.length > 0) {
            messages.send(player, "homes.usage");
            return true;
        }
        if (menu != null) {
            menu.openMenu(player);
            return true;
        }
        // Plain chat list fallback when no GUI controller is wired (console
        // still gets the player-only text reply before reaching this method).
        UUID owner = player.getUniqueId();

        store.list(owner).whenComplete((homes, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("homes", owner, error);
                messages.send(player, "error");
            } else if (homes == null || homes.isEmpty()) {
                messages.send(player, "homes.empty");
            } else {
                String names = homes.stream().map(Home::name).collect(Collectors.joining(", "));
                messages.send(player, "homes.list", "count", String.valueOf(homes.size()), "homes", names);
            }
        }));
        return true;
    }

    private void failed(String action, UUID owner, Throwable error) {
        logger.log(Level.WARNING, "homes: /" + action + " failed for player " + owner, error);
    }
}
