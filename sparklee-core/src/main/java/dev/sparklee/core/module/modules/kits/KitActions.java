package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.Messages;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/**
 * Runs configured claim/error actions on the player's entity thread. Commands
 * are dispatched through the injected console/player command runners so tests
 * can verify them without a live server.
 */
public final class KitActions {

    /** Runs a command as the player; returns whether the command was handled. */
    @FunctionalInterface
    public interface PlayerCommands {
        boolean dispatch(Player player, String command);
    }

    private KitActions() {
    }

    public static void run(
            List<KitAction> actions,
            Player player,
            KitDefinition kit,
            Messages messages,
            KitsService.ConsoleCommands consoleCommands,
            PlayerCommands playerCommands,
            Logger logger) {
        Objects.requireNonNull(actions, "actions");
        if (actions.isEmpty() || player == null || kit == null) {
            return;
        }
        if (messages == null && hasTextAction(actions)) {
            logger.warning("kits: text actions for kit '" + kit.id()
                    + "' cannot run because no message bundle is available");
        }
        String playerName = player.getName() == null ? "" : player.getName();
        String kitName = KitsReplies.plainName(kit.name());
        for (KitAction action : actions) {
            try {
                switch (action.type()) {
                    case CONSOLE -> dispatchCommand(action, kit, playerName, kitName, false, player,
                            consoleCommands, playerCommands, logger);
                    case PLAYER -> dispatchCommand(action, kit, playerName, kitName, true, player,
                            consoleCommands, playerCommands, logger);
                    case MESSAGE -> {
                        if (messages != null) {
                            messages.sendTemplate(player, action.value(),
                                    "player", playerName, "kit", kitName, "kit_id", kit.id());
                        }
                    }
                    case SOUND -> playSound(player, action, kit, logger);
                    case TITLE -> {
                        if (messages != null) {
                            Component title = messages.renderTemplate(player, action.value(),
                                    "player", playerName, "kit", kitName, "kit_id", kit.id());
                            Component subtitle = action.subtitle().isEmpty()
                                    ? Component.empty()
                                    : messages.renderTemplate(player, action.subtitle(),
                                            "player", playerName, "kit", kitName, "kit_id", kit.id());
                            player.showTitle(Title.title(title, subtitle));
                        }
                    }
                    case ACTIONBAR -> {
                        if (messages != null) {
                            player.sendActionBar(messages.renderTemplate(player, action.value(),
                                    "player", playerName, "kit", kitName, "kit_id", kit.id()));
                        }
                    }
                }
            } catch (Throwable ex) {
                logger.log(Level.WARNING, "kits: action " + action.type().configKey()
                        + " failed for kit '" + kit.id() + "'", ex);
            }
        }
    }

    private static boolean hasTextAction(List<KitAction> actions) {
        for (KitAction action : actions) {
            if (action.type() == KitAction.Type.MESSAGE
                    || action.type() == KitAction.Type.TITLE
                    || action.type() == KitAction.Type.ACTIONBAR) {
                return true;
            }
        }
        return false;
    }

    private static void dispatchCommand(
            KitAction action,
            KitDefinition kit,
            String playerName,
            String kitName,
            boolean asPlayer,
            Player player,
            KitsService.ConsoleCommands consoleCommands,
            PlayerCommands playerCommands,
            Logger logger) {
        String command = replacePlaceholders(action.value(), playerName, kitName, kit.id());
        if (command.startsWith("/")) {
            command = command.substring(1).trim();
        }
        if (command.isEmpty()) {
            return;
        }
        try {
            if (asPlayer) {
                if (!playerCommands.dispatch(player, command)) {
                    logger.warning("kits: player command for kit '" + kit.id() + "' returned false: " + command);
                }
            } else if (!consoleCommands.dispatch(command)) {
                logger.warning("kits: console command for kit '" + kit.id() + "' returned false: " + command);
            }
        } catch (Throwable ex) {
            logger.log(Level.WARNING, "kits: command action failed for kit '" + kit.id() + "': " + command, ex);
        }
    }

    private static void playSound(Player player, KitAction action, KitDefinition kit, Logger logger) {
        String raw = action.value().trim();
        if (raw.isEmpty() || raw.equalsIgnoreCase("none")) {
            return;
        }
        try {
            if (org.bukkit.Bukkit.getServer() != null) {
                try {
                    Sound sound = Sound.valueOf(raw.toUpperCase(java.util.Locale.ROOT));
                    if (sound != null) {
                        player.playSound(player.getLocation(), sound, action.volume(), action.pitch());
                        return;
                    }
                } catch (RuntimeException ignored) {
                    // Unknown constant: fall through to the string overload below.
                }
            }
            player.playSound(player.getLocation(), raw.toLowerCase(java.util.Locale.ROOT),
                    action.volume(), action.pitch());
        } catch (RuntimeException ex) {
            logger.log(Level.WARNING, "kits: could not play sound '" + raw + "' in action for kit '"
                    + kit.id() + "'", ex);
        }
    }

    /** Replaces the literal command placeholders; used for legacy commands and menu buttons too. */
    public static String replacePlaceholders(String template, String playerName, String kitName, String kitId) {
        String out = template == null ? "" : template;
        out = out.replace("<player>", playerName).replace("%player%", playerName);
        out = out.replace("<kit>", kitName).replace("%kit%", kitName);
        out = out.replace("<kit_id>", kitId).replace("%kit_id%", kitId);
        return out;
    }
}
