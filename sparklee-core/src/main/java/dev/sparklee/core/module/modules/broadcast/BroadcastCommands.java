package dev.sparklee.core.module.modules.broadcast;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Collection;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /broadcast <message>}: sends the configured format to every online
 * player. Each delivery is scheduled on that player's entity thread, which is
 * what Folia requires.
 */
public final class BroadcastCommands implements CommandExecutor {

    public static final String PERMISSION = "sparklee.broadcast.use";

    private final String format;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Supplier<? extends Collection<? extends Player>> onlinePlayers;

    public BroadcastCommands(BroadcastConfig config, Messages messages, SparkleeScheduler scheduler, Logger logger) {
        this(config, messages, scheduler, logger, Bukkit::getOnlinePlayers);
    }

    /** Test seam: supplies online players without needing a running server. */
    BroadcastCommands(BroadcastConfig config, Messages messages, SparkleeScheduler scheduler, Logger logger,
            Supplier<? extends Collection<? extends Player>> onlinePlayers) {
        Objects.requireNonNull(config, "config");
        this.format = config.format();
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.onlinePlayers = Objects.requireNonNull(onlinePlayers, "onlinePlayers");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (args.length == 0) {
            messages.send(sender, "usage");
            return true;
        }
        String message = String.join(" ", args).trim();
        if (message.isEmpty()) {
            messages.send(sender, "usage");
            return true;
        }
        String senderName = sender.getName() == null ? "Console" : sender.getName();
        String[] placeholders = {"message", message, "player", senderName};

        int delivered = 0;
        for (Player recipient : onlinePlayers.get()) {
            if (scheduler.executeForEntity(recipient,
                    () -> messages.sendTemplate(recipient, format, placeholders))) {
                delivered++;
            }
        }
        logger.info("broadcast from " + senderName + ": " + message);
        messages.send(sender, "sent", "count", String.valueOf(delivered));
        return true;
    }
}
