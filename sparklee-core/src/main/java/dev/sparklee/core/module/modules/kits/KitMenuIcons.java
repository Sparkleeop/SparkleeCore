package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * Pure rendering helpers for kit menu icons. Kept separate from Bukkit
 * inventory creation so the name, lore and status lines can be tested without
 * a live server registry.
 */
public final class KitMenuIcons {

    private KitMenuIcons() {
    }

    /** Display name for an icon: the icon's custom name, otherwise the kit's name. */
    public static Component displayName(Messages messages, Player player, KitMenu.Entry entry) {
        String template = entry.kit().icon().name() != null
                ? entry.kit().icon().name()
                : entry.kit().name();
        return messages.renderTemplate(player, template);
    }

    /** Full lore: configured icon lore first, then the availability/status lines. */
    public static List<Component> lore(Messages messages, Player player, KitMenu.Entry entry) {
        List<Component> lore = new ArrayList<>();
        for (String line : entry.kit().icon().lore()) {
            lore.add(messages.renderTemplate(player, line));
        }
        switch (entry.status()) {
            case AVAILABLE -> {
                lore.add(messages.get(player, "gui.status-available"));
                lore.add(messages.get(player, "gui.click-claim"));
            }
            case COOLDOWN -> lore.add(messages.get(player, "gui.status-cooldown",
                    "time", KitsTime.formatRemaining(entry.cooldownRemainingMillis())));
            case CLAIMED -> lore.add(messages.get(player, "gui.status-claimed"));
        }
        return List.copyOf(lore);
    }
}
