package dev.sparklee.core.module.modules.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class SpawnPointTest {

    @Test
    void keepsFiniteValues() {
        SpawnPoint spawn = new SpawnPoint("world", 1.5, 64.0, -3.25, 90.0f, -15.5f);
        assertEquals("world", spawn.world());
        assertEquals(1.5, spawn.x());
        assertEquals(64.0, spawn.y());
        assertEquals(-3.25, spawn.z());
        assertEquals(90.0f, spawn.yaw());
        assertEquals(-15.5f, spawn.pitch());
    }

    @Test
    void rejectsBadValues() {
        assertThrows(NullPointerException.class, () -> new SpawnPoint(null, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SpawnPoint(" ", 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SpawnPoint("world", Double.NaN, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SpawnPoint("world", 0, Double.POSITIVE_INFINITY, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SpawnPoint("world", 0, 0, Double.NEGATIVE_INFINITY, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SpawnPoint("world", 0, 0, 0, Float.NaN, 0));
        assertThrows(IllegalArgumentException.class, () -> new SpawnPoint("world", 0, 0, 0, 0, Float.NEGATIVE_INFINITY));
    }
}
