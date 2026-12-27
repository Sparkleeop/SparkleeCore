package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.text.Messages;
import org.bukkit.entity.Player;

/** Shared command/GUI replies for claims, selling and admin actions. */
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
        if (!result.payoutsByCurrency().isEmpty()) {
            for (var entry : result.payoutsByCurrency().entrySet()) {
                messages.send(player, "payout.paid", "amount",
                        service.format(entry.getValue(), entry.getKey()));
            }
        } else if (result.payoutsPaid() > 0) {
            messages.send(player, "payout.paid", "amount",
                    service.format(result.payoutTotal(), service.config().defaultCurrency()));
        }
    }

    static void sendSellResult(Messages messages, Player player, AuctionService service,
            AuctionService.SellResult result) {
        String currency = result.listing() != null
                ? result.listing().currencyId()
                : result.currencyId() != null ? result.currencyId() : service.config().defaultCurrency();
        switch (result.outcome()) {
            case LISTED -> messages.send(player, "sell.listed",
                    "price", service.format(result.listing().price(), result.listing().currencyId()),
                    "fee", service.format(result.fee(), result.listing().currencyId()));
            case INVALID_PRICE -> messages.send(player, "sell.invalid-price",
                    "max", service.formatExact(
                            service.currencies().walletOrDefault(currency).settings().maxPrice(), currency));
            case NO_ITEM -> messages.send(player, "sell.no-item");
            case MAX_LISTINGS -> messages.send(player, "sell.max-listings",
                    "max", result.error() == null ? String.valueOf(service.config().maxListingsPerPlayer())
                            : result.error());
            case SERVER_FULL -> messages.send(player, "sell.server-full");
            case INSUFFICIENT_FEE -> messages.send(player, "sell.insufficient-fee",
                    "fee", service.format(result.fee(), currency));
            case CURRENCY_UNAVAILABLE -> messages.send(player, "sell.currency-unavailable",
                    "reason", result.error() == null ? "" : result.error());
            case BLACKLISTED -> messages.send(player, "sell.blacklisted",
                    "reason", result.error() == null ? "" : result.error());
            case ITEM_MISSING -> messages.send(player, "sell.item-missing");
            case ERROR -> messages.send(player, "error");
        }
    }
}
