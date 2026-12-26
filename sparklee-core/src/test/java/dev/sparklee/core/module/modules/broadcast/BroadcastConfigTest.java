package dev.sparklee.core.module.modules.broadcast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BroadcastConfigTest {

    @TempDir
    Path dir;

    @Test
    void appendsDefaultOnceAndKeepsTheToggle() throws Exception {
        Path file = dir.resolve("features/broadcast.yml");
        Files.createDirectories(file.getParent());
        String template = "# SparkleeCore feature toggle.\n# Set enabled to false to turn this feature off.\nenabled: true\n";
        Files.writeString(file, template, StandardCharsets.UTF_8);

        BroadcastConfig config = BroadcastConfig.loadOrCreate(file);
        assertEquals(BroadcastConfig.DEFAULT_FORMAT, config.format());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(template), "the core's toggle comment and enabled line stay first");
        assertTrue(after.contains("format: \"&6[Broadcast] &f<message>\""));
        assertEquals(1, occurrences(after, "format:"));

        assertEquals(BroadcastConfig.DEFAULT_FORMAT, BroadcastConfig.loadOrCreate(file).format());
        assertEquals(after, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void readsCustomFormatWithoutRewritingTheFile() throws Exception {
        Path file = dir.resolve("broadcast.yml");
        String custom = "enabled: true\n# my notes\nformat: \"&e<player>&7: &f%message%\"\n";
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        BroadcastConfig config = BroadcastConfig.loadOrCreate(file);
        assertEquals("&e<player>&7: &f%message%", config.format());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void createsFileWithDefaultsWhenMissing() throws Exception {
        Path file = dir.resolve("nested/broadcast.yml");
        Files.createDirectories(file.getParent());

        assertEquals(BroadcastConfig.DEFAULT_FORMAT, BroadcastConfig.loadOrCreate(file).format());
        assertTrue(Files.readString(file, StandardCharsets.UTF_8).contains("<message>"));
    }

    @Test
    void rejectsInvalidFormats() throws Exception {
        Path file = dir.resolve("broadcast.yml");
        for (String bad : new String[] {
            "enabled: true\nformat: \"\"\n",
            "enabled: true\nformat: \"   \"\n",
            "enabled: true\nformat: \"no placeholder here\"\n",
            "enabled: true\nformat: 42\n",
            "enabled: true\nformat: true\n",
            "enabled: true\nformat:\n"
        }) {
            Files.writeString(file, bad, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> BroadcastConfig.loadOrCreate(file), bad);
            assertTrue(ex.getMessage().contains("format"), ex.getMessage());
        }
    }

    @Test
    void rejectsBrokenYaml() throws Exception {
        Path file = dir.resolve("broadcast.yml");
        Files.writeString(file, "enabled: [broken\n", StandardCharsets.UTF_8);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> BroadcastConfig.loadOrCreate(file));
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
