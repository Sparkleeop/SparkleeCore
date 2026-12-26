package dev.sparklee.core.module.modules.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EconomyConfigTest {

    @TempDir
    Path dir;

    @Test
    void appendsDefaultsOnceAndKeepsTheToggle() throws Exception {
        Path file = dir.resolve("features/economy.yml");
        Files.createDirectories(file.getParent());
        String template = "# SparkleeCore feature toggle.\n# Set enabled to false to turn this feature off.\nenabled: true\n";
        Files.writeString(file, template, StandardCharsets.UTF_8);

        EconomyConfig config = EconomyConfig.loadOrCreate(file);
        assertEquals(EconomyConfig.Mode.AUTO, config.mode());
        assertEquals(100.0, config.startingBalance());
        assertEquals("$", config.currencySymbol());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(template), "the core's toggle comment and enabled line stay first");
        assertTrue(after.contains("mode: auto"));
        assertTrue(after.contains("starting-balance: 100.0"));
        assertTrue(after.contains("currency-symbol: \"$\""));
        assertEquals(1, occurrences(after, "mode:"));
        assertEquals(1, occurrences(after, "starting-balance:"));
        assertEquals(1, occurrences(after, "currency-symbol:"));

        assertEquals(config, EconomyConfig.loadOrCreate(file));
        assertEquals(after, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void readsCustomValuesWithoutRewritingTheFile() throws Exception {
        Path file = dir.resolve("economy.yml");
        String custom = "enabled: true\nmode: VaultUnlocked\n# my notes\nstarting-balance: 12.5\ncurrency-symbol: \" € \"\n";
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        EconomyConfig config = EconomyConfig.loadOrCreate(file);
        assertEquals(EconomyConfig.Mode.VAULTUNLOCKED, config.mode());
        assertEquals(12.5, config.startingBalance());
        assertEquals("€", config.currencySymbol());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void createsFileWithDefaultsWhenMissing() throws Exception {
        Path file = dir.resolve("nested/economy.yml");
        Files.createDirectories(file.getParent());

        EconomyConfig config = EconomyConfig.loadOrCreate(file);
        assertEquals(EconomyConfig.Mode.AUTO, config.mode());
        assertEquals(100.0, config.startingBalance());
        assertEquals("$", config.currencySymbol());
        String written = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(written.contains("mode: auto"));
        assertTrue(written.contains("starting-balance: 100.0"));
        assertTrue(written.contains("currency-symbol: \"$\""));
    }

    @Test
    void acceptsEveryModeAndBoundaryNumbers() throws Exception {
        Path file = dir.resolve("economy.yml");
        Files.writeString(file, "enabled: true\nmode: sparklee\nstarting-balance: 0\n", StandardCharsets.UTF_8);
        EconomyConfig sparklee = EconomyConfig.loadOrCreate(file);
        assertEquals(EconomyConfig.Mode.SPARKLEE, sparklee.mode());
        assertEquals(0.0, sparklee.startingBalance());

        Files.writeString(file, "enabled: true\nmode: vault\nstarting-balance: 1000000000000\n", StandardCharsets.UTF_8);
        EconomyConfig vault = EconomyConfig.loadOrCreate(file);
        assertEquals(EconomyConfig.Mode.VAULT, vault.mode());
        assertEquals(1_000_000_000_000.0, vault.startingBalance());

        Files.writeString(file, "enabled: true\nmode: auto\nstarting-balance: 25\ncurrency-symbol: coins\n", StandardCharsets.UTF_8);
        EconomyConfig auto = EconomyConfig.loadOrCreate(file);
        assertEquals(EconomyConfig.Mode.AUTO, auto.mode());
        assertEquals(25.0, auto.startingBalance());
        assertEquals("coins", auto.currencySymbol());
    }

    @Test
    void rejectsInvalidModes() throws Exception {
        Path file = dir.resolve("economy.yml");
        for (String bad : new String[] {
            "enabled: true\nmode: bogus\n",
            "enabled: true\nmode: \"\"\n",
            "enabled: true\nmode:\n",
            "enabled: true\nmode: true\n",
            "enabled: true\nmode: 5\n",
            "enabled: true\nmode: [auto]\n"
        }) {
            Files.writeString(file, bad, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> EconomyConfig.loadOrCreate(file), bad);
            assertTrue(ex.getMessage().contains("mode"), ex.getMessage());
        }
    }

    @Test
    void rejectsInvalidStartingBalances() throws Exception {
        Path file = dir.resolve("economy.yml");
        for (String bad : new String[] {
            "enabled: true\nstarting-balance: -1\n",
            "enabled: true\nstarting-balance: 1000000000001\n",
            "enabled: true\nstarting-balance: .nan\n",
            "enabled: true\nstarting-balance: .inf\n",
            "enabled: true\nstarting-balance: often\n",
            "enabled: true\nstarting-balance: true\n",
            "enabled: true\nstarting-balance:\n"
        }) {
            Files.writeString(file, bad, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> EconomyConfig.loadOrCreate(file), bad);
            assertTrue(ex.getMessage().contains("starting-balance"), ex.getMessage());
        }
    }

    @Test
    void rejectsInvalidCurrencySymbols() throws Exception {
        Path file = dir.resolve("economy.yml");
        for (String bad : new String[] {
            "enabled: true\ncurrency-symbol: \"\"\n",
            "enabled: true\ncurrency-symbol: \"   \"\n",
            "enabled: true\ncurrency-symbol:\n",
            "enabled: true\ncurrency-symbol: 5\n",
            "enabled: true\ncurrency-symbol: [\"$\"]\n"
        }) {
            Files.writeString(file, bad, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> EconomyConfig.loadOrCreate(file), bad);
            assertTrue(ex.getMessage().contains("currency-symbol"), ex.getMessage());
        }
    }

    @Test
    void rejectsBrokenYaml() throws Exception {
        Path file = dir.resolve("economy.yml");
        Files.writeString(file, "enabled: [broken\n", StandardCharsets.UTF_8);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> EconomyConfig.loadOrCreate(file));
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
