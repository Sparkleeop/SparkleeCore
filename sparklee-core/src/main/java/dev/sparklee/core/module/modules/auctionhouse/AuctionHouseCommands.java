package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Arrays;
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
 * {@code /auctionhouse} (alias {@code /ah}): browse, sell held item, claims,
 * search, sorting, telemetry menus and admin recovery. Replies go through the
 * entity thread for players and the global thread for console.
 */
public final class AuctionHouseCommands implements CommandExecutor {

    public static final String PERMISSION_USE = "sparklee.auctionhouse.use";
    public static final String PERMISSION_STATS = "sparklee.auctionhouse.stats";
    public static final String PERMISSION_HISTORY = "sparklee.auctionhouse.history";
    public static final String PERMISSION_LOGS = "sparklee.auctionhouse.logs";
    public static final String PERMISSION_ADMIN = AuctionService.ADMIN_PERMISSION;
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
            return openBrowse(sender, AuctionQuery.defaults());
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        return switch (sub) {
            case "browse", "gui", "menu" -> {
                if (args.length != 1) {
                    reply(sender, () -> messages.send(sender, "usage"));
                    yield true;
                }
                yield openBrowse(sender, AuctionQuery.defaults());
            }
            case "help" -> {
                reply(sender, () -> sendHelp(sender));
                yield true;
            }
            case "sell" -> sell(sender, args);
            case "claims", "claim" -> claims(sender, args);
            case "search" -> search(sender, args);
            case "sort" -> sort(sender, args);
            case "category", "categories" -> category(sender, args);
            case "currency", "currencies" -> currency(sender, args);
            case "myitems", "my-items", "mylistings" -> myItems(sender, args);
            case "stats" -> stats(sender, args);
            case "history" -> history(sender, args);
            case "logs", "log" -> logs(sender, args);
            case "archive", "deleted", "recovery" -> archive(sender, args);
            case "admin" -> admin(sender, args);
            case "recover" -> adminRecover(sender, args, "recover");
            default -> {
                reply(sender, () -> messages.send(sender, "usage"));
                yield true;
            }
        };
    }

    private boolean openBrowse(CommandSender sender, AuctionQuery query) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        scheduler.executeForEntity(player, () -> gui.openBrowse(player, query, 0));
        return true;
    }

    private boolean sell(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length < 2 || args.length > 3) {
            reply(sender, () -> messages.send(sender, "sell.usage"));
            return true;
        }
        String currencyId = args.length == 3
                ? args[2].trim().toLowerCase(Locale.ROOT) : service.config().defaultCurrency();
        CurrencyWallet wallet = service.currencies().wallet(currencyId);
        double max = wallet == null ? service.config().maxPrice() : wallet.settings().maxPrice();
        Double price = parsePrice(args[1], max);
        if (price == null) {
            reply(sender, () -> messages.send(player, "sell.invalid-price",
                    "max", wallet == null ? service.formatExact(max, service.config().defaultCurrency())
                            : wallet.formatExact(max)));
            return true;
        }
        scheduler.executeForEntity(player, () -> service.sell(player, price, currencyId).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: sell failed", error);
                        messages.send(player, "error");
                        return;
                    }
                    AuctionReplies.sendSellResult(messages, player, service, result);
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

    private boolean search(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length == 1) {
            scheduler.executeForEntity(player, () -> {
                player.closeInventory();
                gui.inputManager().beginChat(player, AuctionQuery.defaults());
            });
            return true;
        }
        String text = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        return openBrowse(sender, AuctionQuery.defaults().withSearch(text));
    }

    private boolean sort(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length != 2) {
            reply(sender, () -> messages.send(player, "search.sort-usage"));
            return true;
        }
        AuctionSort sort;
        String raw = args[1].toLowerCase(Locale.ROOT);
        if (raw.equals("newest") || raw.equals("oldest") || raw.equals("price_low") || raw.equals("price_high")
                || raw.equals("rarity")) {
            sort = AuctionSort.parse(raw);
        } else {
            reply(sender, () -> messages.send(player, "search.sort-usage"));
            return true;
        }
        return openBrowse(sender, AuctionQuery.defaults().withSort(sort));
    }

    private boolean category(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length != 2) {
            reply(sender, () -> messages.send(player, "search.category-usage"));
            return true;
        }
        String id = args[1].trim().toLowerCase(Locale.ROOT);
        CategorySettings selected = service.config().categories().get(id);
        if (selected == null || !selected.enabled() || (!service.config().categoriesEnabled() && !id.equals("all"))) {
            reply(sender, () -> messages.send(player, "search.unknown-category", "category", id));
            return true;
        }
        return openBrowse(sender, AuctionQuery.defaults().withCategory(id));
    }

    private boolean currency(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length != 2) {
            reply(sender, () -> messages.send(player, "search.currency-usage"));
            return true;
        }
        String id = args[1].trim().toLowerCase(Locale.ROOT);
        if (id.equals("all") || id.equals("*")) {
            return openBrowse(sender, AuctionQuery.defaults().withCurrency(""));
        }
        if (service.currencies().wallet(id) == null) {
            reply(sender, () -> messages.send(player, "search.unknown-currency", "currency", id));
            return true;
        }
        return openBrowse(sender, AuctionQuery.defaults().withCurrency(id));
    }

    private boolean myItems(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        scheduler.executeForEntity(player, () -> gui.openMyItems(player, AuctionQuery.defaults(), 0));
        return true;
    }

    private boolean stats(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (!player.hasPermission(PERMISSION_STATS)) {
            reply(sender, () -> messages.send(player, "no-permission"));
            return true;
        }
        scheduler.executeForEntity(player, () -> gui.openStats(player, AuctionQuery.defaults()));
        return true;
    }

    private boolean history(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (!player.hasPermission(PERMISSION_HISTORY)) {
            reply(sender, () -> messages.send(player, "no-permission"));
            return true;
        }
        scheduler.executeForEntity(player, () -> gui.openHistory(player, AuctionQuery.defaults(), 0));
        return true;
    }

    private boolean logs(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (!player.hasPermission(PERMISSION_LOGS) && !player.hasPermission(PERMISSION_ADMIN)) {
            reply(sender, () -> messages.send(player, "no-permission"));
            return true;
        }
        scheduler.executeForEntity(player, () -> gui.openLogs(player, AuctionQuery.defaults(), 0));
        return true;
    }

    private boolean archive(CommandSender sender, String[] args) {
        if (!requireAdmin(sender)) {
            return true;
        }
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        int page = parsePage(args);
        scheduler.executeForEntity(player, () ->
                gui.openArchive(player, AuctionQuery.defaults(), page, AuctionMenu.Screen.ARCHIVE));
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (!requireAdmin(sender)) {
            return true;
        }
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length == 1) {
            scheduler.executeForEntity(player, () ->
                    gui.openArchive(player, AuctionQuery.defaults(), 0, AuctionMenu.Screen.ADMIN));
            return true;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("cancel") && args.length == 3) {
            return adminCancelOrDelete(player, args[2], false);
        }
        if ((action.equals("delete") || action.equals("remove")) && args.length == 3) {
            return adminCancelOrDelete(player, args[2], true);
        }
        if (action.equals("recover") && args.length == 3) {
            return adminRecover(sender, new String[] {"recover", args[2]}, "admin.recovered");
        }
        if (action.equals("archive") || action.equals("list")) {
            scheduler.executeForEntity(player, () ->
                    gui.openArchive(player, AuctionQuery.defaults(), 0, AuctionMenu.Screen.ADMIN));
            return true;
        }
        reply(sender, () -> messages.send(player, "admin.usage"));
        return true;
    }

    private boolean adminRecover(CommandSender sender, String[] args, String ignored) {
        if (!requireAdmin(sender)) {
            return true;
        }
        if (!(sender instanceof Player player)) {
            reply(sender, () -> messages.send(sender, "player-only"));
            return true;
        }
        if (args.length != 2) {
            reply(sender, () -> messages.send(player, "admin.usage"));
            return true;
        }
        String id = args[1];
        scheduler.executeForEntity(player, () -> service.adminRecover(player, id).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: admin recover failed", error);
                        messages.send(player, "error");
                        return;
                    }
                    gui.sendAdminResult(player, result, "admin.recovered");
                })));
        return true;
    }

    private boolean adminCancelOrDelete(Player player, String id, boolean delete) {
        scheduler.executeForEntity(player, () -> {
            var future = delete ? service.adminDelete(player, id) : service.adminCancel(player, id);
            future.whenComplete((result, error) -> scheduler.executeForEntity(player, () -> {
                if (error != null) {
                    logger.log(Level.WARNING, "auctionhouse: admin action failed", error);
                    messages.send(player, "error");
                    return;
                }
                gui.sendAdminResult(player, result, delete ? "admin.deleted" : "admin.cancelled");
            }));
        });
        return true;
    }

    private boolean requireAdmin(CommandSender sender) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            reply(sender, () -> messages.send(sender, "no-permission"));
            return false;
        }
        return true;
    }

    private static int parsePage(String[] args) {
        if (args.length >= 2) {
            try {
                return Math.max(0, Integer.parseInt(args[1]) - 1);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private void sendHelp(CommandSender sender) {
        messages.send(sender, "help.header");
        messages.send(sender, "help.browse");
        messages.send(sender, "help.sell");
        messages.send(sender, "help.claims");
        if (sender.hasPermission(PERMISSION_STATS)) {
            messages.send(sender, "help.stats");
        }
        if (sender.hasPermission(PERMISSION_HISTORY)) {
            messages.send(sender, "help.history");
        }
        if (sender.hasPermission(PERMISSION_LOGS)) {
            messages.send(sender, "help.logs");
        }
        if (sender.hasPermission(PERMISSION_ADMIN)) {
            messages.send(sender, "help.admin");
        }
    }

    private void reply(CommandSender sender, Runnable action) {
        if (sender instanceof Player player) {
            scheduler.executeForEntity(player, action);
        } else {
            scheduler.executeGlobal(action);
        }
    }

    /** Parses a positive price up to {@code max}, optionally abbreviated with k/m/b/t. */
    static Double parsePrice(String raw, double max) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(\\d+(?:\\.\\d+)?)([kKmMbBtT]?)").matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        try {
            double value = Double.parseDouble(matcher.group(1));
            value *= switch (matcher.group(2).toLowerCase(Locale.ROOT)) {
                case "k" -> 1_000.0;
                case "m" -> 1_000_000.0;
                case "b" -> 1_000_000_000.0;
                case "t" -> 1_000_000_000_000.0;
                default -> 1.0;
            };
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
