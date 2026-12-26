package dev.sparklee.core.module.modules.economy;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /balance [player]}, {@code /pay <player> <amount>} and
 * {@code /eco give|take|set <player> <amount>}.
 *
 * <p>All money operations go through the single active {@link MoneyProvider}.
 * Replies are scheduled on the requester's entity thread (global thread for
 * console) and payments notify the payee on their own entity thread, which is
 * what Folia requires. Only plain values cross threads.
 */
public final class EconomyCommands implements CommandExecutor {

    public static final String PERMISSION_USE = "sparklee.economy.use";
    public static final String PERMISSION_ADMIN = "sparklee.economy.admin";
    private static final String BALANCE = "balance";
    private static final String PAY = "pay";
    private static final String ECO = "eco";

    private final MoneyProvider provider;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Function<String, Player> playersByName;

    public EconomyCommands(MoneyProvider provider, Messages messages, SparkleeScheduler scheduler, Logger logger) {
        this(provider, messages, scheduler, logger, Bukkit::getPlayerExact);
    }

    /** Test seam: player lookups without needing a running server. */
    EconomyCommands(MoneyProvider provider, Messages messages, SparkleeScheduler scheduler, Logger logger,
            Function<String, Player> playersByName) {
        this.provider = Objects.requireNonNull(provider, "provider");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.playersByName = Objects.requireNonNull(playersByName, "playersByName");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        boolean admin = name.equals(ECO);
        if (!admin && !name.equals(BALANCE) && !name.equals(PAY)) {
            return false;
        }
        if (!sender.hasPermission(admin ? PERMISSION_ADMIN : PERMISSION_USE)) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (!admin && !(sender instanceof Player)) {
            messages.send(sender, "player-only");
            return true;
        }
        return switch (name) {
            case BALANCE -> balance((Player) sender, args);
            case PAY -> pay((Player) sender, args);
            case ECO -> eco(sender, args);
            default -> false;
        };
    }

    private boolean balance(Player player, String[] args) {
        if (args.length > 1) {
            messages.send(player, "balance.usage");
            return true;
        }
        Player target = player;
        if (args.length == 1) {
            target = playersByName.apply(args[0]);
            if (target == null) {
                messages.send(player, "invalid-player", "player", args[0]);
                return true;
            }
        }
        boolean self = target.getUniqueId().equals(player.getUniqueId());
        String targetName = target.getName();
        provider.balance(target.getUniqueId(), targetName).whenComplete((balance, error) -> {
            if (error != null || balance == null) {
                failed("balance", error);
                reply(player, () -> messages.send(player, "error"));
                return;
            }
            String formatted = provider.format(balance);
            reply(player, () -> {
                if (self) {
                    messages.send(player, "balance.self", "amount", formatted);
                } else {
                    messages.send(player, "balance.other", "player", targetName, "amount", formatted);
                }
            });
        });
        return true;
    }

    private boolean pay(Player player, String[] args) {
        if (args.length != 2) {
            messages.send(player, "pay.usage");
            return true;
        }
        Double amount = Amounts.parse(args[1], false);
        if (amount == null) {
            messages.send(player, "invalid-amount");
            return true;
        }
        Player target = playersByName.apply(args[0]);
        if (target == null) {
            messages.send(player, "invalid-player", "player", args[0]);
            return true;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            messages.send(player, "pay.self");
            return true;
        }
        UUID senderId = player.getUniqueId();
        String senderName = player.getName();
        UUID targetId = target.getUniqueId();
        String targetName = target.getName();
        String formatted = provider.format(amount);

        provider.withdraw(senderId, senderName, amount).whenComplete((withdrawn, withdrawError) -> {
            if (withdrawError != null) {
                failed("pay withdraw", withdrawError);
                reply(player, () -> messages.send(player, "error"));
                return;
            }
            if (!Boolean.TRUE.equals(withdrawn)) {
                reply(player, () -> messages.send(player,
                        "pay.insufficient", "player", targetName, "amount", formatted));
                return;
            }
            provider.deposit(targetId, targetName, amount).whenComplete((deposited, depositError) -> {
                if (depositError != null || !Boolean.TRUE.equals(deposited)) {
                    if (depositError != null) {
                        failed("pay deposit", depositError);
                    } else {
                        logger.warning("economy: provider refused the payment deposit for " + targetName
                                + "; refunding " + senderName);
                    }
                    refund(player, senderId, senderName, amount, targetName);
                    return;
                }
                reply(player, () -> messages.send(player,
                        "pay.sent", "player", targetName, "amount", formatted));
                reply(target, () -> messages.send(target,
                        "pay.received", "player", senderName, "amount", formatted));
            });
        });
        return true;
    }

    private void refund(Player sender, UUID senderId, String senderName, double amount, String targetName) {
        provider.deposit(senderId, senderName, amount).whenComplete((refunded, refundError) -> {
            if (refundError != null) {
                failed("pay refund", refundError);
            } else if (!Boolean.TRUE.equals(refunded)) {
                logger.log(Level.SEVERE, "economy: provider refused the refund of " + amount
                        + " to " + senderName + " after a failed payment to " + targetName);
            }
            reply(sender, () -> messages.send(sender, "error"));
        });
    }

    private boolean eco(CommandSender sender, String[] args) {
        if (args.length != 3) {
            messages.send(sender, "eco.usage");
            return true;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        boolean setBalance = action.equals("set");
        if (!action.equals("give") && !action.equals("take") && !setBalance) {
            messages.send(sender, "eco.usage");
            return true;
        }
        Double amount = Amounts.parse(args[2], setBalance);
        if (amount == null) {
            messages.send(sender, setBalance ? "invalid-balance" : "invalid-amount");
            return true;
        }
        Player target = playersByName.apply(args[1]);
        if (target == null) {
            messages.send(sender, "invalid-player", "player", args[1]);
            return true;
        }
        UUID targetId = target.getUniqueId();
        String targetName = target.getName();
        String formatted = provider.format(amount);
        CompletableFuture<Boolean> operation = switch (action) {
            case "give" -> provider.deposit(targetId, targetName, amount);
            case "take" -> provider.withdraw(targetId, targetName, amount);
            default -> provider.set(targetId, targetName, amount);
        };
        String successKey = switch (action) {
            case "give" -> "eco.given";
            case "take" -> "eco.taken";
            default -> "eco.set";
        };
        operation.whenComplete((changed, error) -> {
            if (error != null) {
                failed("eco " + action, error);
                reply(sender, () -> messages.send(sender, "error"));
                return;
            }
            if (!Boolean.TRUE.equals(changed)) {
                reply(sender, () -> messages.send(sender, "eco.failed", "player", targetName));
                return;
            }
            reply(sender, () -> messages.send(sender, successKey, "player", targetName, "amount", formatted));
        });
        return true;
    }

    /** Sends a reply on the requester's entity thread, or the global thread for console. */
    private void reply(CommandSender sender, Runnable action) {
        if (sender instanceof Player player) {
            scheduler.executeForEntity(player, action);
        } else {
            scheduler.executeGlobal(action);
        }
    }

    private void failed(String action, Throwable error) {
        if (error != null) {
            logger.log(Level.WARNING, "economy: " + action + " failed", error);
        } else {
            logger.warning("economy: " + action + " returned no balance");
        }
    }
}
