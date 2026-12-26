package dev.sparklee.core.module.modules.warps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class WarpTest {

    @Test
    void normalisesNames() {
        assertEquals("spawn", Warp.normalizeName("  Spawn "));
        assertEquals("market_1", Warp.normalizeName("market_1"));
        assertEquals("a-b", Warp.normalizeName("A-B"));
        assertEquals("a".repeat(24), Warp.normalizeName("a".repeat(24)));
    }

    @Test
    void rejectsInvalidNames() {
        assertNull(Warp.normalizeName(null));
        assertNull(Warp.normalizeName(""));
        assertNull(Warp.normalizeName("   "));
        assertNull(Warp.normalizeName("two words"));
        assertNull(Warp.normalizeName("a.b"));
        assertNull(Warp.normalizeName("k\u0105t"));
        assertNull(Warp.normalizeName("a".repeat(25)));
    }

    @Test
    void recordNormalisesAndKeepsValues() {
        Warp warp = new Warp("SPAWN", "world", 1.5, 64.0, -3.25, 90.0f, -15.5f);
        assertEquals("spawn", warp.name());
        assertEquals("world", warp.world());
        assertEquals(1.5, warp.x());
        assertEquals(-3.25, warp.z());
        assertEquals(90.0f, warp.yaw());
        assertEquals(-15.5f, warp.pitch());
    }

    @Test
    void recordRejectsBadValues() {
        assertThrows(IllegalArgumentException.class, () -> new Warp("bad name", "world", 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Warp("spawn", " ", 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Warp("spawn", "world", Double.NaN, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Warp("spawn", "world", 0, Double.POSITIVE_INFINITY, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Warp("spawn", "world", 0, 0, 0, Float.NaN, 0));
    }
}
