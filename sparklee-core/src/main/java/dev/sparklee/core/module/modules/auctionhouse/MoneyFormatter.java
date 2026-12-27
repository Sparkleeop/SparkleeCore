package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.module.modules.economy.MoneyProvider;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Formats currency amounts with per-currency symbols/decimals and optional K/M/B abbreviations. */
public final class MoneyFormatter {

    private static final Pattern PREFIX = Pattern.compile("^([^0-9]*)[0-9]");

    private MoneyFormatter() {
    }

    public static String format(
            double amount, CurrencySettings currency, MoneyProvider defaultProvider,
            FormattingSettings formatting, boolean useProviderFormatByDefault) {
        if (formatting != null && formatting.abbreviateNumbers()
                && Math.abs(amount) >= formatting.abbreviateThreshold()) {
            String symbol = currency.symbol();
            if (symbol.isEmpty() && useProviderFormatByDefault) {
                symbol = providerPrefix(defaultProvider);
            }
            return symbol + compact(amount);
        }
        if (useProviderFormatByDefault && currency.symbol().isEmpty() && defaultProvider != null) {
            try {
                String formatted = defaultProvider.format(amount);
                if (formatted != null && !formatted.isBlank()) {
                    return formatted;
                }
            } catch (Throwable ignored) {
            }
        }
        String symbol = currency.symbol().isEmpty() ? "$" : currency.symbol();
        return symbol + String.format(Locale.ROOT, "%." + currency.decimals() + "f", amount);
    }

    /** Like {@link #format} but never abbreviates, for limits and exact statements. */
    public static String formatExact(
            double amount, CurrencySettings currency, MoneyProvider defaultProvider, boolean useProviderFormatByDefault) {
        if (useProviderFormatByDefault && currency.symbol().isEmpty() && defaultProvider != null) {
            try {
                String formatted = defaultProvider.format(amount);
                if (formatted != null && !formatted.isBlank()) {
                    return formatted;
                }
            } catch (Throwable ignored) {
            }
        }
        String symbol = currency.symbol().isEmpty() ? "$" : currency.symbol();
        return symbol + String.format(Locale.ROOT, "%." + currency.decimals() + "f", amount);
    }

    public static String compact(double amount) {
        double abs = Math.abs(amount);
        String sign = amount < 0 ? "-" : "";
        if (abs >= 1_000_000_000_000.0) {
            return sign + trim(abs / 1_000_000_000_000.0) + "t";
        }
        if (abs >= 1_000_000_000.0) {
            return sign + trim(abs / 1_000_000_000.0) + "b";
        }
        if (abs >= 1_000_000.0) {
            return sign + trim(abs / 1_000_000.0) + "m";
        }
        if (abs >= 1_000.0) {
            return sign + trim(abs / 1_000.0) + "k";
        }
        return sign + trim(abs);
    }

    private static String trim(double value) {
        String text = String.format(Locale.ROOT, "%.2f", value);
        while (text.contains(".") && (text.endsWith("0") || text.endsWith("."))) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }

    private static String providerPrefix(MoneyProvider provider) {
        if (provider == null) {
            return "$";
        }
        try {
            String sample = provider.format(0.0);
            Matcher matcher = PREFIX.matcher(sample == null ? "" : sample);
            if (matcher.find() && !matcher.group(1).isBlank()) {
                return matcher.group(1).trim();
            }
        } catch (Throwable ignored) {
        }
        return "$";
    }
}
