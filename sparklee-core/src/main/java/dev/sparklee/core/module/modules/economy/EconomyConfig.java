package dev.sparklee.core.module.modules.economy;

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
 * Settings from {@code features/economy.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code mode}, {@code starting-balance}
 * and {@code currency-symbol}.
 */
public record EconomyConfig(Mode mode, double startingBalance, String currencySymbol) {

    /** Which money provider the economy module uses. */
    public enum Mode {
        /** Vault on Paper, VaultUnlocked on Folia, SparkleeEconomy when neither is available. */
        AUTO,
        /** Force the built-in database-backed SparkleeEconomy. */
        SPARKLEE,
        /** Force the legacy Vault economy API. */
        VAULT,
        /** Force the VaultUnlocked economy API. */
        VAULTUNLOCKED;

        static Mode parse(Object value) {
            if (value instanceof String text && !text.isBlank()) {
                return switch (text.trim().toLowerCase(Locale.ROOT)) {
                    case "auto" -> AUTO;
                    case "sparklee" -> SPARKLEE;
                    case "vault" -> VAULT;
                    case "vaultunlocked" -> VAULTUNLOCKED;
                    default -> throw invalidMode();
                };
            }
            throw invalidMode();
        }

        private static IllegalArgumentException invalidMode() {
            return new IllegalArgumentException(
                    "features/economy.yml: mode must be one of auto, sparklee, vault or vaultunlocked");
        }
    }

    public static final String MODE_KEY = "mode";
    public static final String STARTING_BALANCE_KEY = "starting-balance";
    public static final String CURRENCY_SYMBOL_KEY = "currency-symbol";
    public static final Mode DEFAULT_MODE = Mode.AUTO;
    public static final double DEFAULT_STARTING_BALANCE = 100.0;
    public static final String DEFAULT_CURRENCY_SYMBOL = "$";

    /**
     * Top-level keys on their own lines, quoted or not. Bukkit drops keys with
     * empty values when loading, so raw text is checked too.
     */
    private static final Pattern BLANK_MODE = Pattern.compile("(?m)^[ ]*['\"]?mode['\"]?[ ]*:");
    private static final Pattern BLANK_STARTING_BALANCE =
            Pattern.compile("(?m)^[ ]*['\"]?starting-balance['\"]?[ ]*:");
    private static final Pattern BLANK_CURRENCY_SYMBOL =
            Pattern.compile("(?m)^[ ]*['\"]?currency-symbol['\"]?[ ]*:");

    public EconomyConfig {
        Objects.requireNonNull(mode, "mode");
        if (!Amounts.isNonNegative(startingBalance)) {
            throw new IllegalArgumentException(
                    "features/economy.yml: starting-balance must be a number between 0 and " + Amounts.MAX);
        }
        Objects.requireNonNull(currencySymbol, "currencySymbol");
        currencySymbol = currencySymbol.trim();
        if (currencySymbol.isEmpty()) {
            throw new IllegalArgumentException(
                    "features/economy.yml: currency-symbol must be a non-blank text value");
        }
    }

    /**
     * Reads the module settings, appending the commented default for each key
     * that is missing.
     *
     * @throws IllegalArgumentException when the YAML is invalid or a value is out of range or the wrong type
     */
    public static EconomyConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(
                        "features/economy.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }

        StringBuilder additions = new StringBuilder();

        Mode mode;
        if (yaml.getKeys(false).contains(MODE_KEY)) {
            mode = Mode.parse(yaml.get(MODE_KEY));
        } else {
            if (BLANK_MODE.matcher(source).find()) {
                throw new IllegalArgumentException(
                        "features/economy.yml: mode must be one of auto, sparklee, vault or vaultunlocked");
            }
            mode = DEFAULT_MODE;
            additions.append("# Economy provider (auto, sparklee, vault or vaultunlocked).\n")
                    .append("# auto uses Vault on Paper, VaultUnlocked on Folia, and SparkleeEconomy when neither is available.\n")
                    .append(MODE_KEY).append(": auto\n");
        }

        double startingBalance;
        if (yaml.getKeys(false).contains(STARTING_BALANCE_KEY)) {
            Object value = yaml.get(STARTING_BALANCE_KEY);
            if (!(value instanceof Number number)) {
                throw new IllegalArgumentException(
                        "features/economy.yml: starting-balance must be a number between 0 and " + Amounts.MAX);
            }
            startingBalance = number.doubleValue();
        } else {
            if (BLANK_STARTING_BALANCE.matcher(source).find()) {
                throw new IllegalArgumentException(
                        "features/economy.yml: starting-balance must be a number between 0 and " + Amounts.MAX);
            }
            startingBalance = DEFAULT_STARTING_BALANCE;
            additions.append("# Starting balance for new accounts in SparkleeEconomy (0 or more).\n")
                    .append(STARTING_BALANCE_KEY).append(": ").append(DEFAULT_STARTING_BALANCE).append("\n");
        }

        String currencySymbol;
        if (yaml.getKeys(false).contains(CURRENCY_SYMBOL_KEY)) {
            Object value = yaml.get(CURRENCY_SYMBOL_KEY);
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException(
                        "features/economy.yml: currency-symbol must be a non-blank text value");
            }
            currencySymbol = text;
        } else {
            if (BLANK_CURRENCY_SYMBOL.matcher(source).find()) {
                throw new IllegalArgumentException(
                        "features/economy.yml: currency-symbol must be a non-blank text value");
            }
            currencySymbol = DEFAULT_CURRENCY_SYMBOL;
            additions.append("# Currency symbol used when SparkleeEconomy formats amounts.\n")
                    .append(CURRENCY_SYMBOL_KEY).append(": \"").append(DEFAULT_CURRENCY_SYMBOL).append("\"\n");
        }

        EconomyConfig config = new EconomyConfig(mode, startingBalance, currencySymbol);
        if (additions.length() > 0) {
            String prefix = exists ? "\n" : "";
            Files.writeString(configFile, prefix + additions, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return config;
    }
}
