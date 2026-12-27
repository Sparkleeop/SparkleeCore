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
import java.util.UUID;
import java.util.function.Function;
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
 * {@code /kits} and {@code /kit}: open the configured kit menu, claim directly
 * ({@code /kit <kit>}, {@code /kit claim <kit>}), list, preview, help and the
 * admin commands {@code create}, {@code edit}, {@code give}, {@code delete},
 * {@code reset} and {@code reload}.
 *
 * <p>All replies and GUI opens happen on the player's entity thread through
 * the scheduler facade; only plain values cross threads.
 */
public final class KitsCommands implements CommandExecutor, TabCompleter {

    private static final List<String> PLAYER_SUBCOMMANDS = List.of("help", "list", "claim", "preview");
    private static final List<String> ADMIN_SUBCOMMANDS =
            List.of("help", "list", "claim", "preview", "create", "edit", "give", "delete", "reset", "reload");

    private final KitsService service;
    private final KitsGuiController gui;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Supplier<List<String>> onlineNames;
    private final KitsAdminService admin;
    private final KitsEditor editor;
    private final Function<CommandSender, Boolean> reloader;
    private final Function<String, Player> playerLookup;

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
        this(service, gui, messages, scheduler, logger, onlineNames, null, null, null, null);
    }

    KitsCommands(
            KitsService service,
            KitsGuiController gui,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger,
            Supplier<List<String>> onlineNames,
            KitsAdminService admin,
            KitsEditor editor,
            Function<CommandSender, Boolean> reloader,
            Function<String, Player> playerLookup) {
        this.service = Objects.requireNonNull(service, "service");
        this.gui = Objects.requireNonNull(gui, "gui");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.onlineNames = Objects.requireNonNull(onlineNames, "onlineNames");
        this.admin = admin;
        this.editor = editor;
        this.reloader = reloader;
        this.playerLookup = playerLookup != null ? playerLookup : KitsCommands::defaultPlayerLookup;
    }

    static List<String> onlinePlayerNames() {
        if (Bukkit.getServer() == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return List.copyOf(names);
    }

    private static Player defaultPlayerLookup(String nameOrId) {
        if (Bukkit.getServer() == null || nameOrId == null) {
            return null;
        }
        Player byName = Bukkit.getPlayerExact(nameOrId);
        if (byName != null) {
            return byName;
        }
        try {
            return Bukkit.getPlayer(UUID.fromString(nameOrId));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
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
        if (args.length > 0) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "help":
                    return help(sender);
                case "list":
                    return listCommand(sender, args);
                case "claim":
                    return claimCommand(sender, args);
                case "create":
                    return create(sender, args);
                case "edit":
                    return edit(sender, args);
                case "give":
                    return give(sender, args);
                case "delete":
                    return delete(sender, args);
                case "preview":
                    return preview(sender, args);
                case "reload":
                    return reload(sender, args);
                case "reset":
                    return reset(sender, args);
                default:
                    break;
            }
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            messages.send(player, "no-permission");
            return true;
        }
        if (args.length == 0) {
            gui.openMenu(player);
            return true;
        }
        if (args.length != 1) {
            messages.send(player, "usage.kit");
            return true;
        }
        if (!service.config().settings().shortCommands()) {
            messages.send(player, "claim.short-disabled", "kit", args[0]);
            return true;
        }
        return directClaim(player, args[0]);
    }

    private boolean help(CommandSender sender) {
        messages.send(sender, "help.header");
        messages.send(sender, "help.open");
        messages.send(sender, "help.claim");
        messages.send(sender, "help.list");
        messages.send(sender, "help.preview");
        messages.send(sender, "help.help");
        if (sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
            messages.send(sender, "help.admin-create");
            messages.send(sender, "help.admin-edit");
            messages.send(sender, "help.admin-give");
            messages.send(sender, "help.admin-delete");
            messages.send(sender, "help.admin-reset");
            messages.send(sender, "help.admin-reload");
        }
        return true;
    }

    private boolean claimCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            messages.send(player, "no-permission");
            return true;
        }
        if (args.length != 2) {
            messages.send(player, "usage.claim");
            return true;
        }
        return directClaim(player, args[1]);
    }

    private boolean directClaim(Player player, String requested) {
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

    private boolean listCommand(CommandSender sender, String[] args) {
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
        return list(player);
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

    // ---- admin commands ---------------------------------------------------

    private boolean create(CommandSender sender, String[] args) {
        if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
            messages.send(sender, "admin.generic-no-permission");
            return true;
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (args.length != 2) {
            messages.send(player, "usage.create");
            return true;
        }
        if (admin == null) {
            messages.send(player, "error");
            return true;
        }
        String kitId = args[1].trim().toLowerCase(Locale.ROOT);
        if (!KitsConfig.validNewKitId(kitId)) {
            messages.send(player, "admin.invalid-id", "kit", args[1]);
            return true;
        }
        try {
            KitDefinition captured = admin.buildCaptured(kitId, player.getInventory());
            admin.saveKit(captured);
            messages.send(player, "admin.create-done", "kit", kitId,
                    "count", String.valueOf(captured.items().size()));
            logger.info("kits: kit '" + kitId + "' saved from admin inventory (" + captured.items().size()
                    + " item stacks)");
        } catch (Throwable ex) {
            String reason = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            logger.log(Level.WARNING, "kits: could not create kit '" + kitId + "': " + reason, ex);
            messages.send(player, "admin.save-failed", "kit", kitId, "reason", reason);
        }
        return true;
    }

    private boolean edit(CommandSender sender, String[] args) {
        if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
            messages.send(sender, "admin.generic-no-permission");
            return true;
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (args.length != 2) {
            messages.send(player, "usage.edit");
            return true;
        }
        if (editor == null) {
            messages.send(player, "error");
            return true;
        }
        editor.open(player, args[1]);
        return true;
    }

    private boolean give(CommandSender sender, String[] args) {
        if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
            messages.send(sender, "admin.generic-no-permission");
            return true;
        }
        if (args.length != 3) {
            messages.send(sender, "usage.give");
            return true;
        }
        String rawKit = args[1].trim();
        Optional<KitDefinition> found = service.config().find(rawKit);
        if (found.isEmpty()) {
            messages.send(sender, "admin.kit-not-found", "kit", rawKit);
            return true;
        }
        String kitId = found.get().id();
        String targetName = args[2].trim();
        Player target = playerLookup.apply(targetName);
        if (target == null) {
            messages.send(sender, "admin.player-not-found", "player", targetName);
            return true;
        }
        service.give(target, kitId).whenComplete((result, error) -> deliver(sender, () -> {
            if (error != null) {
                logger.log(Level.WARNING, "kits: give failed for kit '" + kitId + "'", error);
                messages.send(sender, "error");
                return;
            }
            switch (result.outcome()) {
                case CLAIMED -> messages.send(sender, "admin.give-done",
                        "kit", kitId, "player", target.getName());
                case NOT_FOUND -> messages.send(sender, "admin.kit-not-found", "kit", rawKit);
                case INVENTORY_FULL -> messages.send(sender, "admin.give-full",
                        "kit", kitId, "player", target.getName());
                default -> messages.send(sender, "error");
            }
        }));
        return true;
    }

    private boolean delete(CommandSender sender, String[] args) {
        if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
            messages.send(sender, "admin.generic-no-permission");
            return true;
        }
        if (args.length != 2) {
            messages.send(sender, "usage.delete");
            return true;
        }
        String rawKit = args[1].trim();
        Optional<KitDefinition> found = service.config().find(rawKit);
        if (found.isEmpty()) {
            messages.send(sender, "admin.kit-not-found", "kit", rawKit);
            return true;
        }
        String kitId = found.get().id();
        if (admin == null) {
            messages.send(sender, "error");
            return true;
        }
        try {
            admin.deleteKit(kitId);
            messages.send(sender, "admin.delete-done", "kit", kitId);
            logger.info("kits: kit '" + kitId + "' deleted");
        } catch (Throwable ex) {
            String reason = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            logger.log(Level.WARNING, "kits: could not delete kit '" + kitId + "': " + reason, ex);
            messages.send(sender, "admin.save-failed", "kit", kitId, "reason", reason);
        }
        return true;
    }

    private boolean preview(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            messages.send(player, "no-permission");
            return true;
        }
        if (args.length != 2) {
            messages.send(player, "usage.preview");
            return true;
        }
        gui.openPreview(player, args[1]);
        return true;
    }

    private boolean reload(CommandSender sender, String[] args) {
        if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
            messages.send(sender, "admin.generic-no-permission");
            return true;
        }
        if (args.length != 1) {
            messages.send(sender, "usage.reload");
            return true;
        }
        if (reloader == null) {
            messages.send(sender, "reload.failed", "reason", "reload is not available");
            return true;
        }
        reloader.apply(sender);
        return true;
    }

    // ---- reset (both argument orders accepted) ----------------------------

    private boolean reset(CommandSender sender, String[] args) {
        if (!sender.hasPermission(KitsModule.PERMISSION_ADMIN)) {
            messages.send(sender, "admin.no-permission");
            return true;
        }
        if (args.length != 3) {
            messages.send(sender, "admin.usage");
            return true;
        }
        String first = args[1].trim();
        String second = args[2].trim();
        String playerArg;
        String kitId;
        // Accept both orders: the new /kit reset <kit> <player> and the
        // historical /kit reset <player> <kit>.
        Optional<KitDefinition> secondIsKit = service.config().find(second);
        if (secondIsKit.isPresent()) {
            playerArg = first;
            kitId = secondIsKit.get().id();
        } else {
            Optional<KitDefinition> firstIsKit = service.config().find(first);
            if (firstIsKit.isPresent()) {
                playerArg = second;
                kitId = firstIsKit.get().id();
            } else {
                messages.send(sender, "admin.kit-not-found", "kit", second);
                return true;
            }
        }
        if (playerArg.isEmpty()) {
            messages.send(sender, "admin.usage");
            return true;
        }
        final String resolvedKit = kitId;
        service.reset(playerArg, resolvedKit).whenComplete((removed, error) -> deliver(sender, () -> {
            if (error != null) {
                logger.log(Level.WARNING, "kits: reset failed for kit '" + resolvedKit + "'", error);
                messages.send(sender, "error");
            } else if (removed == null || removed <= 0) {
                messages.send(sender, "admin.reset-missing", "player", playerArg, "kit", resolvedKit);
            } else {
                messages.send(sender, "admin.reset-done",
                        "player", playerArg, "kit", resolvedKit, "count", String.valueOf(removed));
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
        boolean isAdmin = sender.hasPermission(KitsModule.PERMISSION_ADMIN);
        if (args.length == 1) {
            List<String> options = new ArrayList<>(isAdmin ? ADMIN_SUBCOMMANDS : PLAYER_SUBCOMMANDS);
            for (KitDefinition kit : service.config().ordered()) {
                options.add(kit.id());
            }
            return filter(options, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "reset" -> {
                    if (!isAdmin) {
                        return List.of();
                    }
                    return filter(onlineNames.get(), args[1]);
                }
                case "claim", "preview", "edit", "delete", "give" -> {
                    if (sub.equals("edit") || sub.equals("delete") || sub.equals("give")) {
                        if (!isAdmin) {
                            return List.of();
                        }
                    }
                    return filter(service.config().ordered().stream().map(KitDefinition::id).toList(), args[1]);
                }
                default -> {
                    return List.of();
                }
            }
        }
        if (args.length == 3) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("reset")) {
                if (!isAdmin) {
                    return List.of();
                }
                return filter(service.config().ordered().stream().map(KitDefinition::id).toList(), args[2]);
            }
            if (sub.equals("give") && isAdmin) {
                return filter(onlineNames.get(), args[2]);
            }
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
