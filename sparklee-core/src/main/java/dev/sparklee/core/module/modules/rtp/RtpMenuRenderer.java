package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.core.module.modules.rtp.RtpMenuModel.Entry;
import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Turns a menu model into resolved icon material, name and lore components.
 * Kept free of Bukkit inventory calls so every screen's texts can be checked
 * in headless unit tests; {@link BukkitRtpMenuView} only wraps the result in
 * item stacks.
 */
public final class RtpMenuRenderer {

    private RtpMenuRenderer() {
    }

    /** Resolved look of one menu slot. */
    public record RenderedIcon(Material material, Component name, List<Component> lore) {
    }

    /** Rendered inventory title for the model. */
    public static Component title(RtpState state, RtpMenuModel model, Player player) {
        List<String> pairs = new ArrayList<>();
        pairs.add("player");
        pairs.add(player.getName());
        Destination destination = model.destinationId() == null
                ? null
                : state.config().destinations().get(model.destinationId());
        if (destination != null) {
            pairs.add("destination");
            pairs.add(state.displayName(player, destination));
        }
        return state.messages().renderTemplate(player, model.title(), pairs.toArray(String[]::new));
    }

    /** Resolves the icon placed in {@code entry}'s slot. */
    public static RenderedIcon render(RtpState state, RtpMenuModel model, Entry entry, Player player) {
        RtpConfig config = state.config();
        Messages messages = state.messages();
        RtpConfig.AdminConfig admin = config.admin();
        Destination destination = entry.destinationId() == null
                ? null
                : config.destinations().get(entry.destinationId());
        return switch (entry.kind()) {
            case FILLER -> {
                RtpIcon filler = switch (model.type()) {
                    case MAIN -> config.menu().filler();
                    case ADMIN_LIST -> admin.filler();
                    case ADMIN_EDIT -> admin.editFiller();
                };
                yield renderIcon(messages, player, filler, new String[0]);
            }
            case DESTINATION -> {
                if (destination == null) {
                    RtpIcon filler = model.type() == RtpMenuModel.Type.MAIN
                            ? config.menu().filler()
                            : admin.filler();
                    yield renderIcon(messages, player, filler, new String[0]);
                }
                yield renderIcon(messages, player, destination.icon(),
                        RtpMenu.destinationPlaceholders(state, model, destination, player, messages));
            }
            case TOGGLE -> {
                if (destination == null) {
                    yield renderIcon(messages, player, admin.editFiller(), new String[0]);
                }
                String stateText = RtpMenu.plain(messages.get(player,
                        destination.enabled() ? "menu.enabled" : "menu.disabled"));
                String[] pairs = withDestination(state, model, destination, player, messages,
                        "state", stateText);
                RtpConfig.ToggleButton toggle = admin.toggle();
                Material material = destination.enabled() ? toggle.material() : toggle.disabledMaterial();
                yield new RenderedIcon(material,
                        messages.renderTemplate(player, toggle.name(), pairs),
                        renderLore(messages, player, toggle.lore(), pairs));
            }
            case MIN_RADIUS -> renderStepper(state, model, destination, player, admin.minRadius(),
                    destination == null ? 0 : destination.minRadius());
            case MAX_RADIUS -> renderStepper(state, model, destination, player, admin.maxRadius(),
                    destination == null ? 0 : destination.maxRadius());
            case COOLDOWN -> renderStepper(state, model, destination, player, admin.cooldown(),
                    destination == null ? 0 : destination.effectiveCooldownSeconds(config.settings()));
            case BACK -> {
                RtpConfig.BackButton back = admin.back();
                String[] pairs = destination == null
                        ? new String[] {"player", player.getName()}
                        : withDestination(state, model, destination, player, messages);
                yield new RenderedIcon(back.material(),
                        messages.renderTemplate(player, back.name(), pairs),
                        renderLore(messages, player, back.lore(), pairs));
            }
        };
    }

    private static RenderedIcon renderStepper(RtpState state, RtpMenuModel model, Destination destination,
            Player player, RtpConfig.StepperButton button, int value) {
        Messages messages = state.messages();
        if (destination == null) {
            return renderIcon(messages, player, state.config().admin().editFiller(), new String[0]);
        }
        String[] pairs = withDestination(state, model, destination, player, messages,
                "value", String.valueOf(value),
                "step", String.valueOf(button.step()));
        return new RenderedIcon(button.material(),
                messages.renderTemplate(player, button.name(), pairs),
                renderLore(messages, player, button.lore(), pairs));
    }

    private static String[] withDestination(RtpState state, RtpMenuModel model, Destination destination,
            Player player, Messages messages, String... extra) {
        String[] base = RtpMenu.destinationPlaceholders(state, model, destination, player, messages);
        String[] out = new String[base.length + extra.length];
        System.arraycopy(base, 0, out, 0, base.length);
        System.arraycopy(extra, 0, out, base.length, extra.length);
        return out;
    }

    private static RenderedIcon renderIcon(Messages messages, Player player, RtpIcon icon, String[] pairs) {
        return new RenderedIcon(icon.material(),
                messages.renderTemplate(player, icon.name(), pairs),
                renderLore(messages, player, icon.lore(), pairs));
    }

    private static List<Component> renderLore(Messages messages, Player player, List<String> lines, String[] pairs) {
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(messages.renderTemplate(player, line, pairs));
        }
        return out;
    }
}
