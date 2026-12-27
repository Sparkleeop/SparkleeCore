package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.core.text.Messages;
import java.util.Objects;
import java.util.function.Function;
import org.bukkit.entity.Player;

/**
 * Immutable snapshot of the RTP module's configuration, language bundle and
 * money formatter. {@code /rtp reload` and the admin menu swap the whole
 * snapshot atomically, so readers never see a half-updated state.
 */
public record RtpState(RtpConfig config, Messages messages, Function<Double, String> money) {

    public RtpState {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(messages, "messages");
        Objects.requireNonNull(money, "money");
    }

    /** Formats a money amount using the active economy provider, or plain decimals when none is active. */
    public String formatMoney(double amount) {
        return money.apply(amount);
    }

    /** Plain-text display name of a destination for the given viewer. */
    public String displayName(Player player, Destination destination) {
        return RtpMenu.plain(messages.renderTemplate(player, destination.displayName()));
    }

    /** Safety rules snapshot for landing-spot scans. */
    public SafetyInspector.Rules rules() {
        return SafetyInspector.Rules.fromConfig(config);
    }
}
