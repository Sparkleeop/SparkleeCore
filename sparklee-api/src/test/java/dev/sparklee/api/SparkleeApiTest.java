package dev.sparklee.api;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SparkleeApiTest {

    @Test
    void acceptsCurrentAndOlderMinors() {
        assertTrue(SparkleeApi.isCompatible("1.0"));
        assertTrue(SparkleeApi.isCompatible("1"));
        assertTrue(SparkleeApi.isCompatible("1.0.0"));
    }

    @Test
    void rejectsNewerMinorAndOtherMajors() {
        assertFalse(SparkleeApi.isCompatible("1.1"));
        assertFalse(SparkleeApi.isCompatible("2.0"));
        assertFalse(SparkleeApi.isCompatible("0.9"));
    }

    @Test
    void rejectsGarbage() {
        assertFalse(SparkleeApi.isCompatible(""));
        assertFalse(SparkleeApi.isCompatible("soon"));
        assertFalse(SparkleeApi.isCompatible(null));
    }
}
