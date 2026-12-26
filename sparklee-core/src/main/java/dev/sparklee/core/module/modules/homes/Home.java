package dev.sparklee.core.module.modules.homes;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One saved home, as stored in the database. Plain values only (no Bukkit
 * {@code Location} or {@code World}) so it can travel between the async
 * database thread and the entity thread safely.
 *
 * @param owner player who owns the home
 * @param name  normalised lowercase name, 1 to 24 of {@code a-z 0-9 _ -}
 * @param world world name at save time
 */
public record Home(
        UUID owner, String name, String world, double x, double y, double z, float yaw, float pitch) {

    public static final int MAX_NAME_LENGTH = 24;
    public static final String DEFAULT_NAME = "home";

    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1," + MAX_NAME_LENGTH + "}");

    public Home {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(world, "world");
        name = normalizeName(name);
        if (name == null) {
            throw new IllegalArgumentException(
                    "invalid home name (use 1-" + MAX_NAME_LENGTH + " lowercase letters, digits, '_' or '-')");
        }
        if (world.isBlank()) {
            throw new IllegalArgumentException("home world must not be blank");
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("home position must be finite numbers");
        }
    }

    /**
     * Trims, lowercases and validates a home name.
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
