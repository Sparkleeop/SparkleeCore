package dev.sparklee.core.module.modules.spawn;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /spawn} and {@code /setspawn}.
 *
 * <p>Database calls stay async; replies and teleports happen back on the
 * player's entity thread through the scheduler facade, which is what Folia
 * requires. Only plain values cross threads.
 */
public final class SpawnCommands implements CommandExecutor {

    public static final String PERMISSION_USE = "sparklee.spawn.use";
    public static final String PERMISSION_ADMIN = "sparklee.spawn.admin";

    private final SpawnStore store;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Function<String, World> worlds;

    public SpawnCommands(SpawnStore store, Messages messages, SparkleeScheduler scheduler, Logger logger) {
        this(store, messages, scheduler, logger, Bukkit::getWorld);
    }

    /** Test seam: resolves a world name without needing a running server. */
    SpawnCommands(SpawnStore store, Messages messages, SparkleeScheduler scheduler, Logger logger,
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
        boolean admin = name.equals("setspawn");
        if (!sender.hasPermission(admin ? PERMISSION_ADMIN : PERMISSION_USE)) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        return switch (name) {
            case "spawn" -> spawn(player, args);
            case "setspawn" -> setSpawn(player, args);
            default -> false;
        };
    }

    private boolean spawn(Player player, String[] args) {
        if (args.length > 0) {
            messages.send(player, "spawn.usage");
            return true;
        }
        store.get().whenComplete((found, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("spawn", error);
                messages.send(player, "error");
                return;
            }
            if (found == null || found.isEmpty()) {
                messages.send(player, "spawn.not-set");
                return;
            }
            SpawnPoint spawn = found.get();
            World world = worlds.apply(spawn.world());
            if (world == null) {
                messages.send(player, "spawn.world-missing", "world", spawn.world());
                return;
            }
            Location target = new Location(world, spawn.x(), spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch());
            messages.send(player, "spawn.teleporting");
            player.teleportAsync(target).whenComplete((moved, teleportError) -> scheduler.executeForEntity(player, () -> {
                if (teleportError != null) {
                    failed("spawn teleport", teleportError);
                    messages.send(player, "spawn.teleport-failed");
                } else if (Boolean.TRUE.equals(moved)) {
                    messages.send(player, "spawn.teleported");
                } else {
                    messages.send(player, "spawn.teleport-failed");
                }
            }));
        }));
        return true;
    }

    private boolean setSpawn(Player player, String[] args) {
        if (args.length > 0) {
            messages.send(player, "setspawn.usage");
            return true;
        }
        Location location = player.getLocation();
        if (location.getWorld() == null) {
            messages.send(player, "error");
            return true;
        }
        SpawnPoint spawn = new SpawnPoint(
                location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch());
        store.save(spawn).whenComplete((changed, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                failed("setspawn", error);
                messages.send(player, "error");
            } else {
                messages.send(player, "setspawn.saved");
            }
        }));
        return true;
    }

    private void failed(String action, Throwable error) {
        logger.log(Level.WARNING, "spawn: /" + action + " failed", error);
    }
}
