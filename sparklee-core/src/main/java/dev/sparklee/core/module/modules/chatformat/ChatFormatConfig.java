package dev.sparklee.core.module.modules.chatformat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/**
 * Settings from {@code features/chatformat.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code format} and the optional,
 * ordered {@code permission-formats} list.
 *
 * <p>The core creates the file with just {@code enabled: true}. On first
 * enable the module appends its default format and a commented example of a
 * per-permission entry, so the owner can see and edit them without losing the
 * toggle comment.
 *
 * @param format            the default chat format
 * @param permissionFormats per-permission formats, checked in list order
 */
public record ChatFormatConfig(String format, List<PermissionFormat> permissionFormats) {

    public static final String FORMAT_KEY = "format";
    public static final String PERMISSION_FORMATS_KEY = "permission-formats";
    public static final String MESSAGE_PLACEHOLDER = "<message>";
    public static final String LEGACY_MESSAGE_PLACEHOLDER = "%message%";
    public static final String DEFAULT_FORMAT = "&7<player>&8: &f<message>";

    /**
     * A top-level format key on its own line, whether quoted or not.
     * Bukkit drops keys with empty values when loading, so raw text is checked too.
     */
    private static final Pattern BLANK_FORMAT_KEY =
            Pattern.compile("(?m)^['\"]?format['\"]?[ ]*:");

    private static final String DEFAULTS =
            "# Chat format for player messages. Supports MiniMessage, & codes, &#RRGGBB hex,\n"
            + "# PlaceholderAPI placeholders and <player>, <display_name>, <world>, <message>\n"
            + "# (or %message%). The player's message is always inserted as plain text.\n"
            + FORMAT_KEY + ": \"" + DEFAULT_FORMAT + "\"\n"
            + "\n"
            + "# Optional per-permission formats, checked in order: the first entry the\n"
            + "# player has permission for wins, otherwise the default format above is used.\n"
            + "# Uncomment and edit to use:\n"
            + "# " + PERMISSION_FORMATS_KEY + ":\n"
            + "#   - permission: \"group.vip\"\n"
            + "#     format: \"&6[VIP] &e<player>&7: &f<message>\"\n";

    public ChatFormatConfig {
        requireFormat(format, FORMAT_KEY);
        permissionFormats = List.copyOf(Objects.requireNonNull(permissionFormats, "permissionFormats"));
    }

    /**
     * One per-permission chat format entry.
     *
     * @param permission the permission node the player must have
     * @param format     the chat format used when the player has {@code permission}
     */
    public record PermissionFormat(String permission, String format) {

        public PermissionFormat {
            requirePermission(permission, PERMISSION_FORMATS_KEY);
            requireFormat(format, PERMISSION_FORMATS_KEY);
        }
    }

    /**
     * Returns the first per-permission format the player has permission for,
     * or the default format when none matches.
     */
    public String selectFormat(Player player) {
        Objects.requireNonNull(player, "player");
        for (PermissionFormat entry : permissionFormats) {
            if (player.hasPermission(entry.permission())) {
                return entry.format();
            }
        }
        return format;
    }

    /**
     * Reads {@code format} and {@code permission-formats}, appending the
     * commented defaults when {@code format} is absent.
     *
     * @throws IllegalArgumentException when the YAML is invalid or a format is blank or lacks
     *                                  the message placeholder, or a permission entry is malformed
     */
    public static ChatFormatConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(
                        "features/chatformat.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }

        boolean appendDefaults = false;
        String format;
        if (!yaml.getKeys(false).contains(FORMAT_KEY)) {
            if (BLANK_FORMAT_KEY.matcher(source).find()) {
                throw new IllegalArgumentException("features/chatformat.yml: format must not be blank");
            }
            appendDefaults = true;
            format = DEFAULT_FORMAT;
        } else {
            Object value = yaml.get(FORMAT_KEY);
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException(
                        "features/chatformat.yml: format must be a text value containing <message>");
            }
            requireFormat(text, FORMAT_KEY);
            format = text;
        }

        List<PermissionFormat> entries = readPermissionFormats(yaml);
        if (appendDefaults) {
            String prefix = exists ? (source.endsWith("\n") ? "\n" : "\n\n") : "";
            Files.writeString(configFile, prefix + DEFAULTS, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return new ChatFormatConfig(format, entries);
    }

    private static List<PermissionFormat> readPermissionFormats(YamlConfiguration yaml) {
        Object raw = yaml.get(PERMISSION_FORMATS_KEY);
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(
                    "features/chatformat.yml: permission-formats must be a list of entries with permission and format");
        }
        List<PermissionFormat> entries = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            String where = PERMISSION_FORMATS_KEY + " entry " + (i + 1);
            Object permissionValue = entryValue(item, "permission", where);
            if (!(permissionValue instanceof String permission)) {
                throw new IllegalArgumentException(
                        "features/chatformat.yml: " + where + " needs a permission node (text)");
            }
            requirePermission(permission, where);

            Object formatValue = entryValue(item, "format", where);
            if (!(formatValue instanceof String entryFormat)) {
                throw new IllegalArgumentException(
                        "features/chatformat.yml: " + where + " format must be a text value containing <message>");
            }
            requireFormat(entryFormat, where + " format");
            entries.add(new PermissionFormat(permission, entryFormat));
        }
        return List.copyOf(entries);
    }

    private static Object entryValue(Object item, String key, String where) {
        if (item instanceof ConfigurationSection section) {
            return section.get(key);
        }
        if (item instanceof Map<?, ?> map) {
            return map.get(key);
        }
        throw new IllegalArgumentException(
                "features/chatformat.yml: " + where + " must have 'permission' and 'format'");
    }

    private static void requirePermission(String permission, String where) {
        if (permission == null || permission.isBlank()) {
            throw new IllegalArgumentException(
                    "features/chatformat.yml: " + where + " permission must be a non-blank permission node");
        }
    }

    private static void requireFormat(String value, String where) {
        if (value == null) {
            throw new IllegalArgumentException(
                    "features/chatformat.yml: " + where + " must be a text value containing <message> (or %message%)");
        }
        if (value.isBlank()) {
            throw new IllegalArgumentException("features/chatformat.yml: " + where + " must not be blank");
        }
        if (!value.contains(MESSAGE_PLACEHOLDER) && !value.contains(LEGACY_MESSAGE_PLACEHOLDER)) {
            throw new IllegalArgumentException(
                    "features/chatformat.yml: " + where
                            + " must include <message> (or %message%) so the chat message is shown");
        }
    }
}
