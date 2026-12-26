package dev.sparklee.core.module.modules.warps;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Locale;
import java.util.Objects;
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
 * {@code /warp <name>}, {@code /warps}, {@code /setwarp <name>} and
 * {@code /delwarp <name>}.
 *
 * <p>Database calls stay async; replies and teleports happen back on the
 * player's entity thread through the scheduler facade, which is what Folia
 * requires. Only plain values cross threads.
 */
public final class WarpsCommands implements CommandExecutor {

    public static final String PERMISSION_USE = "sparklee.warps.use";
    public static final String PERMISSION_ADMIN = "sparklee.warps.admin";

    private final WarpStore store;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Function<String, World> worlds;

    public WarpsCommands(WarpStore store, Messages messages, SparkleeScheduler scheduler, Logger logger) {
        this(store, messages, scheduler, logger, Bukkit::getWorld);
    }

    /** Test seam: resolves a world name without needing a running server. */
    WarpsCommands(WarpStore store, Messages messages, SparkleeScheduler scheduler, Logger logger,
            Function<String, World> worlds) {
        this.store = Objects.requireNonNull(store, "store");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        boolean admin = name.equals("setwarp") || name.equals("delwarp");
        if (!sender.hasPermission(admin ? PERMISSION_ADMIN : PERMISSION_USE)) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        return switch (name) {
            case "warp" -> warp(player, args);
            case "warps" -> list(player, args);
            case "setwarp" -> setWarp(player, args);
            case "delwarp" -> deleteWarp(player, args);
            default -> false;
        };
    }

    private boolean warp(Player player, String[] args) {
        if (args.length != 1) {
            messages.send(player, "warp.usage");
            return true;
        }
        String name = Warp.normalizeName(args[0]);
        if (name == null) {
            messages.send(player, "invalid-name");
            return true;
        }
        store.find(name).whenComplete((found, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("warp " + name, error);
                messages.send(player, "error");
                return;
            }
            if (found == null || found.isEmpty()) {
                messages.send(player, "warp.not-found", "warp", name);
                return;
            }
            Warp warp = found.get();
            World world = worlds.apply(warp.world());
            if (world == null) {
                messages.send(player, "warp.world-missing", "warp", warp.name(), "world", warp.world());
                return;
            }
            Location target = new Location(world, warp.x(), warp.y(), warp.z(), warp.yaw(), warp.pitch());
            messages.send(player, "warp.teleporting", "warp", warp.name());
            player.teleportAsync(target).whenComplete((moved, teleportError) -> scheduler.executeForEntity(player, () -> {
                if (teleportError != null) {
                    failed("warp teleport to " + warp.name(), teleportError);
                    messages.send(player, "warp.teleport-failed", "warp", warp.name());
                } else if (Boolean.TRUE.equals(moved)) {
                    messages.send(player, "warp.teleported", "warp", warp.name());
                } else {
                    messages.send(player, "warp.teleport-failed", "warp", warp.name());
                }
            }));
        }));
        return true;
    }

    private boolean list(Player player, String[] args) {
        if (args.length > 0) {
            messages.send(player, "warps.usage");
            return true;
        }
        store.list().whenComplete((warps, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("list warps", error);
                messages.send(player, "error");
            } else if (warps == null || warps.isEmpty()) {
                messages.send(player, "warps.empty");
            } else {
                String names = warps.stream().map(Warp::name).collect(Collectors.joining(", "));
                messages.send(player, "warps.list", "count", String.valueOf(warps.size()), "warps", names);
            }
        }));
        return true;
    }

    private boolean setWarp(Player player, String[] args) {
        if (args.length != 1) {
            messages.send(player, "setwarp.usage");
            return true;
        }
        String name = Warp.normalizeName(args[0]);
        if (name == null) {
            messages.send(player, "invalid-name");
            return true;
        }
        Location location = player.getLocation();
        if (location.getWorld() == null) {
            messages.send(player, "error");
            return true;
        }
        Warp warp = new Warp(
                name, location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch());
        store.save(warp).whenComplete((changed, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("setwarp " + name, error);
                messages.send(player, "error");
            } else {
                messages.send(player, "setwarp.saved", "warp", name);
            }
        }));
        return true;
    }

    private boolean deleteWarp(Player player, String[] args) {
        if (args.length != 1) {
            messages.send(player, "delwarp.usage");
            return true;
        }
        String name = Warp.normalizeName(args[0]);
        if (name == null) {
            messages.send(player, "invalid-name");
            return true;
        }
        CompletableFuture<Integer> deleted = store.delete(name);
        deleted.whenComplete((removed, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("delwarp " + name, error);
                messages.send(player, "error");
            } else if (removed == null || removed == 0) {
                messages.send(player, "delwarp.not-found", "warp", name);
            } else {
                messages.send(player, "delwarp.deleted", "warp", name);
            }
        }));
        return true;
    }

    private void failed(String action, Throwable error) {
        logger.log(Level.WARNING, "warps: /" + action + " failed", error);
    }
}
