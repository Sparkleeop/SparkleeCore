package dev.sparklee.core.module.modules.tpa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TpaConfigTest {

    @TempDir
    Path dir;

    @Test
    void appendsDefaultOnceAndKeepsTheToggle() throws Exception {
        Path file = dir.resolve("features/tpa.yml");
        Files.createDirectories(file.getParent());
        String template = "# SparkleeCore feature toggle.\n# Set enabled to false to turn this feature off.\nenabled: true\n";
        Files.writeString(file, template, StandardCharsets.UTF_8);

        TpaConfig config = TpaConfig.loadOrCreate(file);
        assertEquals(60, config.timeoutSeconds());
        assertEquals(60_000L, config.timeoutMillis());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(template), "the core's toggle comment and enabled line stay first");
        assertTrue(after.contains("timeout-seconds: 60"));
        assertEquals(1, occurrences(after, "timeout-seconds:"));

        assertEquals(60, TpaConfig.loadOrCreate(file).timeoutSeconds());
        assertEquals(after, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void readsCustomValueWithoutRewritingTheFile() throws Exception {
        Path file = dir.resolve("tpa.yml");
        String custom = "enabled: true\n# my notes\ntimeout-seconds: 30\n";
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        TpaConfig config = TpaConfig.loadOrCreate(file);
        assertEquals(30, config.timeoutSeconds());
        assertEquals(30_000L, config.timeoutMillis());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void createsFileWithDefaultsWhenMissing() throws Exception {
        Path file = dir.resolve("nested/tpa.yml");
        Files.createDirectories(file.getParent());

        assertEquals(60, TpaConfig.loadOrCreate(file).timeoutSeconds());
        assertTrue(Files.readString(file, StandardCharsets.UTF_8).contains("timeout-seconds: 60"));
    }

    @Test
    void rejectsInvalidValues() throws Exception {
        Path file = dir.resolve("tpa.yml");
        for (String bad : new String[] {
            "enabled: true\ntimeout-seconds: 0\n",
            "enabled: true\ntimeout-seconds: -5\n",
            "enabled: true\ntimeout-seconds: 86401\n",
            "enabled: true\ntimeout-seconds: many\n",
            "enabled: true\ntimeout-seconds: 2.5\n",
            "enabled: true\ntimeout-seconds: true\n",
            "enabled: true\ntimeout-seconds:\n"
        }) {
            Files.writeString(file, bad, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> TpaConfig.loadOrCreate(file), bad);
            assertTrue(ex.getMessage().contains("timeout-seconds"), ex.getMessage());
        }
    }

    @Test
    void rejectsBrokenYaml() throws Exception {
        Path file = dir.resolve("tpa.yml");
        Files.writeString(file, "enabled: [broken\n", StandardCharsets.UTF_8);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> TpaConfig.loadOrCreate(file));
        assertTrue(ex.getMessage().contains("not valid YAML"), ex.getMessage());
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }
}
