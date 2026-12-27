package dev.sparklee.core.module.modules.kits;

import java.util.Locale;
import java.util.Objects;

/**
 * One configurable action run when a kit is claimed or when a claim fails.
 * Supported types: {@code console} and {@code player} commands, {@code message},
 * {@code sound}, {@code title} (with optional subtitle) and {@code actionbar}.
 * Text supports {@code <player>}, {@code <kit>}, {@code <kit_id>} and
 * PlaceholderAPI through the shared text service.
 */
public record KitAction(Type type, String value, String subtitle, float volume, float pitch) {

    public enum Type {
        CONSOLE("console"),
        PLAYER("player"),
        MESSAGE("message"),
        SOUND("sound"),
        TITLE("title"),
        ACTIONBAR("actionbar");

        private final String configKey;

        Type(String configKey) {
            this.configKey = configKey;
        }

        public String configKey() {
            return configKey;
        }

        public static Type fromKey(String raw) {
            if (raw == null) {
                return null;
            }
            String key = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            for (Type type : values()) {
                if (type.configKey.equals(key) || type.name().equalsIgnoreCase(key)) {
                    return type;
                }
            }
            return null;
        }
    }

    public KitAction {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(value, "value");
        subtitle = subtitle == null ? "" : subtitle;
        if (!Float.isFinite(volume) || volume < 0f || volume > 10f) {
            throw new IllegalArgumentException("sound volume must be between 0 and 10");
        }
        if (!Float.isFinite(pitch) || pitch < 0.5f || pitch > 2f) {
            throw new IllegalArgumentException("sound pitch must be between 0.5 and 2");
        }
    }

    public static KitAction command(boolean console, String command) {
        return new KitAction(console ? Type.CONSOLE : Type.PLAYER, command, "", 1f, 1f);
    }

    public static KitAction message(String text) {
        return new KitAction(Type.MESSAGE, text, "", 1f, 1f);
    }

    public static KitAction sound(String sound, float volume, float pitch) {
        return new KitAction(Type.SOUND, sound, "", volume, pitch);
    }

    public static KitAction title(String title, String subtitle) {
        return new KitAction(Type.TITLE, title, subtitle, 1f, 1f);
    }

    public static KitAction actionBar(String text) {
        return new KitAction(Type.ACTIONBAR, text, "", 1f, 1f);
    }
}
