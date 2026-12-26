package dev.sparklee.core.module.modules.lagclearer;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Locale;
import java.util.Objects;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /lagclear}: clears all dropped items immediately, region by region.
 * The summary reply is scheduled back on the requester's entity thread (or the
 * global thread for console) once every chunk has been processed.
 */
public final class LagClearerCommands implements CommandExecutor {

    public static final String PERMISSION = "sparklee.lagclearer.admin";
    private static final String COMMAND = "lagclear";

    private final LagClearer clearer;
    private final Messages messages;
    private final SparkleeScheduler scheduler;

    public LagClearerCommands(LagClearer clearer, Messages messages, SparkleeScheduler scheduler) {
        this.clearer = Objects.requireNonNull(clearer, "clearer");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (!command.getName().toLowerCase(Locale.ROOT).equals(COMMAND)) {
            return false;
        }
        if (args.length != 0) {
            messages.send(sender, "usage");
            return true;
        }
        messages.send(sender, "clearing");
        clearer.clear(result -> reply(sender,
                "cleared", "items", String.valueOf(result.items()), "chunks", String.valueOf(result.chunks())));
        return true;
    }

    private void reply(CommandSender sender, String key, String... placeholders) {
        Runnable send = () -> messages.send(sender, key, placeholders);
        if (sender instanceof Player player) {
            if (!scheduler.executeForEntity(player, send)) {
                send.run();
            }
        } else {
            scheduler.executeGlobal(send);
        }
    }
}
