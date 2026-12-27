package dev.sparklee.core.module.modules.shop;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsing and formatting helpers for shop prices and /sell quantities. */
public final class ShopNumbers {

    private static final Pattern NUMBER = Pattern.compile("^([0-9]+(?:\\.[0-9]+)?)([kmb])?$");

    private ShopNumbers() {
    }

    /** Parses a positive finite price from a YAML number or a string like {@code 1.5k}. */
    public static double parsePrice(Object raw, String where) {
        if (raw instanceof Number number) {
            double value = number.doubleValue();
            if (!(value > 0) || !Double.isFinite(value)) {
                throw new IllegalArgumentException(where + " must be a positive number");
            }
            return value;
        }
        if (raw instanceof String text) {
            double value;
            try {
                value = parseAbbreviated(text);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(where + " '" + text + "' must be a positive number or abbreviation like 1k");
            }
            if (value <= 0 || !Double.isFinite(value)) {
                throw new IllegalArgumentException(where + " '" + text + "' must be a positive number");
            }
            return value;
        }
        throw new IllegalArgumentException(where + " must be a positive number or abbreviation like 1k");
    }

    /** Parses a positive integer item quantity, e.g. {@code 16}, {@code 2k}; null when invalid. */
    public static Integer parseQuantity(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            double value = parseAbbreviated(text.trim());
            if (value < 1 || value > Integer.MAX_VALUE || value != Math.rint(value)) {
                return null;
            }
            return (int) value;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static double parseAbbreviated(String raw) {
        Matcher matcher = NUMBER.matcher(raw.trim().toLowerCase(Locale.ROOT));
        if (!matcher.matches()) {
            throw new IllegalArgumentException("invalid number '" + raw + "'");
        }
        double base = Double.parseDouble(matcher.group(1));
        String suffix = matcher.group(2);
        if (suffix == null) {
            return base;
        }
        return switch (suffix) {
            case "k" -> base * 1_000d;
            case "m" -> base * 1_000_000d;
            case "b" -> base * 1_000_000_000d;
            default -> base;
        };
    }

    /** Formats a plain amount with configured decimals and optional k/m abbreviation. */
    public static String formatAmount(double value, ShopConfig.NumberFormatConfig format) {
        if (format.abbreviations() && Math.abs(value) >= 1_000_000d) {
            return trim(value / 1_000_000d, format.decimals()) + "m";
        }
        if (format.abbreviations() && Math.abs(value) >= 1_000d) {
            return trim(value / 1_000d, format.decimals()) + "k";
        }
        return String.format(Locale.ROOT, "%." + format.decimals() + "f", value);
    }

    private static String trim(double value, int decimals) {
        String out = String.format(Locale.ROOT, "%." + decimals + "f", value);
        if (decimals > 0) {
            int end = out.length();
            while (end > 0 && out.charAt(end - 1) == '0') {
                end--;
            }
            if (end > 0 && out.charAt(end - 1) == '.') {
                end--;
            }
            out = out.substring(0, end);
        }
        return out;
    }

    /** Rounds money to cents to avoid floating drift in totals and comparisons. */
    public static double round(double value) {
        return Math.round(value * 100d) / 100d;
    }
}
