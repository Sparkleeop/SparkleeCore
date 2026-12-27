package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsMessagesTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.messages");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static final Set<String> EXPECTED_KEYS = Set.of(
            "player-only", "no-permission", "error",
            "usage.kits", "usage.kit",
            "admin.no-permission", "admin.usage", "admin.kit-not-found",
            "admin.reset-done", "admin.reset-missing",
            "claim.claimed", "claim.not-found", "claim.no-permission", "claim.one-time-claimed",
            "claim.cooldown", "claim.inventory-full", "claim.changed",
            "list.header", "list.empty", "list.line-available", "list.line-cooldown", "list.line-claimed",
            "menu.empty",
            "gui.title", "gui.status-available", "gui.status-cooldown", "gui.status-claimed", "gui.click-claim");

    @TempDir
    Path dataFolder;

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Map<String, String> bundle(String locale) throws Exception {
        String resource = "lang/kits/" + locale + ".yml";
        try (InputStream in = KitsMessagesTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, resource + " must be bundled in the jar");
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            Map<String, String> out = new TreeMap<>();
            collect(yaml, "", out);
            return out;
        }
    }

    private static void collect(ConfigurationSection section, String prefix, Map<String, String> out) {
        for (String key : section.getKeys(false)) {
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            if (section.isConfigurationSection(key)) {
                collect(section.getConfigurationSection(key), path, out);
            } else {
                out.put(path, String.valueOf(section.get(key)));
            }
        }
    }

    @Test
    void englishAndPolishBundlesCoverEveryKey() throws Exception {
        Map<String, String> en = bundle("en");
        Map<String, String> pl = bundle("pl");
        assertEquals(EXPECTED_KEYS, en.keySet());
        assertEquals(EXPECTED_KEYS, pl.keySet());
        for (Map.Entry<String, String> entry : en.entrySet()) {
            assertFalse(entry.getValue().isBlank(), "empty English message: " + entry.getKey());
            assertFalse(pl.get(entry.getKey()).isBlank(), "empty Polish message: " + entry.getKey());
        }
        assertFalse(en.get("claim.claimed").equals(pl.get("claim.claimed")));
        assertFalse(en.get("gui.title").equals(pl.get("gui.title")));
    }

    @Test
    void polishLocaleRendersPolishRepliesThroughTextService() throws Exception {
        TextService text = new TextService(dataFolder, LOGGER, "pl");
        text.load();
        Messages messages = text.bundle(KitsModule.ID);
        FakePlayer player = new FakePlayer("Ola");

        assertEquals("Odebrałeś kit Starter.",
                plain(messages.get(player.player(), "claim.claimed", "kit", "Starter")));
        assertEquals("Kit Daily ma jeszcze odpoczynek przez 1h 0m.",
                plain(messages.get(player.player(), "claim.cooldown", "kit", "Daily", "time", "1h 0m")));
        assertEquals("Kity (2):",
                plain(messages.get(player.player(), "list.header", "count", "2")));
        assertEquals("Kity",
                plain(messages.get(player.player(), "gui.title")));
        assertEquals("Nie masz dostępnych kitów.",
                plain(messages.get(player.player(), "list.empty")));
    }

    @Test
    void diskPolishOverridesAndOtherLocalesFallBackToEnglish() throws Exception {
        Path polish = dataFolder.resolve("lang/kits/pl.yml");
        Files.createDirectories(polish.getParent());
        Files.writeString(polish, "claim:\n  claimed: \"&aPL <kit>\"\n");
        TextService text = new TextService(dataFolder, LOGGER, "pl");
        text.load();
        Messages messages = text.bundle(KitsModule.ID);
        FakePlayer player = new FakePlayer("Ola");

        assertEquals("PL Starter",
                plain(messages.get(player.player(), "claim.claimed", "kit", "Starter")));
        assertEquals("Tej komendy mogą używać tylko gracze.",
                plain(messages.get(player.player(), "player-only")),
                "keys missing from the disk file come from the bundled Polish bundle");
        assertEquals("Kity", plain(messages.get(player.player(), "gui.title")));
        assertTrue(Files.exists(dataFolder.resolve("lang/kits/en.yml")),
                "bundled English fallback file is written on first use");

        TextService german = new TextService(dataFolder, LOGGER, "de");
        german.load();
        Messages fallback = german.bundle(KitsModule.ID);
        assertEquals("Only players can use kit commands.",
                plain(fallback.get(player.player(), "player-only")),
                "unsupported locales fall back to English");
        assertEquals("No kits are available to you.",
                plain(fallback.get(player.player(), "menu.empty")));
        assertEquals("Kits (1):",
                plain(fallback.get(player.player(), "list.header", "count", "1")));
    }
}
