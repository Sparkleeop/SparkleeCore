package dev.sparklee.core.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FeatureConfigTest {

    @TempDir
    Path dir;

    @Test
    void createsMissingFileEnabledByDefault() throws IOException {
        FeatureConfig config = FeatureConfig.loadOrCreate(dir, "homes");

        assertTrue(config.enabled());
        assertEquals(dir.resolve("homes.yml"), config.file());
        assertTrue(Files.exists(config.file()));
        assertTrue(Files.readString(config.file()).contains("enabled: true"));
    }

    @Test
    void readsEnabledFalse() throws IOException {
        Files.writeString(dir.resolve("homes.yml"), "enabled: false\n");

        FeatureConfig config = FeatureConfig.loadOrCreate(dir, "homes");

        assertFalse(config.enabled());
    }

    @Test
    void missingKeyDefaultsTrueAndFileStaysUntouched() throws IOException {
        Path file = dir.resolve("homes.yml");
        Files.writeString(file, "greeting: hi\n");

        FeatureConfig config = FeatureConfig.loadOrCreate(dir, "homes");

        assertTrue(config.enabled());
        assertEquals("greeting: hi\n", Files.readString(file));
    }

    @Test
    void rejectsNonBooleanEnabled() throws IOException {
        Files.writeString(dir.resolve("homes.yml"), "enabled: maybe\n");

        IllegalArgumentException ex =
                assertThrows(IllegalArgumentException.class, () -> FeatureConfig.loadOrCreate(dir, "homes"));

        assertTrue(ex.getMessage().contains("'enabled' must be true or false"), ex.getMessage());
    }

    @Test
    void rejectsInvalidYamlWithClearReason() throws IOException {
        Files.writeString(dir.resolve("homes.yml"), "enabled: [true\n");

        IllegalArgumentException ex =
                assertThrows(IllegalArgumentException.class, () -> FeatureConfig.loadOrCreate(dir, "homes"));

        assertTrue(ex.getMessage().contains("not valid YAML"), ex.getMessage());
    }
}
