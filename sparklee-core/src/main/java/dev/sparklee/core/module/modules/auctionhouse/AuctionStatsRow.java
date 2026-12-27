package dev.sparklee.core.module.modules.auctionhouse;

/** Per-player, per-currency counters shown by the stats menu. */
public record AuctionStatsRow(
        String currencyId,
        int listed,
        int sold,
        int bought,
        int cancelled,
        int expired,
        double earned,
        double spent) {

    public AuctionStatsRow plusListed() {
        return new AuctionStatsRow(currencyId, listed + 1, sold, bought, cancelled, expired, earned, spent);
    }

    public AuctionStatsRow plusSold(double proceeds) {
        return new AuctionStatsRow(currencyId, listed, sold + 1, bought, cancelled, expired, earned + proceeds, spent);
    }

    public AuctionStatsRow plusBought(double price) {
        return new AuctionStatsRow(currencyId, listed, sold, bought + 1, cancelled, expired, earned, spent + price);
    }

    public AuctionStatsRow plusCancelled() {
        return new AuctionStatsRow(currencyId, listed, sold, bought, cancelled + 1, expired, earned, spent);
    }

    public AuctionStatsRow plusExpired() {
        return new AuctionStatsRow(currencyId, listed, sold, bought, cancelled, expired + 1, earned, spent);
    }
}
