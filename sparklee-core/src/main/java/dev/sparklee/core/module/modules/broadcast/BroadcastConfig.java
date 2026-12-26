package dev.sparklee.core.module.modules.broadcast;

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
 * Settings from {@code features/broadcast.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code format}.
 */
public record BroadcastConfig(String format) {

    public static final String FORMAT_KEY = "format";
    public static final String DEFAULT_FORMAT = "&6[Broadcast] &f<message>";

    /**
     * A top-level format key on its own line, whether quoted or not.
     * Bukkit drops keys with empty values when loading, so raw text is checked too.
     */
    private static final Pattern BLANK_KEY =
            Pattern.compile("(?m)^[ ]*['\"]?format['\"]?[ ]*:");

    public BroadcastConfig {
        Objects.requireNonNull(format, "format");
        if (format.isBlank()) {
            throw new IllegalArgumentException("features/broadcast.yml: format must not be blank");
        }
        if (!format.contains("<message>") && !format.contains("%message%")) {
            throw new IllegalArgumentException(
                    "features/broadcast.yml: format must include <message> (or %message%) so the broadcast text is shown");
        }
    }

    /**
     * Reads {@code format}, appending the commented default when the key is absent.
     *
     * @throws IllegalArgumentException when the YAML is invalid or format is blank or lacks the message placeholder
     */
    public static BroadcastConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(
                        "features/broadcast.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }
        if (!yaml.getKeys(false).contains(FORMAT_KEY)) {
            if (BLANK_KEY.matcher(source).find()) {
                throw new IllegalArgumentException("features/broadcast.yml: format must not be blank");
            }
            String prefix = exists ? "\n" : "";
            String defaults = prefix
                    + "# Format of broadcast messages. Supports MiniMessage, & codes, &#RRGGBB hex,\n"
                    + "# <message> (the broadcast text) and <player> (the sender's name).\n"
                    + FORMAT_KEY + ": \"" + DEFAULT_FORMAT + "\"\n";
            Files.writeString(configFile, defaults, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return new BroadcastConfig(DEFAULT_FORMAT);
        }
        Object value = yaml.get(FORMAT_KEY);
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(
                    "features/broadcast.yml: format must be a text value containing <message>");
        }
        return new BroadcastConfig(text);
    }
}
