package dev.sparklee.core.module.modules.auctionhouse;

/** Discord webhook settings. Disabled by default; the URL is never logged. */
public record WebhookSettings(
        boolean enabled,
        String url,
        boolean notifyListings,
        boolean notifyPurchases,
        String username,
        String avatarUrl,
        int timeoutSeconds) {

    public static WebhookSettings defaults() {
        return new WebhookSettings(false, "", true, true, "Auction House", "", 5);
    }
}
