package dev.sparklee.core.module.modules.auctionhouse;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** Per-currency validation, fee, tax, duration and formatting settings. */
public record CurrencySettings(
        String id,
        boolean enabled,
        String backend,
        String displayName,
        String symbol,
        int decimals,
        double maxPrice,
        int durationHours,
        double listingFeePercent,
        double listingFeeFlat,
        double taxPercent,
        double startingBalance) {

    public static final Set<String> BACKENDS = Set.of("shared", "sparklee", "vault", "vaultunlocked", "placeholder");
    public static final double MAX_ALLOWED_PRICE = 1_000_000_000_000.0;
    public static final int MAX_DURATION_HOURS = 8_760;

    public CurrencySettings {
        Objects.requireNonNull(id, "id");
        id = id.trim().toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z][a-z0-9_-]{0,31}")) {
            throw new IllegalArgumentException("currency id '" + id + "' must use lowercase letters, digits, '_' or '-'");
        }
        Objects.requireNonNull(backend, "backend");
        backend = backend.trim().toLowerCase(Locale.ROOT);
        if (!BACKENDS.contains(backend)) {
            throw new IllegalArgumentException("currency '" + id + "' backend must be one of " + BACKENDS);
        }
        Objects.requireNonNull(displayName, "displayName");
        displayName = displayName.trim().isEmpty() ? id : displayName.trim();
        Objects.requireNonNull(symbol, "symbol");
        symbol = symbol.trim();
        if (decimals < 0 || decimals > 8) {
            throw new IllegalArgumentException("currency '" + id + "' decimals must be between 0 and 8");
        }
        if (!Double.isFinite(maxPrice) || maxPrice <= 0 || maxPrice > MAX_ALLOWED_PRICE) {
            throw new IllegalArgumentException("currency '" + id + "' max-price must be between 0 and " + MAX_ALLOWED_PRICE);
        }
        if (durationHours < 1 || durationHours > MAX_DURATION_HOURS) {
            throw new IllegalArgumentException("currency '" + id + "' duration-hours must be between 1 and " + MAX_DURATION_HOURS);
        }
        if (!Double.isFinite(listingFeePercent) || listingFeePercent < 0 || listingFeePercent > 100) {
            throw new IllegalArgumentException("currency '" + id + "' listing-fee-percent must be between 0 and 100");
        }
        if (!Double.isFinite(listingFeeFlat) || listingFeeFlat < 0 || listingFeeFlat > MAX_ALLOWED_PRICE) {
            throw new IllegalArgumentException("currency '" + id + "' listing-fee-flat must be between 0 and " + MAX_ALLOWED_PRICE);
        }
        if (!Double.isFinite(taxPercent) || taxPercent < 0 || taxPercent > 100) {
            throw new IllegalArgumentException("currency '" + id + "' tax-percent must be between 0 and 100");
        }
        if (!Double.isFinite(startingBalance) || startingBalance < 0 || startingBalance > MAX_ALLOWED_PRICE) {
            throw new IllegalArgumentException("currency '" + id + "' starting-balance must be between 0 and " + MAX_ALLOWED_PRICE);
        }
    }

    /** Returns a copy with a resolved display symbol; used for built-in ledger currencies. */
    public CurrencySettings withSymbol(String resolvedSymbol) {
        return new CurrencySettings(id, enabled, backend, displayName, resolvedSymbol, decimals, maxPrice,
                durationHours, listingFeePercent, listingFeeFlat, taxPercent, startingBalance);
    }

    public boolean isValidPrice(double price) {
        return Double.isFinite(price) && price > 0 && price <= maxPrice;
    }

    public double feeFor(double price) {
        return roundMoney(listingFeeFlat + (price * listingFeePercent / 100.0));
    }

    public double taxFor(double price) {
        return roundMoney(price * taxPercent / 100.0);
    }

    public double sellerProceeds(double price, double tax) {
        return roundMoney(Math.max(0, price - tax));
    }

    public long durationMillis() {
        return durationHours * 3_600_000L;
    }

    public static double roundMoney(double amount) {
        if (!Double.isFinite(amount)) {
            return 0.0;
        }
        return Math.rint(amount * 10_000.0) / 10_000.0;
    }
}
