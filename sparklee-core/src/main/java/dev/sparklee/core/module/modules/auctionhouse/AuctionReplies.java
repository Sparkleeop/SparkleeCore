package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.text.Messages;
import org.bukkit.entity.Player;

/** Shared command/GUI replies for claims and queued payouts. */
final class AuctionReplies {

    private AuctionReplies() {
    }

    static void sendClaimResult(Messages messages, Player player, AuctionService service,
            AuctionService.ClaimResult result) {
        if (result.error()) {
            messages.send(player, "error");
            return;
        }
        if (result.delivered() == 0 && result.remaining() == 0) {
            messages.send(player, "claims.none");
        } else if (result.delivered() > 0 && result.remaining() == 0) {
            messages.send(player, "claims.delivered", "count", String.valueOf(result.delivered()));
        } else if (result.delivered() > 0) {
            messages.send(player, "claims.partial",
                    "count", String.valueOf(result.delivered()),
                    "remaining", String.valueOf(result.remaining()));
        } else {
            messages.send(player, "claims.stuck", "remaining", String.valueOf(result.remaining()));
        }
        if (result.payoutsPaid() > 0) {
            messages.send(player, "payout.paid", "amount", service.format(result.payoutTotal()));
        }
    }
}
