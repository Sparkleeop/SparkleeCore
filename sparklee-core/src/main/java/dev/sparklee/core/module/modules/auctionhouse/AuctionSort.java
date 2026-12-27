package dev.sparklee.core.module.modules.auctionhouse;

import java.util.Locale;

/** Supported browse sort orders. */
public enum AuctionSort {
    NEWEST("newest"),
    OLDEST("oldest"),
    PRICE_LOW("price_low"),
    PRICE_HIGH("price_high"),
    RARITY("rarity");

    private final String key;

    AuctionSort(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public static AuctionSort parse(String raw) {
        if (raw == null) {
            return NEWEST;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        for (AuctionSort sort : values()) {
            if (sort.key.equals(value) || sort.name().equalsIgnoreCase(value)) {
                return sort;
            }
        }
        if (value.equals("price") || value.equals("price_asc")) {
            return PRICE_LOW;
        }
        if (value.equals("price_desc")) {
            return PRICE_HIGH;
        }
        return NEWEST;
    }

    public AuctionSort next() {
        return switch (this) {
            case NEWEST -> OLDEST;
            case OLDEST -> PRICE_LOW;
            case PRICE_LOW -> PRICE_HIGH;
            case PRICE_HIGH -> RARITY;
            case RARITY -> NEWEST;
        };
    }
}
