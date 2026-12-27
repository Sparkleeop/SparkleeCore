package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.Messages;
import java.util.regex.Pattern;
import org.bukkit.entity.Player;

/** Renders claim outcomes through the {@code kits} message bundle. */
final class KitsReplies {

    private static final Pattern FORMAT_CODE =
            Pattern.compile("[&\u00a7](#[0-9A-Fa-f]{6}|[0-9A-FK-ORa-fk-or])");
    private static final Pattern MINI_TAG = Pattern.compile("<[^<>]+>");

    private KitsReplies() {
    }

    /** Plain display text from a configured name template, safe as a message placeholder. */
    static String plainName(String template) {
        if (template == null) {
            return "";
        }
        String text = FORMAT_CODE.matcher(template).replaceAll("");
        text = MINI_TAG.matcher(text).replaceAll("");
        return text.trim();
    }

    /** Sends the reply for a claim result. Call on the player's entity thread. */
    static void sendClaim(Messages messages, Player player, KitsService.ClaimResult result) {
        if (result == null) {
            messages.send(player, "error");
            return;
        }
        String kitName = result.kit() == null
                ? plainName(result.requested())
                : plainName(result.kit().name());
        String playerName = player.getName() == null ? "" : player.getName();
        switch (result.outcome()) {
            case CLAIMED -> messages.send(player, "claim.claimed", "kit", kitName);
            case NOT_FOUND -> messages.send(player, "claim.not-found", "kit", kitName);
            case NO_PERMISSION -> messages.send(player, "claim.no-permission", "kit", kitName);
            case ONE_TIME_CLAIMED -> messages.send(player, "claim.one-time-claimed", "kit", kitName);
            case COOLDOWN -> messages.send(player, "claim.cooldown",
                    "kit", kitName,
                    "time", KitsTime.formatRemaining(result.cooldownRemainingMillis()));
            case INVENTORY_FULL -> messages.send(player, "claim.inventory-full", "kit", kitName);
            case CHANGED -> messages.send(player, "claim.changed");
            case REQUIREMENT -> {
                String detail = result.detail() == null ? "" : result.detail();
                if (result.customMessage() && !detail.isEmpty()) {
                    messages.sendTemplate(player, detail, "kit", kitName, "player", playerName,
                            "kit_id", result.kit() == null ? "" : result.kit().id());
                } else {
                    messages.send(player, "claim.requirement-failed", "kit", kitName,
                            "requirement", detail);
                }
            }
            case PAYMENT_FAILED -> messages.send(player, "claim.payment-failed", "kit", kitName,
                    "price", result.detail() == null ? "" : result.detail());
            case NO_ECONOMY -> messages.send(player, "claim.no-economy", "kit", kitName);
            case SKIPPED -> {
                // Nothing to tell the player; the first-join kit was already delivered.
            }
            case ERROR -> messages.send(player, "error");
        }
    }
}
