package dev.sparklee.core.module.modules.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HomesConfigTest {

    @TempDir
    Path dir;

    @Test
    void appendsDefaultOnceAndKeepsTheToggle() throws Exception {
        Path file = dir.resolve("features/homes.yml");
        Files.createDirectories(file.getParent());
        String template = "# SparkleeCore feature toggle.\n# Set enabled to false to turn this feature off.\nenabled: true\n";
        Files.writeString(file, template, StandardCharsets.UTF_8);

        assertEquals(3, HomesConfig.loadOrCreate(file).maxHomes());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(template), "the core's toggle comment and enabled line stay first");
        assertTrue(after.contains("max-homes: 3"));
        assertEquals(1, occurrences(after, "max-homes:"));

        // Loading again sees the key and does not append a second copy.
        assertEquals(3, HomesConfig.loadOrCreate(file).maxHomes());
        assertEquals(after, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void readsCustomValueWithoutRewritingTheFile() throws Exception {
        Path file = dir.resolve("homes.yml");
        String custom = "enabled: true\n# my notes\nmax-homes: 5\n";
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        assertEquals(5, HomesConfig.loadOrCreate(file).maxHomes());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void createsFileWithDefaultsWhenMissing() throws Exception {
        Path file = dir.resolve("nested/homes.yml");
        Files.createDirectories(file.getParent());

        assertEquals(3, HomesConfig.loadOrCreate(file).maxHomes());
        assertTrue(Files.readString(file, StandardCharsets.UTF_8).contains("max-homes: 3"));
    }

    @Test
    void rejectsInvalidValues() throws Exception {
        Path file = dir.resolve("homes.yml");
        for (String bad : new String[] {
            "enabled: true\nmax-homes: 0\n",
            "enabled: true\nmax-homes: -2\n",
            "enabled: true\nmax-homes: many\n",
            "enabled: true\nmax-homes: 2.5\n",
            "enabled: true\nmax-homes: true\n",
            "enabled: true\nmax-homes:\n"
        }) {
            Files.writeString(file, bad, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> HomesConfig.loadOrCreate(file), bad);
            assertTrue(ex.getMessage().contains("max-homes"), ex.getMessage());
        }
    }

    @Test
    void rejectsBrokenYaml() throws Exception {
        Path file = dir.resolve("homes.yml");
        Files.writeString(file, "enabled: [broken\n", StandardCharsets.UTF_8);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> HomesConfig.loadOrCreate(file));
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
