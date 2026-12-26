package dev.sparklee.core.module.modules.spawn;

import java.util.Objects;

/**
 * The server spawn point, as stored in the database. Plain values only so it
 * can travel between the async database thread and the player's entity thread.
 */
public record SpawnPoint(String world, double x, double y, double z, float yaw, float pitch) {

    public SpawnPoint {
        Objects.requireNonNull(world, "world");
        if (world.isBlank()) {
            throw new IllegalArgumentException("spawn world must not be blank");
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("spawn position must be finite numbers");
        }
    }
}
