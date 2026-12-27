package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * Pure rendering of per-state kit display items. Name, lore and status
 * support MiniMessage, legacy codes, hex, {@code <kit>}/{@code <player>}/
 * {@code <time>} placeholders and PlaceholderAPI through the shared text
 * service ({@link Messages#renderTemplate}).
 */
public final class KitDisplayRenderer {

    private KitDisplayRenderer() {
    }

    /** The display definition used for a state (state override, default section, or icon). */
    public static KitDisplay display(KitDefinition kit, KitDisplayState state) {
        return kit.displayFor(state);
    }

    public static String timeText(long remainingMillis) {
        return KitsTime.formatRemaining(Math.max(0, remainingMillis));
    }

    public static Component name(Messages messages, Player player, KitDefinition kit, KitDisplayState state) {
        KitDisplay display = kit.displayFor(state);
        String template = display.name() != null ? display.name() : kit.name();
        return messages.renderTemplate(player, template, pairs(player, kit, state, 0));
    }

    public static List<Component> lore(
            Messages messages,
            Player player,
            KitDefinition kit,
            KitDisplayState state,
            long remainingMillis) {
        KitDisplay display = kit.displayFor(state);
        String[] pairs = pairs(player, kit, state, remainingMillis);
        List<Component> lore = new ArrayList<>();
        for (String line : display.lore()) {
            lore.add(messages.renderTemplate(player, line, pairs));
        }
        if (display.status() != null && !display.status().isBlank()) {
            lore.add(messages.renderTemplate(player, display.status(), pairs));
        } else {
            Component status = defaultStatus(messages, player, state, pairs);
            if (status != null) {
                lore.add(status);
            }
            if (state == KitDisplayState.DEFAULT) {
                lore.add(messages.get(player, "gui.click-claim"));
            }
        }
        return List.copyOf(lore);
    }

    private static Component defaultStatus(
            Messages messages, Player player, KitDisplayState state, String[] pairs) {
        return switch (state) {
            case DEFAULT -> messages.get(player, "gui.status-available");
            case NO_PERMISSION -> messages.get(player, "gui.status-no-permission");
            case COOLDOWN -> messages.get(player, "gui.status-cooldown",
                    "time", valueOf(pairs, "time"));
            case ONE_TIME_CLAIMED -> messages.get(player, "gui.status-claimed");
            case ONE_TIME_REQUIREMENTS -> messages.get(player, "gui.status-requirements",
                    "requirements", valueOf(pairs, "requirements"));
        };
    }

    private static String valueOf(String[] pairs, String name) {
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (pairs[i].equals(name)) {
                return pairs[i + 1];
            }
        }
        return "";
    }

    private static String[] pairs(Player player, KitDefinition kit, KitDisplayState state, long remainingMillis) {
        String time = timeText(remainingMillis);
        StringBuilder requirements = new StringBuilder();
        for (KitRequirement requirement : kit.requirements()) {
            if (!requirement.oneTime()) {
                continue;
            }
            if (requirements.length() > 0) {
                requirements.append(", ");
            }
            requirements.append(KitsReplies.plainName(requirement.display()));
        }
        if (requirements.length() == 0) {
            for (KitRequirement requirement : kit.requirements()) {
                if (requirements.length() > 0) {
                    requirements.append(", ");
                }
                requirements.append(KitsReplies.plainName(requirement.display()));
            }
        }
        return new String[] {
                "kit", KitsReplies.plainName(kit.name()),
                "kit_id", kit.id(),
                "player", player == null || player.getName() == null ? "" : player.getName(),
                "time", time,
                "cooldown", time,
                "state", state.configKey(),
                "requirements", requirements.toString()
        };
    }
}
