package dev.sparklee.core.module.modules.lagclearer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LagClearerConfigTest {

    @TempDir
    Path dir;

    @Test
    void appendsDefaultOnceAndKeepsTheToggle() throws Exception {
        Path file = dir.resolve("features/lagclearer.yml");
        Files.createDirectories(file.getParent());
        String template = "# SparkleeCore feature toggle.\n# Set enabled to false to turn this feature off.\nenabled: true\n";
        Files.writeString(file, template, StandardCharsets.UTF_8);

        LagClearerConfig config = LagClearerConfig.loadOrCreate(file);
        assertEquals(300, config.intervalSeconds());
        assertEquals(6_000L, config.intervalTicks());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(template), "the core's toggle comment and enabled line stay first");
        assertTrue(after.contains("interval-seconds: 300"));
        assertEquals(1, occurrences(after, "interval-seconds:"));

        assertEquals(300, LagClearerConfig.loadOrCreate(file).intervalSeconds());
        assertEquals(after, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void readsCustomValueWithoutRewritingTheFile() throws Exception {
        Path file = dir.resolve("lagclearer.yml");
        String custom = "enabled: true\n# my notes\ninterval-seconds: 15\n";
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        LagClearerConfig config = LagClearerConfig.loadOrCreate(file);
        assertEquals(15, config.intervalSeconds());
        assertEquals(300L, config.intervalTicks());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void createsFileWithDefaultsWhenMissing() throws Exception {
        Path file = dir.resolve("nested/lagclearer.yml");
        Files.createDirectories(file.getParent());

        assertEquals(300, LagClearerConfig.loadOrCreate(file).intervalSeconds());
        assertTrue(Files.readString(file, StandardCharsets.UTF_8).contains("interval-seconds: 300"));
    }

    @Test
    void acceptsBoundaryValues() throws Exception {
        Path file = dir.resolve("lagclearer.yml");
        Files.writeString(file, "enabled: true\ninterval-seconds: 5\n", StandardCharsets.UTF_8);
        assertEquals(5, LagClearerConfig.loadOrCreate(file).intervalSeconds());
        Files.writeString(file, "enabled: true\ninterval-seconds: 86400\n", StandardCharsets.UTF_8);
        assertEquals(86_400, LagClearerConfig.loadOrCreate(file).intervalSeconds());
    }

    @Test
    void rejectsInvalidValues() throws Exception {
        Path file = dir.resolve("lagclearer.yml");
        for (String bad : new String[] {
            "enabled: true\ninterval-seconds: 4\n",
            "enabled: true\ninterval-seconds: 0\n",
            "enabled: true\ninterval-seconds: -5\n",
            "enabled: true\ninterval-seconds: 86401\n",
            "enabled: true\ninterval-seconds: often\n",
            "enabled: true\ninterval-seconds: 2.5\n",
            "enabled: true\ninterval-seconds: true\n",
            "enabled: true\ninterval-seconds:\n"
        }) {
            Files.writeString(file, bad, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> LagClearerConfig.loadOrCreate(file), bad);
            assertTrue(ex.getMessage().contains("interval-seconds"), ex.getMessage());
        }
    }

    @Test
    void rejectsBrokenYaml() throws Exception {
        Path file = dir.resolve("lagclearer.yml");
        Files.writeString(file, "enabled: [broken\n", StandardCharsets.UTF_8);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LagClearerConfig.loadOrCreate(file));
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
