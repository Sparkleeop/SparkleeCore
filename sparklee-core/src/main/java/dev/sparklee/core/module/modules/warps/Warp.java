package dev.sparklee.core.module.modules.warps;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One server warp, as stored in the database. Plain values only so it can
 * travel between the async database thread and the player's entity thread.
 *
 * @param name normalised lowercase name, 1 to 24 of {@code a-z 0-9 _ -}
 */
public record Warp(String name, String world, double x, double y, double z, float yaw, float pitch) {

    public static final int MAX_NAME_LENGTH = 24;

    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1," + MAX_NAME_LENGTH + "}");

    public Warp {
        Objects.requireNonNull(world, "world");
        name = normalizeName(name);
        if (name == null) {
            throw new IllegalArgumentException(
                    "invalid warp name (use 1-" + MAX_NAME_LENGTH + " lowercase letters, digits, '_' or '-')");
        }
        if (world.isBlank()) {
            throw new IllegalArgumentException("warp world must not be blank");
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("warp position must be finite numbers");
        }
    }

    /**
     * Trims, lowercases and validates a warp name.
     *
     * @return the normalised name, or {@code null} when it is empty or contains
     *         anything other than letters, digits, '_' and '-' (max 24)
     */
    public static String normalizeName(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return NAME.matcher(normalized).matches() ? normalized : null;
    }
}
