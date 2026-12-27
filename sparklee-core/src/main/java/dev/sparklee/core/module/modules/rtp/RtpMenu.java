package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.core.module.modules.rtp.RtpMenuModel.Entry;
import dev.sparklee.core.module.modules.rtp.RtpMenuModel.Kind;
import dev.sparklee.core.module.modules.rtp.RtpMenuModel.Type;
import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.entity.Player;

/**
 * Pure builders for the three RTP menu screens: the player destination menu,
 * the admin destination list and the admin edit screen for one destination.
 */
public final class RtpMenu {

    private RtpMenu() {
    }

    /** Builds the main menu from the destination list and each destination's cooldown expiry. */
    public static RtpMenuModel main(RtpState state, Player player, long now, Map<String, Long> cooldownExpires) {
        RtpConfig config = state.config();
        RtpConfig.Settings settings = config.settings();
        Map<String, Long> left = new LinkedHashMap<>();
        Map<Integer, String> destinationsAt = new LinkedHashMap<>();
        for (Destination destination : config.destinations().values()) {
            long expiry = cooldownExpires == null ? 0L : cooldownExpires.getOrDefault(destination.id(), 0L);
            long remaining = Math.max(0L, expiry - now);
            int cooldownSeconds = destination.effectiveCooldownSeconds(settings);
            if (cooldownSeconds <= 0 || player.hasPermission(RtpController.PERM_BYPASS_COOLDOWN)) {
                remaining = 0L;
            }
            left.put(destination.id(), remaining);
            destinationsAt.put(destination.slot(), destination.id());
        }
        return new RtpMenuModel(Type.MAIN, config.menu().title(), config.menu().size(), null,
                entries(config.menu().size(), destinationsAt), left);
    }

    /** Builds the admin destination list, reusing each destination's configured slot. */
    public static RtpMenuModel adminList(RtpState state) {
        RtpConfig config = state.config();
        Map<Integer, String> destinationsAt = new LinkedHashMap<>();
        for (Destination destination : config.destinations().values()) {
            destinationsAt.put(destination.slot(), destination.id());
        }
        return new RtpMenuModel(Type.ADMIN_LIST, config.admin().title(), config.admin().size(), null,
                entries(config.admin().size(), destinationsAt), Map.of());
    }

    /** Builds the edit screen for one destination with the toggle, range, cooldown and back buttons. */
    public static RtpMenuModel adminEdit(RtpState state, Destination destination) {
        RtpConfig.AdminConfig admin = state.config().admin();
        int size = admin.editSize();
        Map<Integer, Kind> buttons = new LinkedHashMap<>();
        buttons.put(admin.toggle().slot(), Kind.TOGGLE);
        buttons.put(admin.minRadius().slot(), Kind.MIN_RADIUS);
        buttons.put(admin.maxRadius().slot(), Kind.MAX_RADIUS);
        buttons.put(admin.cooldown().slot(), Kind.COOLDOWN);
        buttons.put(admin.back().slot(), Kind.BACK);
        List<Entry> entries = new ArrayList<>(size);
        for (int slot = 0; slot < size; slot++) {
            Kind kind = buttons.get(slot);
            entries.add(new Entry(slot, kind == null ? Kind.FILLER : kind,
                    kind == null ? null : destination.id()));
        }
        return new RtpMenuModel(Type.ADMIN_EDIT, admin.editTitle(), size, destination.id(), entries, Map.of());
    }

    /** Availability of a destination for a player, in priority order. */
    public static RtpMenuStatus status(RtpState state, Player player, Destination destination, long cooldownLeftMillis) {
        RtpConfig config = state.config();
        if (!destination.enabled()) {
            return RtpMenuStatus.DISABLED;
        }
        if (RtpConfig.isBlockedWorld(config, destination.world())) {
            return RtpMenuStatus.WORLD_BLOCKED;
        }
        if (!destination.permission().isEmpty() && !player.hasPermission(destination.permission())) {
            return RtpMenuStatus.LOCKED;
        }
        if (cooldownLeftMillis > 0
                && destination.effectiveCooldownSeconds(config.settings()) > 0
                && !player.hasPermission(RtpController.PERM_BYPASS_COOLDOWN)) {
            return RtpMenuStatus.COOLDOWN;
        }
        return RtpMenuStatus.AVAILABLE;
    }

    private static List<Entry> entries(int size, Map<Integer, String> destinationsAt) {
        List<Entry> entries = new ArrayList<>(size);
        for (int slot = 0; slot < size; slot++) {
            String destinationId = destinationsAt.get(slot);
            entries.add(new Entry(slot, destinationId == null ? Kind.FILLER : Kind.DESTINATION, destinationId));
        }
        return entries;
    }

    /** Placeholders available to every destination icon in every screen. */
    static String[] destinationPlaceholders(RtpState state, RtpMenuModel model, Destination destination,
            Player player, Messages messages) {
        RtpConfig.Settings settings = state.config().settings();
        long left = model.cooldownLeftMillis().getOrDefault(destination.id(), 0L);
        String cooldownText;
        if (model.type() == Type.MAIN) {
            cooldownText = left > 0
                    ? RtpTime.format(left)
                    : plain(messages.get(player, "menu.ready"));
        } else {
            int seconds = destination.effectiveCooldownSeconds(settings);
            cooldownText = seconds <= 0 ? plain(messages.get(player, "menu.ready")) : RtpTime.formatSeconds(seconds);
        }
        String statusText;
        if (model.type() == Type.MAIN) {
            statusText = plain(messages.get(player, status(state, player, destination, left).langKey()));
        } else {
            statusText = plain(messages.get(player, destination.enabled() ? "menu.enabled" : "menu.disabled"));
        }
        String costText = destination.cost() <= 0d
                ? plain(messages.get(player, "menu.free"))
                : state.formatMoney(destination.cost());
        String display = plain(messages.renderTemplate(player, destination.displayName()));
        return new String[] {
                "destination", display,
                "id", destination.id(),
                "player", player.getName(),
                "world", destination.world(),
                "min_radius", String.valueOf(destination.minRadius()),
                "max_radius", String.valueOf(destination.maxRadius()),
                "range", destination.minRadius() + " - " + destination.maxRadius(),
                "cooldown", cooldownText,
                "cooldown_left", RtpTime.format(left),
                "cooldown_seconds", String.valueOf(destination.effectiveCooldownSeconds(settings)),
                "status", statusText,
                "cost", costText
        };
    }

    /** Renders a component to plain text for use as a placeholder value. */
    static String plain(net.kyori.adventure.text.Component component) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(component);
    }
}
