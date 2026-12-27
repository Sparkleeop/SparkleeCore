package dev.sparklee.core.module.modules.kits;

import java.util.Locale;

/** Per-kit display state rendered by the configurable kit menus. */
public enum KitDisplayState {
    DEFAULT("default"),
    NO_PERMISSION("no-permission"),
    COOLDOWN("cooldown"),
    ONE_TIME_CLAIMED("one-time-claimed"),
    ONE_TIME_REQUIREMENTS("one-time-requirements");

    private final String configKey;

    KitDisplayState(String configKey) {
        this.configKey = configKey;
    }

    public String configKey() {
        return configKey;
    }

    /** Default language key supplying the status line when a display has no custom status. */
    public String defaultStatusKey() {
        return switch (this) {
            case DEFAULT -> "gui.status-available";
            case NO_PERMISSION -> "gui.status-no-permission";
            case COOLDOWN -> "gui.status-cooldown";
            case ONE_TIME_CLAIMED -> "gui.status-claimed";
            case ONE_TIME_REQUIREMENTS -> "gui.status-requirements";
        };
    }

    public static KitDisplayState fromKey(String raw) {
        if (raw == null) {
            return null;
        }
        String key = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        for (KitDisplayState state : values()) {
            if (state.configKey.equals(key)) {
                return state;
            }
        }
        return null;
    }
}
