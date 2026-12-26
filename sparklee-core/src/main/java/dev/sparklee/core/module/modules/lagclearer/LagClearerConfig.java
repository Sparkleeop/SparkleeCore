package dev.sparklee.core.module.modules.lagclearer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Settings from {@code features/lagclearer.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code interval-seconds}.
 */
public record LagClearerConfig(int intervalSeconds) {

    public static final String INTERVAL_KEY = "interval-seconds";
    public static final int DEFAULT_INTERVAL_SECONDS = 300;
    public static final int MIN_INTERVAL_SECONDS = 5;
    public static final int MAX_INTERVAL_SECONDS = 86_400;

    /**
     * A top-level interval-seconds key on its own line, whether quoted or not.
     * Bukkit drops keys with empty values when loading, so raw text is checked too.
     */
    private static final Pattern BLANK_KEY =
            Pattern.compile("(?m)^[ ]*['\"]?interval-seconds['\"]?[ ]*:");

    public LagClearerConfig {
        if (intervalSeconds < MIN_INTERVAL_SECONDS || intervalSeconds > MAX_INTERVAL_SECONDS) {
            throw new IllegalArgumentException(
                    "features/lagclearer.yml: interval-seconds must be a whole number between "
                            + MIN_INTERVAL_SECONDS + " and " + MAX_INTERVAL_SECONDS);
        }
    }

    public long intervalTicks() {
        return intervalSeconds * 20L;
    }

    /**
     * Reads {@code interval-seconds}, appending the commented default when the
     * key is absent.
     *
     * @throws IllegalArgumentException when the YAML is invalid or interval-seconds is out of range or not a whole number
     */
    public static LagClearerConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(
                        "features/lagclearer.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }
        if (!yaml.getKeys(false).contains(INTERVAL_KEY)) {
            if (BLANK_KEY.matcher(source).find()) {
                throw new IllegalArgumentException(
                        "features/lagclearer.yml: interval-seconds must be a whole number of seconds between "
                                + MIN_INTERVAL_SECONDS + " and " + MAX_INTERVAL_SECONDS);
            }
            String prefix = exists ? "\n" : "";
            String defaults = prefix
                    + "# How often dropped items are cleared automatically (seconds).\n"
                    + INTERVAL_KEY + ": " + DEFAULT_INTERVAL_SECONDS + "\n";
            Files.writeString(configFile, defaults, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return new LagClearerConfig(DEFAULT_INTERVAL_SECONDS);
        }
        Object value = yaml.get(INTERVAL_KEY);
        if (!(value instanceof Integer)) {
            throw new IllegalArgumentException(
                    "features/lagclearer.yml: interval-seconds must be a whole number of seconds between "
                            + MIN_INTERVAL_SECONDS + " and " + MAX_INTERVAL_SECONDS);
        }
        return new LagClearerConfig((Integer) value);
    }
}
