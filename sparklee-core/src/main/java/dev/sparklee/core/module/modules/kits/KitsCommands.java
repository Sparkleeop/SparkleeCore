package dev.sparklee.core.module.modules.kits;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

/**
 * {@code /kits} (open the kit menu), {@code /kit <name>} (claim directly),
 * {@code /kit list} and {@code /kit reset <player> <kit>} (admin reset).
 *
 * <p>All replies and GUI opens happen on the player's entity thread through
 * the scheduler facade; only plain values cross threads.
 */
public final class KitsCommands implements CommandExecutor, TabCompleter {

    private final KitsService service;
    private final KitsGuiController gui;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Supplier<List<String>> onlineNames;

    public KitsCommands(
            KitsService service,
            KitsGuiController gui,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger) {
        this(service, gui, messages, scheduler, logger, KitsCommands::onlinePlayerNames);
    }

    /** Test seam: supplies online player names without needing a running server. */
    KitsCommands(
            KitsService service,
            KitsGuiController gui,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger,
            Supplier<List<String>> onlineNames) {
        this.service = Objects.requireNonNull(service, "service");
        this.gui = Objects.requireNonNull(gui, "gui");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.onlineNames = Objects.requireNonNull(onlineNames, "onlineNames");
    }

    private static List<String> onlinePlayerNames() {
        if (Bukkit.getServer() == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return List.copyOf(names);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "kits" -> openMenu(sender, args);
            case "kit" -> kit(sender, args);
            default -> false;
        };
    }

    private boolean openMenu(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            messages.send(player, "no-permission");
            return true;
        }
        if (args.length > 0) {
            messages.send(player, "usage.kits");
            return true;
        }
        gui.openMenu(player);
        return true;
    }

    private boolean kit(CommandSender sender, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reset")) {
            return reset(sender, args);
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            messages.send(player, "no-permission");
            return true;
        }
        if (args.length != 1) {
            messages.send(player, "usage.kit");
            return true;
        }
        if (args[0].equalsIgnoreCase("list")) {
            return list(player);
        }
        String requested = args[0];
        service.claim(player, requested).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "kits: claim command failed", error);
                        messages.send(player, "error");
                        return;
                    }
                    KitsReplies.sendClaim(messages, player, result);
                }));
        return true;
    }

    private boolean list(Player player) {
        service.snapshot(player.getUniqueId()).whenComplete((snapshot, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "kits: could not load kit list", error);
                        messages.send(player, "error");
                        return;
                    }
                    Map<String, Long> claimedAt = new HashMap<>();
                    for (KitClaim claim : snapshot.claims()) {
                        if (claim.playerId().equals(player.getUniqueId())) {
                            claimedAt.put(claim.kitId(), claim.claimedAt());
                        }
                    }
                    List<KitDefinition> visible = new ArrayList<>();
                    for (KitDefinition kit : service.config().ordered()) {
                        if (KitsService.hasClaimPermission(player, kit)) {
                            visible.add(kit);
                        }
                    }
                    if (visible.isEmpty()) {
                        messages.send(player, "list.empty");
                        return;
                    }
                    messages.send(player, "list.header", "count", String.valueOf(visible.size()));
                    for (KitDefinition kit : visible) {
                        String name = KitsReplies.plainName(kit.name());
                        Long at = claimedAt.get(kit.id());
                        if (at == null) {
                            messages.send(player, "list.line-available",
                                    "kit", kit.id(), "name", name);
                        } else if (kit.oneTime()) {
                            messages.send(player, "list.line-claimed",
                                    "kit", kit.id(), "name", name);
                        } else {
                            long remaining = KitMenu.remainingMillis(kit, at, snapshot.now());
                            if (remaining > 0) {
                                messages.send(player, "list.line-cooldown",
                                        "kit", kit.id(), "name", name,
                                        "time", KitsTime.formatRemaining(remaining));
                            } else {
                                messages.send(player, "list.line-available",
                                        "kit", kit.id(), "name", name);
                            }
                        }
                    }
                }));
        return true;
    }

    private boolean reset(CommandSender sender, String[] args) {
        if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
            messages.send(sender, "admin.no-permission");
            return true;
        }
        if (args.length != 3) {
            messages.send(sender, "admin.usage");
            return true;
        }
        String playerArg = args[1].trim();
        String rawKit = args[2].trim();
        Optional<KitDefinition> found = service.config().find(rawKit);
        if (found.isEmpty()) {
            messages.send(sender, "admin.kit-not-found", "kit", rawKit);
            return true;
        }
        String kitId = found.get().id();
        if (playerArg.isEmpty()) {
            messages.send(sender, "admin.usage");
            return true;
        }
        service.reset(playerArg, kitId).whenComplete((removed, error) -> deliver(sender, () -> {
            if (error != null) {
                logger.log(Level.WARNING, "kits: reset failed for kit '" + kitId + "'", error);
                messages.send(sender, "error");
            } else if (removed == null || removed <= 0) {
                messages.send(sender, "admin.reset-missing", "player", playerArg, "kit", kitId);
            } else {
                messages.send(sender, "admin.reset-done",
                        "player", playerArg, "kit", kitId, "count", String.valueOf(removed));
            }
        }));
        return true;
    }

    private void deliver(CommandSender sender, Runnable task) {
        if (sender instanceof Player player) {
            scheduler.executeForEntity(player, task);
        } else {
            scheduler.executeGlobal(task);
        }
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equalsIgnoreCase("kit")) {
            return List.of();
        }
        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            if (sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
                options.add("reset");
            }
            options.add("list");
            for (KitDefinition kit : service.config().ordered()) {
                options.add(kit.id());
            }
            return filter(options, args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("reset")) {
            if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
                return List.of();
            }
            return filter(onlineNames.get(), args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("reset")) {
            if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
                return List.of();
            }
            return filter(service.config().ordered().stream().map(KitDefinition::id).toList(), args[2]);
        }
        return List.of();
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(option);
            }
        }
        return List.copyOf(out);
    }
}
