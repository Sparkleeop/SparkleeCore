package dev.sparklee.core.module.modules.auctionhouse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Settings from {@code features/auctionhouse.yml}. The core owns the
 * top-level {@code enabled} key; this module owns the price, listing, fee and
 * duration keys. Missing keys get their commented default appended once.
 */
public record AuctionHouseConfig(
        double maxPrice,
        int maxListingsPerPlayer,
        double listingFeePercent,
        double listingFeeFlat,
        int durationHours) {

    public static final String MAX_PRICE_KEY = "max-price";
    public static final String MAX_LISTINGS_KEY = "max-listings-per-player";
    public static final String FEE_PERCENT_KEY = "listing-fee-percent";
    public static final String FEE_FLAT_KEY = "listing-fee-flat";
    public static final String DURATION_HOURS_KEY = "duration-hours";

    public static final double MAX_ALLOWED_PRICE = 1_000_000_000_000.0;
    public static final double DEFAULT_MAX_PRICE = 1_000_000_000.0;
    public static final int DEFAULT_MAX_LISTINGS = 10;
    public static final int MAX_ALLOWED_LISTINGS = 1_000;
    public static final double DEFAULT_FEE_PERCENT = 2.0;
    public static final double DEFAULT_FEE_FLAT = 0.0;
    public static final int DEFAULT_DURATION_HOURS = 48;
    public static final int MAX_ALLOWED_DURATION_HOURS = 8_760;

    private static final String PREFIX = "features/auctionhouse.yml: ";

    private static final Pattern BLANK_MAX_PRICE =
            Pattern.compile("(?m)^[ ]*['\"]?max-price['\"]?[ ]*:");
    private static final Pattern BLANK_MAX_LISTINGS =
            Pattern.compile("(?m)^[ ]*['\"]?max-listings-per-player['\"]?[ ]*:");
    private static final Pattern BLANK_FEE_PERCENT =
            Pattern.compile("(?m)^[ ]*['\"]?listing-fee-percent['\"]?[ ]*:");
    private static final Pattern BLANK_FEE_FLAT =
            Pattern.compile("(?m)^[ ]*['\"]?listing-fee-flat['\"]?[ ]*:");
    private static final Pattern BLANK_DURATION =
            Pattern.compile("(?m)^[ ]*['\"]?duration-hours['\"]?[ ]*:");

    public AuctionHouseConfig {
        if (!isValidPriceLimit(maxPrice)) {
            throw new IllegalArgumentException(PREFIX + MAX_PRICE_KEY
                    + " must be a number greater than 0 and no greater than " + MAX_ALLOWED_PRICE);
        }
        if (maxListingsPerPlayer < 1 || maxListingsPerPlayer > MAX_ALLOWED_LISTINGS) {
            throw new IllegalArgumentException(PREFIX + MAX_LISTINGS_KEY
                    + " must be a whole number between 1 and " + MAX_ALLOWED_LISTINGS);
        }
        if (!Double.isFinite(listingFeePercent) || listingFeePercent < 0 || listingFeePercent > 100) {
            throw new IllegalArgumentException(PREFIX + FEE_PERCENT_KEY
                    + " must be a number between 0 and 100");
        }
        if (!Double.isFinite(listingFeeFlat) || listingFeeFlat < 0 || listingFeeFlat > MAX_ALLOWED_PRICE) {
            throw new IllegalArgumentException(PREFIX + FEE_FLAT_KEY
                    + " must be a number between 0 and " + MAX_ALLOWED_PRICE);
        }
        if (durationHours < 1 || durationHours > MAX_ALLOWED_DURATION_HOURS) {
            throw new IllegalArgumentException(PREFIX + DURATION_HOURS_KEY
                    + " must be a whole number of hours between 1 and " + MAX_ALLOWED_DURATION_HOURS);
        }
    }

    /** Whether {@code price} is a sane positive listing price within the configured maximum. */
    public boolean isValidPrice(double price) {
        return Double.isFinite(price) && price > 0 && price <= maxPrice;
    }

    /** Listing fee for {@code price}: flat fee plus the configured percentage. */
    public double feeFor(double price) {
        return listingFeeFlat + (price * listingFeePercent / 100.0);
    }

    /** Listing lifetime in milliseconds. */
    public long durationMillis() {
        return durationHours * 3_600_000L;
    }

    private static boolean isValidPriceLimit(double value) {
        return Double.isFinite(value) && value > 0 && value <= MAX_ALLOWED_PRICE;
    }

    /**
     * Reads the module settings, appending a commented default for each key
     * that is missing.
     *
     * @throws IllegalArgumentException when the YAML is invalid or a value is out of range or the wrong type
     */
    public static AuctionHouseConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(PREFIX + "not valid YAML: " + ex.getMessage(), ex);
            }
        }

        StringBuilder additions = new StringBuilder();

        double maxPrice;
        if (yaml.getKeys(false).contains(MAX_PRICE_KEY)) {
            Object value = yaml.get(MAX_PRICE_KEY);
            if (!(value instanceof Number number)) {
                throw new IllegalArgumentException(PREFIX + MAX_PRICE_KEY
                        + " must be a number greater than 0 and no greater than " + MAX_ALLOWED_PRICE);
            }
            maxPrice = number.doubleValue();
        } else {
            if (BLANK_MAX_PRICE.matcher(source).find()) {
                throw new IllegalArgumentException(PREFIX + MAX_PRICE_KEY
                        + " must be a number greater than 0 and no greater than " + MAX_ALLOWED_PRICE);
            }
            maxPrice = DEFAULT_MAX_PRICE;
            additions.append("# Maximum price one listing may be sold for.\n")
                    .append(MAX_PRICE_KEY).append(": ").append(DEFAULT_MAX_PRICE).append("\n");
        }

        int maxListings;
        if (yaml.getKeys(false).contains(MAX_LISTINGS_KEY)) {
            maxListings = requireWholeNumber(yaml.get(MAX_LISTINGS_KEY), MAX_LISTINGS_KEY, 1, MAX_ALLOWED_LISTINGS);
        } else {
            if (BLANK_MAX_LISTINGS.matcher(source).find()) {
                throw new IllegalArgumentException(PREFIX + MAX_LISTINGS_KEY
                        + " must be a whole number between 1 and " + MAX_ALLOWED_LISTINGS);
            }
            maxListings = DEFAULT_MAX_LISTINGS;
            additions.append("# Maximum active listings a player may have at the same time.\n")
                    .append(MAX_LISTINGS_KEY).append(": ").append(DEFAULT_MAX_LISTINGS).append("\n");
        }

        double feePercent;
        if (yaml.getKeys(false).contains(FEE_PERCENT_KEY)) {
            Object value = yaml.get(FEE_PERCENT_KEY);
            if (!(value instanceof Number number)) {
                throw new IllegalArgumentException(PREFIX + FEE_PERCENT_KEY
                        + " must be a number between 0 and 100");
            }
            feePercent = number.doubleValue();
        } else {
            if (BLANK_FEE_PERCENT.matcher(source).find()) {
                throw new IllegalArgumentException(PREFIX + FEE_PERCENT_KEY
                        + " must be a number between 0 and 100");
            }
            feePercent = DEFAULT_FEE_PERCENT;
            additions.append("# Listing fee: percentage of the sale price charged when listing.\n")
                    .append(FEE_PERCENT_KEY).append(": ").append(DEFAULT_FEE_PERCENT).append("\n");
        }

        double feeFlat;
        if (yaml.getKeys(false).contains(FEE_FLAT_KEY)) {
            Object value = yaml.get(FEE_FLAT_KEY);
            if (!(value instanceof Number number)) {
                throw new IllegalArgumentException(PREFIX + FEE_FLAT_KEY
                        + " must be a number between 0 and " + MAX_ALLOWED_PRICE);
            }
            feeFlat = number.doubleValue();
        } else {
            if (BLANK_FEE_FLAT.matcher(source).find()) {
                throw new IllegalArgumentException(PREFIX + FEE_FLAT_KEY
                        + " must be a number between 0 and " + MAX_ALLOWED_PRICE);
            }
            feeFlat = DEFAULT_FEE_FLAT;
            additions.append("# Listing fee: flat amount added to the percentage fee.\n")
                    .append(FEE_FLAT_KEY).append(": ").append(DEFAULT_FEE_FLAT).append("\n");
        }

        int durationHours;
        if (yaml.getKeys(false).contains(DURATION_HOURS_KEY)) {
            durationHours = requireWholeNumber(yaml.get(DURATION_HOURS_KEY), DURATION_HOURS_KEY,
                    1, MAX_ALLOWED_DURATION_HOURS);
        } else {
            if (BLANK_DURATION.matcher(source).find()) {
                throw new IllegalArgumentException(PREFIX + DURATION_HOURS_KEY
                        + " must be a whole number of hours between 1 and " + MAX_ALLOWED_DURATION_HOURS);
            }
            durationHours = DEFAULT_DURATION_HOURS;
            additions.append("# How long a listing stays active before it expires and the item is returned (hours).\n")
                    .append(DURATION_HOURS_KEY).append(": ").append(DEFAULT_DURATION_HOURS).append("\n");
        }

        AuctionHouseConfig config =
                new AuctionHouseConfig(maxPrice, maxListings, feePercent, feeFlat, durationHours);
        if (additions.length() > 0) {
            String prefix = exists ? "\n" : "";
            Files.writeString(configFile, prefix + additions, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return config;
    }

    private static int requireWholeNumber(Object value, String key, int min, int max) {
        if (value instanceof Number number) {
            double raw = number.doubleValue();
            if (Double.isFinite(raw) && raw == Math.rint(raw) && raw >= min && raw <= max) {
                return (int) raw;
            }
        }
        throw new IllegalArgumentException(String.format(Locale.ROOT,
                PREFIX + "%s must be a whole number between %d and %d", key, min, max));
    }
}
