package dev.sparklee.core.module.modules.auctionhouse;

import java.util.Locale;
import java.util.Objects;

/** Immutable browse filter: category, currency, smart search text and sort order. */
public record AuctionQuery(String category, String currencyId, String search, AuctionSort sort) {

    public AuctionQuery {
        category = normalize(category, "all");
        currencyId = normalize(currencyId, "");
        search = search == null ? "" : search.trim();
        if (search.length() > 64) {
            search = search.substring(0, 64);
        }
        sort = sort == null ? AuctionSort.NEWEST : sort;
    }

    public static AuctionQuery defaults() {
        return new AuctionQuery("all", "", "", AuctionSort.NEWEST);
    }

    private static String normalize(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9_-]{1,32}")) {
            return fallback;
        }
        return normalized;
    }

    public AuctionQuery withCategory(String value) {
        return new AuctionQuery(value, currencyId, search, sort);
    }

    public AuctionQuery withCurrency(String value) {
        return new AuctionQuery(category, value, search, sort);
    }

    public AuctionQuery withSearch(String value) {
        return new AuctionQuery(category, currencyId, value, sort);
    }

    public AuctionQuery withSort(AuctionSort value) {
        return new AuctionQuery(category, currencyId, search, Objects.requireNonNull(value, "sort"));
    }
}
