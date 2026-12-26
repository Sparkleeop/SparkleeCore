package dev.sparklee.core.module.modules.tpa;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /tpa <player>}, {@code /tpahere <player>}, {@code /tpaccept [player]},
 * {@code /tpdeny [player]} and {@code /tpcancel [player]}.
 *
 * <p>Requests live in memory only. Location reads, teleport calls, replies and
 * teleport completion messages are each scheduled on the affected player's
 * entity thread through the scheduler facade, as Folia requires.
 */
public final class TpaCommands implements CommandExecutor {

    public static final String PERMISSION_USE = "sparklee.tpa.use";

    private final TpaRequests requests;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final long timeoutMillis;
    private final Function<String, Player> playersByName;
    private final Function<UUID, Player> playersById;

    public TpaCommands(TpaRequests requests, Messages messages, SparkleeScheduler scheduler, Logger logger,
            long timeoutMillis) {
        this(requests, messages, scheduler, logger, timeoutMillis, Bukkit::getPlayerExact, Bukkit::getPlayer);
    }

    /** Test seam: player lookups without needing a running server. */
    TpaCommands(TpaRequests requests, Messages messages, SparkleeScheduler scheduler, Logger logger,
            long timeoutMillis, Function<String, Player> playersByName, Function<UUID, Player> playersById) {
        this.requests = Objects.requireNonNull(requests, "requests");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.timeoutMillis = timeoutMillis;
        this.playersByName = Objects.requireNonNull(playersByName, "playersByName");
        this.playersById = Objects.requireNonNull(playersById, "playersById");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION_USE)) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "tpa" -> request(player, args, TpaRequests.Direction.TO_TARGET);
            case "tpahere" -> request(player, args, TpaRequests.Direction.TO_REQUESTER);
            case "tpaccept" -> accept(player, args);
            case "tpdeny" -> deny(player, args);
            case "tpcancel" -> cancel(player, args);
            default -> false;
        };
    }

    private boolean request(Player sender, String[] args, TpaRequests.Direction direction) {
        String key = direction == TpaRequests.Direction.TO_TARGET ? "tpa" : "tpahere";
        if (args.length != 1) {
            messages.send(sender, key + ".usage");
            return true;
        }
        Player target = playersByName.apply(args[0]);
        if (target == null) {
            messages.send(sender, "invalid-player", "player", args[0]);
            return true;
        }
        if (target.getUniqueId().equals(sender.getUniqueId())) {
            messages.send(sender, "self", "player", target.getName());
            return true;
        }
        long now = System.currentTimeMillis();
        requests.purge(now, timeoutMillis);
        requests.create(
                sender.getUniqueId(), sender.getName(),
                target.getUniqueId(), target.getName(),
                direction, now);
        String incomingKey = key + ".incoming";
        boolean delivered = scheduler.executeForEntity(target,
                () -> messages.send(target, incomingKey, "player", sender.getName()));
        if (!delivered) {
            messages.send(sender, "invalid-player", "player", args[0]);
        } else {
            messages.send(sender, key + ".sent", "player", target.getName());
        }
        return true;
    }

    private boolean accept(Player accepter, String[] args) {
        if (args.length > 1) {
            messages.send(accepter, "tpaccept.usage");
            return true;
        }
        UUID filter = null;
        if (args.length == 1) {
            Player requester = playersByName.apply(args[0]);
            if (requester == null) {
                messages.send(accepter, "invalid-player", "player", args[0]);
                return true;
            }
            filter = requester.getUniqueId();
        }
        Optional<TpaRequests.Request> taken = requests.accept(
                accepter.getUniqueId(), filter, System.currentTimeMillis(), timeoutMillis);
        if (taken.isEmpty()) {
            messages.send(accepter, "tpaccept.none");
            return true;
        }
        runAccepted(accepter, taken.get());
        return true;
    }

    private void runAccepted(Player accepter, TpaRequests.Request request) {
        Player requester = playersById.apply(request.requester());
        if (requester == null) {
            messages.send(accepter, "requester-offline", "player", request.requesterName());
            return;
        }
        messages.send(accepter, "tpaccept.accepted", "player", request.requesterName());
        messages.send(requester, "tpaccept.accepted-by", "player", accepter.getName());

        if (request.direction() == TpaRequests.Direction.TO_TARGET) {
            // /tpa: the requester travels to the accepter's current position.
            // We are on the accepter's entity thread, so the location read is safe.
            Location destination = accepter.getLocation().clone();
            boolean scheduled = scheduler.executeForEntity(requester,
                    () -> teleport(requester, accepter.getName(), destination));
            if (!scheduled) {
                messages.send(accepter, "requester-offline", "player", request.requesterName());
            }
        } else {
            // /tpahere: the accepter travels to the requester's current position.
            // Read the requester's location on their entity thread, then teleport
            // the accepter on their own entity thread.
            boolean scheduled = scheduler.executeForEntity(requester, () -> {
                Location destination = requester.getLocation().clone();
                if (!scheduler.executeForEntity(accepter,
                        () -> teleport(accepter, requester.getName(), destination))) {
                    messages.send(accepter, "requester-offline", "player", request.requesterName());
                }
            });
            if (!scheduled) {
                messages.send(accepter, "requester-offline", "player", request.requesterName());
            }
        }
    }

    private void teleport(Player traveller, String destinationName, Location destination) {
        messages.send(traveller, "teleport.teleporting", "player", destinationName);
        traveller.teleportAsync(destination).whenComplete((moved, error) -> scheduler.executeForEntity(traveller, () -> {
            if (error != null) {
                logger.log(Level.WARNING, "tpa: teleport for " + traveller.getUniqueId()
                        + " to " + destinationName + " failed", error);
                messages.send(traveller, "teleport.failed", "player", destinationName);
            } else if (Boolean.TRUE.equals(moved)) {
                messages.send(traveller, "teleport.teleported", "player", destinationName);
            } else {
                messages.send(traveller, "teleport.failed", "player", destinationName);
            }
        }));
    }

    private boolean deny(Player accepter, String[] args) {
        if (args.length > 1) {
            messages.send(accepter, "tpdeny.usage");
            return true;
        }
        UUID filter = null;
        if (args.length == 1) {
            Player requester = playersByName.apply(args[0]);
            if (requester == null) {
                messages.send(accepter, "invalid-player", "player", args[0]);
                return true;
            }
            filter = requester.getUniqueId();
        }
        Optional<TpaRequests.Request> taken = requests.deny(
                accepter.getUniqueId(), filter, System.currentTimeMillis(), timeoutMillis);
        if (taken.isEmpty()) {
            messages.send(accepter, "tpdeny.none");
            return true;
        }
        TpaRequests.Request request = taken.get();
        messages.send(accepter, "tpdeny.denied", "player", request.requesterName());
        Player requester = playersById.apply(request.requester());
        if (requester != null) {
            messages.send(requester, "tpdeny.denied-by", "player", accepter.getName());
        }
        return true;
    }

    private boolean cancel(Player sender, String[] args) {
        if (args.length > 1) {
            messages.send(sender, "tpcancel.usage");
            return true;
        }
        UUID filter = null;
        if (args.length == 1) {
            Player target = playersByName.apply(args[0]);
            if (target == null) {
                messages.send(sender, "invalid-player", "player", args[0]);
                return true;
            }
            filter = target.getUniqueId();
        }
        Optional<TpaRequests.Request> cancelled = requests.cancel(
                sender.getUniqueId(), filter, System.currentTimeMillis(), timeoutMillis);
        if (cancelled.isEmpty()) {
            messages.send(sender, "tpcancel.none");
            return true;
        }
        TpaRequests.Request request = cancelled.get();
        messages.send(sender, "tpcancel.cancelled", "player", request.targetName());
        Player target = playersById.apply(request.target());
        if (target != null) {
            messages.send(target, "tpcancel.cancelled-by", "player", sender.getName());
        }
        return true;
    }
}
