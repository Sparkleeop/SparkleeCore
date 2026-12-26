package dev.sparklee.core.module.modules.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class HomeTest {

    @Test
    void normalisesNames() {
        assertEquals("base", Home.normalizeName("  Base "));
        assertEquals("farm_1", Home.normalizeName("farm_1"));
        assertEquals("a-b", Home.normalizeName("A-B"));
        assertEquals("a".repeat(24), Home.normalizeName("a".repeat(24)));
    }

    @Test
    void rejectsInvalidNames() {
        assertNull(Home.normalizeName(null));
        assertNull(Home.normalizeName(""));
        assertNull(Home.normalizeName("   "));
        assertNull(Home.normalizeName("two words"));
        assertNull(Home.normalizeName("a.b"));
        assertNull(Home.normalizeName("k\u0105t"));
        assertNull(Home.normalizeName("a".repeat(25)));
    }

    @Test
    void recordNormalisesItsNameAndKeepsValues() {
        UUID owner = UUID.randomUUID();
        Home home = new Home(owner, "BASE", "world", 1.5, 64.0, -3.25, 90.0f, -15.5f);
        assertEquals(owner, home.owner());
        assertEquals("base", home.name());
        assertEquals("world", home.world());
        assertEquals(1.5, home.x());
        assertEquals(-3.25, home.z());
        assertEquals(90.0f, home.yaw());
    }

    @Test
    void recordRejectsBadValues() {
        UUID owner = UUID.randomUUID();
        assertThrows(NullPointerException.class, () -> new Home(null, "base", "world", 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Home(owner, "bad name", "world", 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Home(owner, "base", " ", 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Home(owner, "base", "world", Double.NaN, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Home(owner, "base", "world", 0, Double.POSITIVE_INFINITY, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Home(owner, "base", "world", 0, 0, 0, Float.NaN, 0));
    }
}
