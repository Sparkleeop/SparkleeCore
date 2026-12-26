package dev.sparklee.core.module.modules.tpa;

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
 * Settings from {@code features/tpa.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code timeout-seconds}.
 */
public record TpaConfig(int timeoutSeconds) {

    public static final String TIMEOUT_KEY = "timeout-seconds";
    public static final int DEFAULT_TIMEOUT_SECONDS = 60;
    public static final int MAX_TIMEOUT_SECONDS = 86_400;

    /**
     * A top-level timeout-seconds key on its own line, whether quoted or not.
     * Bukkit drops keys with empty values when loading, so raw text is checked too.
     */
    private static final Pattern BLANK_KEY =
            Pattern.compile("(?m)^[ ]*['\"]?timeout-seconds['\"]?[ ]*:");

    public TpaConfig {
        if (timeoutSeconds < 1 || timeoutSeconds > MAX_TIMEOUT_SECONDS) {
            throw new IllegalArgumentException(
                    "features/tpa.yml: timeout-seconds must be between 1 and " + MAX_TIMEOUT_SECONDS);
        }
    }

    public long timeoutMillis() {
        return timeoutSeconds * 1000L;
    }

    /**
     * Reads {@code timeout-seconds}, appending the commented default when the
     * key is absent.
     *
     * @throws IllegalArgumentException when the YAML is invalid or timeout-seconds is not a positive whole number
     */
    public static TpaConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(
                        "features/tpa.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }
        if (!yaml.getKeys(false).contains(TIMEOUT_KEY)) {
            if (BLANK_KEY.matcher(source).find()) {
                throw new IllegalArgumentException(
                        "features/tpa.yml: timeout-seconds must be a positive whole number of seconds");
            }
            String prefix = exists ? "\n" : "";
            String defaults = prefix
                    + "# How long a teleport request stays valid before it expires (seconds).\n"
                    + TIMEOUT_KEY + ": " + DEFAULT_TIMEOUT_SECONDS + "\n";
            Files.writeString(configFile, defaults, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return new TpaConfig(DEFAULT_TIMEOUT_SECONDS);
        }
        Object value = yaml.get(TIMEOUT_KEY);
        if (!(value instanceof Integer)) {
            throw new IllegalArgumentException(
                    "features/tpa.yml: timeout-seconds must be a positive whole number of seconds");
        }
        return new TpaConfig((Integer) value);
    }
}
