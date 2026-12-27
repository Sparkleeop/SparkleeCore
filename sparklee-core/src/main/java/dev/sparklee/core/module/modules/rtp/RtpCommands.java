package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

/**
 * {@code /rtp [destination|reload]} (alias {@code /wild}) and
 * {@code /adminrtp}.
 *
 * <p>Every player action is handed to {@link RtpController} on the player's
 * entity thread through the scheduler facade, which is what Folia requires.
 * {@code /rtp reload} works for console and players with
 * {@code sparklee.rtp.admin}.
 */
public final class RtpCommands implements CommandExecutor, TabCompleter {

    /** Reload callback supplied by the module. */
    @FunctionalInterface
    public interface Reloader {
        boolean reload(CommandSender sender);
    }

    private final Supplier<RtpState> states;
    private final RtpController controller;
    private final SparkleeScheduler scheduler;
    private final Reloader reloader;

    public RtpCommands(Supplier<RtpState> states, RtpController controller, SparkleeScheduler scheduler,
            Reloader reloader) {
        this.states = Objects.requireNonNull(states, "states");
        this.controller = Objects.requireNonNull(controller, "controller");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.reloader = Objects.requireNonNull(reloader, "reloader");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        RtpState state = states.get();
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "rtp" -> handleRtp(sender, args, state);
            case "adminrtp" -> handleAdmin(sender, state);
            default -> false;
        };
    }

    private boolean handleRtp(CommandSender sender, String[] args, RtpState state) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission(RtpController.PERM_ADMIN)) {
                state.messages().send(sender, "no-permission");
                return true;
            }
            reloader.reload(sender);
            return true;
        }
        if (!(sender instanceof Player player)) {
            state.messages().send(sender, "player-only");
            return true;
        }
        if (args.length == 0) {
            runOnEntity(player, () -> controller.openMenu(player));
            return true;
        }
        String destination = args[0];
        runOnEntity(player, () -> controller.teleport(player, destination));
        return true;
    }

    private boolean handleAdmin(CommandSender sender, RtpState state) {
        if (!sender.hasPermission(RtpController.PERM_ADMIN)) {
            state.messages().send(sender, "no-permission");
            return true;
        }
        if (!(sender instanceof Player player)) {
            state.messages().send(sender, "player-only");
            return true;
        }
        runOnEntity(player, () -> controller.openAdmin(player));
        return true;
    }

    private void runOnEntity(Player player, Runnable task) {
        scheduler.executeForEntity(player, task);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equalsIgnoreCase("rtp") || args.length != 1) {
            return List.of();
        }
        RtpState state = states.get();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String id : state.config().destinations().keySet()) {
            if (id.startsWith(prefix)) {
                out.add(id);
            }
        }
        if (sender.hasPermission(RtpController.PERM_ADMIN) && "reload".startsWith(prefix)) {
            out.add("reload");
        }
        out.sort(String::compareTo);
        return out;
    }
}
