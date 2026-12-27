package dev.sparklee.core.module.modules.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShopConfigTest {

    @TempDir
    Path temp;

    @Test
    void newConfigWritesCommentedDefaultsAndParsesThem() throws Exception {
        Path file = temp.resolve("features/shop.yml");
        ShopConfig config = ShopConfig.loadOrCreate(file);

        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("# SparkleeCore shop settings."), text);
        assertTrue(text.contains("# Shop opened by /shop with no arguments"), text);
        assertTrue(text.contains("default-shop: blocks"));
        assertTrue(text.contains("disabled-gamemodes: []"));
        assertEquals("blocks", config.defaultShop());
        assertEquals("shops", config.shopsFolder());
        assertEquals(54, config.mainMenu().size());
        assertEquals("&6Shop", config.mainMenu().title());
        assertEquals(54, config.shopMenuSize());
        assertEquals(List.of(), config.disabledWorlds());
        assertEquals(List.of(), config.disabledGamemodes());
        assertTrue(config.confirmPurchases());
        assertTrue(config.confirmSales());
        assertEquals("ENTITY_EXPERIENCE_ORB_PICKUP", config.sounds().buy());
        assertEquals("ENTITY_PLAYER_LEVELUP", config.sounds().sell());
        assertEquals("BLOCK_NOTE_BLOCK_BASS", config.sounds().error());
        assertTrue(config.sell().enabled());
        assertEquals(5, config.sell().rows());
        assertEquals(45, config.sell().size());
        assertEquals(36, config.sell().storageSlotCount());
        assertEquals(44, config.sell().confirmSlot());
        assertFalse(config.sell().autoSellOnClose());
        assertEquals(27, config.amountMenu().size());
        assertEquals(13, config.amountMenu().displaySlot());
        assertEquals(11, config.amountMenu().confirmSlot());
        assertEquals(15, config.amountMenu().cancelSlot());
        assertEquals(26, config.amountMenu().plusSlot());
        assertEquals(18, config.amountMenu().minusSlot());
        assertEquals(Map.of(0, 1, 1, 8, 2, 16, 3, 32, 4, 64), config.amountMenu().presets());
        assertTrue(config.transactionLog().enabled());
        assertEquals("logs/shop-transactions.log", config.transactionLog().path());
        assertTrue(config.transactionLog().format().contains("{player}"));
        assertEquals(2, config.numberFormat().decimals());
        assertTrue(config.numberFormat().abbreviations());
    }

    @Test
    void missingSectionsAreAppendedOnceAndPresentValuesWin() throws Exception {
        Path file = temp.resolve("features/shop.yml");
        Files.createDirectories(file.getParent());
        String old = "enabled: true\ndefault-shop: blocks\nmain-menu:\n  title: \"&aFresh\"\n";
        Files.writeString(file, old, StandardCharsets.UTF_8);

        ShopConfig config = ShopConfig.loadOrCreate(file);

        assertEquals("&aFresh", config.mainMenu().title());
        assertEquals(54, config.mainMenu().size());
        assertFalse(config.sell().autoSellOnClose());
        String appended = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(appended.startsWith(old));
        assertTrue(appended.contains("# sell defaults:"), appended);
        assertTrue(appended.contains("auto-sell-on-close: false"), appended);
        assertEquals(1, occurrences(appended, "\nsell:"), "sell section appended exactly once");

        String snapshot = appended;
        ShopConfig again = ShopConfig.loadOrCreate(file);
        assertEquals(snapshot, Files.readString(file, StandardCharsets.UTF_8),
                "second load must not append duplicate sections");
        assertEquals("&aFresh", again.mainMenu().title());
    }

    @Test
    void invalidConfigThrowsBeforeWritingAnything() throws Exception {
        Path file = temp.resolve("features/shop.yml");
        Files.createDirectories(file.getParent());
        String broken = "enabled: true\nmain-menu:\n  size: 13\n  layout:\n    - short\n";
        Files.writeString(file, broken, StandardCharsets.UTF_8);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ShopConfig.loadOrCreate(file));
        assertTrue(error.getMessage().contains("main-menu.size"), error.getMessage());
        assertEquals(broken, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void invalidYamlThrowsWithoutModifyingTheFile() throws Exception {
        Path file = temp.resolve("features/shop.yml");
        Files.createDirectories(file.getParent());
        String broken = "enabled: true\nmain-menu: [unclosed\n";
        Files.writeString(file, broken, StandardCharsets.UTF_8);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ShopConfig.loadOrCreate(file));
        assertTrue(error.getMessage().contains("not valid YAML"), error.getMessage());
        assertEquals(broken, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void validatesGamemodesPresetsSlotsAndSizes() throws Exception {
        assertBad("disabled-gamemodes: [FLYING]\n", "disabled-gamemodes");
        assertBad("amount-menu:\n  size: 27\n  presets:\n    40: 1\n", "preset slot out of range");
        assertBad("amount-menu:\n  confirm-slot: 13\n", "distinct");
        assertBad("sell:\n  rows: 8\n", "sell.rows");
        assertBad("sell:\n  confirm-slot: 99\n", "sell.confirm-slot");
        assertBad("shops-folder: ../escape\n", "shops-folder");
        assertBad("main-menu:\n  layout:\n    - FFFFFFFFF\n", "main-menu.layout");
    }

    @Test
    void unknownSellSoundIsSilentAndBlankFileUsesDefaults() throws Exception {
        Path file = temp.resolve("features/blank.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "", StandardCharsets.UTF_8);
        ShopConfig config = ShopConfig.loadOrCreate(file);
        assertTrue(Files.readString(file).contains("enabled: true"));
        assertEquals("blocks", config.defaultShop());

        Path sounds = temp.resolve("features/sounds.yml");
        Files.writeString(sounds, "enabled: true\nsounds:\n  buy: DOES_NOT_EXIST\n  sell: \"\"\n");
        assertThrows(IllegalArgumentException.class, () -> ShopConfig.loadOrCreate(sounds),
                "a blank sound is invalid; an unknown name is silent");
        Files.writeString(sounds, "enabled: true\nsounds:\n  buy: DOES_NOT_EXIST\n  sell: ENTITY_PLAYER_LEVELUP\n");
        ShopConfig parsed = ShopConfig.loadOrCreate(sounds);
        assertEquals("DOES_NOT_EXIST", parsed.sounds().buy(),
                "unknown sound names are kept and resolve silently at playback");
        assertEquals("ENTITY_PLAYER_LEVELUP", parsed.sounds().sell());
    }

    @Test
    void bundledLanguageFilesHaveKeyParityAndRequiredMessages() throws Exception {
        YamlConfiguration en = loadResource("/lang/shop/en.yml");
        YamlConfiguration pl = loadResource("/lang/shop/pl.yml");
        Set<String> enKeys = keys(en, "");
        Set<String> plKeys = keys(pl, "");
        assertEquals(enKeys, plKeys);
        for (String key : enKeys) {
            String value = en.getString(key);
            assertTrue(value != null, "missing English key " + key);
            String polish = pl.getString(key);
            assertTrue(polish != null, "missing Polish key " + key);
            if (!key.equals("menu.filler-name")) {
                assertFalse(value.isBlank(), "blank English key " + key);
                assertFalse(polish.isBlank(), "blank Polish key " + key);
            }
        }
        assertTrue(enKeys.contains("sellgui.confirm-name"), "sell GUI labels use the sellgui namespace");
        assertTrue(enKeys.contains("sell.hand-success"), "sell messages are not overwritten by icon labels");
        for (String required : List.of("no-permission", "error", "help.header", "help.line-1", "help.line-8",
                "buy.success", "sell.success", "sell.all-success", "sell.sellgui-success", "worth.hand", "check.found",
                "modifier.usage", "reload.success", "reload.failed")) {
            assertTrue(enKeys.contains(required), "missing key " + required);
        }
    }

    private void assertBad(String body, String needle) throws Exception {
        Path file = temp.resolve("features/bad-" + Math.abs(body.hashCode()) + ".yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "enabled: true\n" + body, StandardCharsets.UTF_8);
        String before = Files.readString(file);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ShopConfig.loadOrCreate(file));
        assertTrue(error.getMessage().contains(needle), "expected '" + needle + "' in: " + error.getMessage());
        assertEquals(before, Files.readString(file));
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = text.indexOf(needle, from);
            if (at < 0) {
                return count;
            }
            count++;
            from = at + needle.length();
        }
    }

    private static YamlConfiguration loadResource(String name) throws Exception {
        try (InputStream in = ShopConfigTest.class.getResourceAsStream(name)) {
            assertNotNull(in, "resource " + name);
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            return yaml;
        }
    }

    private static Set<String> keys(ConfigurationSection section, String prefix) {
        Set<String> out = new LinkedHashSet<>();
        for (String key : section.getKeys(false)) {
            String full = prefix.isEmpty() ? key : prefix + "." + key;
            if (section.isConfigurationSection(key)) {
                ConfigurationSection child = section.getConfigurationSection(key);
                out.addAll(keys(child, full));
            } else {
                out.add(full);
            }
        }
        return out;
    }
}
