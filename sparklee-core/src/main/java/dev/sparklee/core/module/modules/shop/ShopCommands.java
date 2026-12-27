package dev.sparklee.core.module.modules.shop;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

/** Executes {@code /shop}, {@code /sell}, {@code /sellgui} and {@code /worth}. */
public final class ShopCommands implements CommandExecutor, TabCompleter {

    private final ShopController controller;
    private final ModifierService modifiers;
    private final Supplier<ShopState> states;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Function<CommandSender, Boolean> reloader;
    private final Function<String, Player> playerLookup;
    private final Supplier<List<String>> onlineNames;

    public ShopCommands(ShopController controller, ModifierService modifiers, Supplier<ShopState> states,
            SparkleeScheduler scheduler, Logger logger, Function<CommandSender, Boolean> reloader) {
        this(controller, modifiers, states, scheduler, logger, reloader,
                name -> Bukkit.getServer() == null ? null : Bukkit.getPlayerExact(name),
                ShopCommands::onlineNames);
    }

    ShopCommands(ShopController controller, ModifierService modifiers, Supplier<ShopState> states,
            SparkleeScheduler scheduler, Logger logger, Function<CommandSender, Boolean> reloader,
            Function<String, Player> playerLookup, Supplier<List<String>> onlineNames) {
        this.controller = Objects.requireNonNull(controller, "controller");
        this.modifiers = Objects.requireNonNull(modifiers, "modifiers");
        this.states = Objects.requireNonNull(states, "states");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.reloader = Objects.requireNonNull(reloader, "reloader");
        this.playerLookup = Objects.requireNonNull(playerLookup, "playerLookup");
        this.onlineNames = Objects.requireNonNull(onlineNames, "onlineNames");
    }

    private static List<String> onlineNames() {
        if (Bukkit.getServer() == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return List.copyOf(names);
    }

    private Messages messages() {
        return states.get().messages();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "shop" -> shop(sender, args);
            case "sell" -> sell(sender, args);
            case "sellgui" -> sellGui(sender, args);
            case "worth" -> worth(sender, args);
            default -> false;
        };
    }

    private boolean shop(CommandSender sender, String[] args) {
        Messages messages = messages();
        if (args.length > 0) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "help":
                    help(sender);
                    return true;
                case "reload":
                    if (!sender.hasPermission(ShopController.PERM_RELOAD)) {
                        messages.send(sender, "no-permission");
                    } else {
                        reloader.apply(sender);
                    }
                    return true;
                case "checkmodifiers":
                    return checkModifiers(sender, args);
                case "addmodifier":
                    if (args.length < 2) {
                        messages.send(sender, "modifier.usage");
                        return true;
                    }
                    return addModifier(sender, args);
                case "resetmodifier":
                    if (args.length < 2) {
                        messages.send(sender, "modifier.usage");
                        return true;
                    }
                    return resetModifier(sender, args);
                case "worth":
                    if (!(sender instanceof Player player)) {
                        messages.send(sender, "player-only");
                        return true;
                    }
                    scheduler.executeForEntity(player, () -> controller.shopWorth(player));
                    return true;
                case "check":
                    if (!(sender instanceof Player player)) {
                        messages.send(sender, "player-only");
                        return true;
                    }
                    scheduler.executeForEntity(player, () -> controller.checkHeld(player, sender));
                    return true;
                default:
                    break;
            }
        }
        if (args.length == 2) {
            return openForOther(sender, args[0], args[1]);
        }
        if (!(sender instanceof Player player)) {
            if (args.length == 0) {
                messages.send(sender, "player-only");
            } else {
                messages.send(sender, "shop.not-found", "shop", args[0]);
            }
            return true;
        }
        if (args.length == 0) {
            if (!player.hasPermission(ShopController.PERM_USE)) {
                messages.send(player, "no-permission");
                return true;
            }
            scheduler.executeForEntity(player, () -> controller.openMain(player));
            return true;
        }
        if (args.length == 1) {
            if (!player.hasPermission(ShopController.PERM_USE)) {
                messages.send(player, "no-permission");
                return true;
            }
            ShopState state = states.get();
            String arg = args[0];
            if (state.registry().find(arg).isPresent()) {
                scheduler.executeForEntity(player, () -> controller.openShop(player, arg));
                return true;
            }
            Player target = arg.equalsIgnoreCase(player.getName()) ? player : playerLookup.apply(arg);
            if (target != null) {
                if (!player.hasPermission(ShopController.PERM_OTHERS)) {
                    messages.send(player, "no-permission");
                    return true;
                }
                Player viewer = target;
                scheduler.executeForEntity(viewer, () -> controller.openMain(viewer));
                messages.send(player, "others.opened", "player", viewer.getName(), "shop", "menu");
                return true;
            }
            messages.send(player, "shop.not-found", "shop", arg);
            return true;
        }
        messages.send(sender, "shop.usage");
        return true;
    }

    private boolean openForOther(CommandSender sender, String playerArg, String shopArg) {
        Messages messages = messages();
        if (!sender.hasPermission(ShopController.PERM_OTHERS)) {
            messages.send(sender, "no-permission");
            return true;
        }
        Player target = playerLookup.apply(playerArg);
        if (target == null) {
            messages.send(sender, "others.player-not-found", "player", playerArg);
            return true;
        }
        if (!states.get().registry().find(shopArg).isPresent()) {
            messages.send(sender, "shop.not-found", "shop", shopArg);
            return true;
        }
        scheduler.executeForEntity(target, () -> controller.openShop(target, shopArg));
        messages.send(sender, "others.opened", "player", target.getName(), "shop", shopArg);
        return true;
    }

    private void help(CommandSender sender) {
        Messages messages = messages();
        messages.send(sender, "help.header");
        for (int i = 1; i <= 8; i++) {
            messages.send(sender, "help.line-" + i);
        }
    }

    private boolean sell(CommandSender sender, String[] args) {
        Messages messages = messages();
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (args.length == 0) {
            messages.send(player, "sell.usage");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "hand" -> {
                if (args.length > 2) {
                    messages.send(player, "sell.usage-hand");
                    return true;
                }
                String quantity = args.length == 2 ? args[1] : "all";
                scheduler.executeForEntity(player, () -> controller.sellHand(player, quantity));
            }
            case "handall" -> {
                if (args.length != 1) {
                    messages.send(player, "sell.usage");
                    return true;
                }
                scheduler.executeForEntity(player, () -> controller.sellHand(player, "all"));
            }
            case "all" -> {
                if (args.length != 1) {
                    messages.send(player, "sell.usage");
                    return true;
                }
                scheduler.executeForEntity(player, () -> controller.sellAll(player));
            }
            default -> messages.send(player, "sell.usage");
        }
        return true;
    }

    private boolean sellGui(CommandSender sender, String[] args) {
        Messages messages = messages();
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (args.length > 0) {
            messages.send(player, "sellgui.usage");
            return true;
        }
        scheduler.executeForEntity(player, () -> controller.openSellGui(player));
        return true;
    }

    private boolean worth(CommandSender sender, String[] args) {
        Messages messages = messages();
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (args.length == 0) {
            scheduler.executeForEntity(player, () -> controller.openWorth(player));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("hand")) {
            scheduler.executeForEntity(player, () -> controller.worthHand(player));
            return true;
        }
        messages.send(player, "worth.usage");
        return true;
    }

    // ---- modifiers ---------------------------------------------------------

    private boolean checkModifiers(CommandSender sender, String[] args) {
        Messages messages = messages();
        if (!sender.hasPermission(ShopController.PERM_MODIFIERS)) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (args.length != 2) {
            messages.send(sender, "modifier.usage");
            return true;
        }
        Player target = playerLookup.apply(args[1]);
        if (target == null) {
            messages.send(sender, "others.player-not-found", "player", args[1]);
            return true;
        }
        List<PriceModifiers.Modifier> rows = modifiers.forPlayer(target.getUniqueId());
        if (rows.isEmpty()) {
            messages.send(sender, "modifier.list-empty", "player", target.getName());
            return true;
        }
        messages.send(sender, "modifier.list-header", "player", target.getName(),
                "count", String.valueOf(rows.size()));
        for (PriceModifiers.Modifier row : rows) {
            messages.send(sender, "modifier.list-line",
                    "scope", row.scope().name().toLowerCase(Locale.ROOT),
                    "target", row.scope() == PriceModifiers.Scope.GLOBAL ? "all" : row.targetId(),
                    "mode", row.mode().name().toLowerCase(Locale.ROOT),
                    "multiplier", String.valueOf(row.multiplier()));
        }
        return true;
    }

    private boolean addModifier(CommandSender sender, String[] args) {
        Messages messages = messages();
        if (!sender.hasPermission(ShopController.PERM_MODIFIERS)) {
            messages.send(sender, "no-permission");
            return true;
        }
        PriceModifiers.Scope scope;
        try {
            scope = PriceModifiers.Scope.valueOf(args[1].toUpperCase(Locale.ROOT));
        } catch (RuntimeException ex) {
            messages.send(sender, "modifier.usage");
            return true;
        }
        int index = 2;
        String playerArg = arg(args, index++);
        String shopArg = scope == PriceModifiers.Scope.GLOBAL ? "" : arg(args, index++);
        String itemArg = scope == PriceModifiers.Scope.ITEM ? arg(args, index++) : "";
        String valueArg = arg(args, index++);
        String modeArg = index < args.length ? arg(args, index) : "both";
        int expectedMax = index + 1;
        if (playerArg == null || valueArg == null || args.length > expectedMax
                || (scope != PriceModifiers.Scope.GLOBAL && shopArg == null)
                || (scope == PriceModifiers.Scope.ITEM && itemArg == null)) {
            messages.send(sender, "modifier.usage");
            return true;
        }
        Player target = playerLookup.apply(playerArg);
        if (target == null) {
            messages.send(sender, "others.player-not-found", "player", playerArg);
            return true;
        }
        PriceModifiers.Mode mode;
        try {
            mode = PriceModifiers.Mode.valueOf(modeArg.toUpperCase(Locale.ROOT));
        } catch (RuntimeException ex) {
            messages.send(sender, "modifier.usage");
            return true;
        }
        double value;
        try {
            value = ShopNumbers.parsePrice(valueArg, "modifier multiplier");
        } catch (IllegalArgumentException ex) {
            messages.send(sender, "modifier.invalid-value", "value", valueArg);
            return true;
        }
        ShopState state = states.get();
        String targetId = PriceModifiers.rowTarget(scope, shopArg, itemArg);
        if (scope != PriceModifiers.Scope.GLOBAL) {
            Optional<ShopDefinition> shop = state.registry().find(shopArg);
            if (shop.isEmpty()) {
                messages.send(sender, "shop.not-found", "shop", shopArg);
                return true;
            }
            if (scope == PriceModifiers.Scope.ITEM && shop.get().findItem(itemArg).isEmpty()) {
                messages.send(sender, "shop.item-not-found", "item", itemArg);
                return true;
            }
        }
        PriceModifiers.Modifier modifier = new PriceModifiers.Modifier(
                target.getUniqueId(), scope, targetId, mode, value);
        modifiers.add(modifier).whenComplete((ignored, error) -> deliver(sender, () -> {
            if (error != null) {
                logger.log(Level.WARNING, "shop: addmodifier failed", error);
                messages.send(sender, "error");
            } else {
                messages.send(sender, "modifier.added",
                        "player", target.getName(),
                        "scope", scope.name().toLowerCase(Locale.ROOT),
                        "target", scope == PriceModifiers.Scope.GLOBAL ? "all" : targetId,
                        "mode", mode.name().toLowerCase(Locale.ROOT),
                        "multiplier", String.valueOf(value));
            }
        }));
        return true;
    }

    private boolean resetModifier(CommandSender sender, String[] args) {
        Messages messages = messages();
        if (!sender.hasPermission(ShopController.PERM_MODIFIERS)) {
            messages.send(sender, "no-permission");
            return true;
        }
        PriceModifiers.Scope scope;
        try {
            scope = PriceModifiers.Scope.valueOf(args[1].toUpperCase(Locale.ROOT));
        } catch (RuntimeException ex) {
            messages.send(sender, "modifier.usage");
            return true;
        }
        int index = 2;
        String playerArg = arg(args, index++);
        String shopArg = scope == PriceModifiers.Scope.GLOBAL ? "" : arg(args, index++);
        String itemArg = scope == PriceModifiers.Scope.ITEM ? arg(args, index++) : "";
        String modeArg = index < args.length ? arg(args, index) : "both";
        int expectedMax = index + 1;
        if (playerArg == null || args.length > expectedMax
                || (scope != PriceModifiers.Scope.GLOBAL && shopArg == null)
                || (scope == PriceModifiers.Scope.ITEM && itemArg == null)) {
            messages.send(sender, "modifier.usage");
            return true;
        }
        Player target = playerLookup.apply(playerArg);
        if (target == null) {
            messages.send(sender, "others.player-not-found", "player", playerArg);
            return true;
        }
        PriceModifiers.Mode mode;
        try {
            mode = PriceModifiers.Mode.valueOf(modeArg.toUpperCase(Locale.ROOT));
        } catch (RuntimeException ex) {
            messages.send(sender, "modifier.usage");
            return true;
        }
        String targetId = PriceModifiers.rowTarget(scope, shopArg, itemArg);
        modifiers.remove(target.getUniqueId(), scope, targetId, mode).whenComplete((removed, error) ->
                deliver(sender, () -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "shop: resetmodifier failed", error);
                        messages.send(sender, "error");
                    } else if (removed == null || removed <= 0) {
                        messages.send(sender, "modifier.reset-none", "player", target.getName());
                    } else {
                        messages.send(sender, "modifier.reset-done",
                                "player", target.getName(), "count", String.valueOf(removed),
                                "scope", scope.name().toLowerCase(Locale.ROOT),
                                "target", scope == PriceModifiers.Scope.GLOBAL ? "all" : targetId);
                    }
                }));
        return true;
    }

    private static String arg(String[] args, int index) {
        if (index < 0 || index >= args.length) {
            return null;
        }
        String value = args[index];
        return value == null || value.isBlank() ? null : value;
    }

    private void deliver(CommandSender sender, Runnable task) {
        if (sender instanceof Player player) {
            if (!scheduler.executeForEntity(player, task)) {
                task.run();
            }
        } else {
            task.run();
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("worth")) {
            return args.length == 1 ? filter(List.of("hand"), args[0]) : List.of();
        }
        if (name.equals("sell")) {
            return args.length == 1 ? filter(List.of("hand", "handall", "all"), args[0]) : List.of();
        }
        if (name.equals("sellgui")) {
            return List.of();
        }
        // /shop
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("help", "check", "worth"));
            if (sender.hasPermission(ShopController.PERM_RELOAD)) {
                options.add("reload");
            }
            if (sender.hasPermission(ShopController.PERM_MODIFIERS)) {
                options.addAll(List.of("addmodifier", "resetmodifier", "checkmodifiers"));
            }
            for (ShopDefinition shop : states.get().registry().shops()) {
                options.add(shop.id());
            }
            options.addAll(onlineNames.get());
            return filter(options, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("addmodifier") || sub.equals("resetmodifier")) {
                return filter(List.of("global", "shop", "item"), args[1]);
            }
            if (sub.equals("checkmodifiers")) {
                return filter(onlineNames.get(), args[1]);
            }
            return filter(onlineNames.get(), args[1]);
        }
        if (args.length == 3 && (args[0].equalsIgnoreCase("addmodifier")
                || args[0].equalsIgnoreCase("resetmodifier"))) {
            return filter(onlineNames.get(), args[2]);
        }
        if (args.length >= 4 && (args[0].equalsIgnoreCase("addmodifier")
                || args[0].equalsIgnoreCase("resetmodifier"))
                && (args[1].equalsIgnoreCase("shop") || args[1].equalsIgnoreCase("item"))) {
            return filter(states.get().registry().shops().stream().map(ShopDefinition::id).toList(),
                    args[args.length - 1]);
        }
        return List.of();
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(lower)).distinct().toList();
    }
}
