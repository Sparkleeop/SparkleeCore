package dev.sparklee.core.module.modules.homes;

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
 * Settings from {@code features/homes.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code max-homes}.
 *
 * <p>The core creates the file with just {@code enabled: true}. On first
 * enable the module appends its default keys with a comment, so the owner
 * can see and edit them without losing the toggle comment.
 */
public record HomesConfig(int maxHomes) {

    public static final String MAX_HOMES_KEY = "max-homes";
    public static final int DEFAULT_MAX_HOMES = 3;

    /** A top-level max-homes key on its own line, whether quoted or not. */
    private static final Pattern BLANK_KEY =
            Pattern.compile("(?m)^[ ]*['\"]?max-homes['\"]?[ ]*:");

    public HomesConfig {
        if (maxHomes < 1) {
            throw new IllegalArgumentException("features/homes.yml: max-homes must be at least 1");
        }
    }

    /**
     * Reads {@code max-homes}, appending the commented default when the key is
     * absent.
     *
     * @throws IllegalArgumentException when the YAML is invalid or max-homes is not a positive whole number
     */
    public static HomesConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(
                        "features/homes.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }
        // Bukkit drops keys whose value is empty (for example "max-homes:"), so
        // checking only yaml.get() would append a duplicate key. Look at the
        // raw text too: a blank value is present but invalid, not missing.
        if (!yaml.getKeys(false).contains(MAX_HOMES_KEY)) {
            if (BLANK_KEY.matcher(source).find()) {
                throw new IllegalArgumentException(
                        "features/homes.yml: max-homes must be a positive whole number");
            }
            String prefix = exists ? "\n" : "";
            String defaults = prefix
                    + "# Maximum number of homes each player may save.\n"
                    + MAX_HOMES_KEY + ": " + DEFAULT_MAX_HOMES + "\n";
            Files.writeString(configFile, defaults, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return new HomesConfig(DEFAULT_MAX_HOMES);
        }
        Object value = yaml.get(MAX_HOMES_KEY);
        if (!(value instanceof Integer)) {
            throw new IllegalArgumentException(
                    "features/homes.yml: max-homes must be a positive whole number");
        }
        return new HomesConfig((Integer) value);
    }
}
