package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /auctionhouse} (alias {@code /ah}): browse, sell held item, claims and help.
 * Replies go through the entity thread for players and the global thread for console.
 */
public final class AuctionHouseCommands implements CommandExecutor {

    public static final String PERMISSION_USE = "sparklee.auctionhouse.use";
    public static final String COMMAND_NAME = "auctionhouse";
    public static final String ALIAS = "ah";

    private final AuctionService service;
    private final AuctionGuiController gui;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;

    public AuctionHouseCommands(
            AuctionService service,
            AuctionGuiController gui,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger) {
        this.service = Objects.requireNonNull(service, "service");
        this.gui = Objects.requireNonNull(gui, "gui");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (!name.equals(COMMAND_NAME) && !name.equals(ALIAS)) {
            return false;
        }
        if (!sender.hasPermission(PERMISSION_USE)) {
            reply(sender, () -> messages.send(sender, "no-permission"));
            return true;
        }
        if (args.length == 0) {
            return openBrowse(sender);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        return switch (sub) {
            case "browse", "gui", "menu" -> {
                if (args.length != 1) {
                    reply(sender, () -> messages.send(sender, "usage"));
                    yield true;
                }
                yield openBrowse(sender);
            }
            case "help" -> {
                reply(sender, () -> sendHelp(sender));
                yield true;
            }
            case "sell" -> sell(sender, args);
            case "claims", "claim" -> claims(sender, args);
            default -> {
                reply(sender, () -> messages.send(sender, "usage"));
                yield true;
            }
        };
    }

    private boolean openBrowse(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        scheduler.executeForEntity(player, () -> gui.openBrowse(player, 0));
        return true;
    }

    private boolean sell(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length != 2) {
            reply(sender, () -> messages.send(sender, "sell.usage"));
            return true;
        }
        Double price = parsePrice(args[1], service.config().maxPrice());
        if (price == null) {
            reply(sender, () -> messages.send(player, "sell.invalid-price",
                    "max", service.format(service.config().maxPrice())));
            return true;
        }
        scheduler.executeForEntity(player, () -> service.sell(player, price).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: sell failed", error);
                        messages.send(player, "error");
                        return;
                    }
                    switch (result.outcome()) {
                        case LISTED -> messages.send(player, "sell.listed",
                                "price", service.format(result.listing().price()),
                                "fee", service.format(result.fee()));
                        case MAX_LISTINGS -> messages.send(player, "sell.max-listings",
                                "max", String.valueOf(service.config().maxListingsPerPlayer()));
                        case INSUFFICIENT_FEE -> messages.send(player, "sell.insufficient-fee",
                                "fee", service.format(result.fee()));
                        case ITEM_MISSING -> messages.send(player, "sell.item-missing");
                        case NO_ITEM -> messages.send(player, "sell.no-item");
                        case INVALID_PRICE -> messages.send(player, "sell.invalid-price",
                                "max", service.format(service.config().maxPrice()));
                        case ERROR -> messages.send(player, "error");
                    }
                })));
        return true;
    }

    private boolean claims(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length != 1) {
            reply(sender, () -> messages.send(player, "claims.usage"));
            return true;
        }
        scheduler.executeForEntity(player, () -> service.claims(player).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: claims failed", error);
                        messages.send(player, "error");
                        return;
                    }
                    AuctionReplies.sendClaimResult(messages, player, service, result);
                })));
        return true;
    }

    private void sendHelp(CommandSender sender) {
        messages.send(sender, "help.header");
        messages.send(sender, "help.browse");
        messages.send(sender, "help.sell");
        messages.send(sender, "help.claims");
    }

    private void reply(CommandSender sender, Runnable action) {
        if (sender instanceof Player player) {
            scheduler.executeForEntity(player, action);
        } else {
            scheduler.executeGlobal(action);
        }
    }

    /** Parses a plain positive price up to {@code max}; returns null when invalid. */
    static Double parsePrice(String raw, double max) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (!text.matches("\\d+(\\.\\d+)?")) {
            return null;
        }
        try {
            double value = Double.parseDouble(text);
            if (!Double.isFinite(value) || value <= 0 || value > max) {
                return null;
            }
            return value;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** Test seam: player lookups by name are not needed here; UUID is enough. */
    static UUID idOf(Player player) {
        return player.getUniqueId();
    }
}
