package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsConfigTest {

    @TempDir
    Path dataFolder;

    private Path configFile() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        return features.resolve("kits.yml");
    }

    private KitsConfig load(String body) throws Exception {
        Path file = configFile();
        Files.writeString(file, body);
        return KitsConfig.loadOrCreate(file);
    }

    private void assertBad(String body, String fragment) throws Exception {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> load(body));
        assertTrue(error.getMessage().startsWith("features/kits.yml: "), error.getMessage());
        assertTrue(error.getMessage().contains(fragment),
                "expected '" + fragment + "' in: " + error.getMessage());
    }

    private static String kitWith(String optionLines) {
        return "enabled: true\nkits:\n  test:\n    name: Test\n    icon: STONE\n"
                + "    items:\n      - material: STONE\n" + optionLines;
    }

    private static String items(String itemYaml) {
        return "enabled: true\nkits:\n  test:\n    name: Test\n    icon: STONE\n"
                + "    items:\n" + itemYaml;
    }

    // ---- first use / defaults --------------------------------------------

    @Test
    void missingKitsKeyAppendsCommentedDocsAndEmptyKitsOnce() throws Exception {
        Path file = configFile();
        Files.writeString(file, "enabled: true\n");

        KitsConfig config = KitsConfig.loadOrCreate(file);

        assertTrue(config.kits().isEmpty());
        assertTrue(config.ordered().isEmpty());
        assertTrue(config.slots().isEmpty());
        String first = Files.readString(file);
        assertTrue(first.startsWith("enabled: true\n"), first);
        assertTrue(first.contains("# Kits are configured by id under 'kits'."), first);
        assertTrue(first.contains("kits: {}"), first);
        assertTrue(first.contains("icon: { material: CHEST"), "example must be commented out: " + first);
        assertFalse(first.matches("(?s).*\\n\\s*starter:\\s*\\n.*"), "no active example kit: " + first);

        KitsConfig.loadOrCreate(file);
        assertEquals(first, Files.readString(file), "defaults must be appended only once");
    }

    @Test
    void missingConfigFileGetsDocsAndEmptyKitsWithoutEnabledKey() throws Exception {
        Path file = dataFolder.resolve("fresh/kits.yml");
        Files.createDirectories(file.getParent());

        KitsConfig config = KitsConfig.loadOrCreate(file);

        assertTrue(config.kits().isEmpty());
        String written = Files.readString(file);
        assertTrue(written.contains("kits: {}"), written);
        assertTrue(written.contains("# Kits are configured by id"), written);
        assertFalse(written.contains("\nenabled:"), "enabled belongs to the core feature file");
    }

    @Test
    void explicitEmptyKitsIsLeftAlone() throws Exception {
        String body = "enabled: true\nkits: {}\n";
        Path file = configFile();
        Files.writeString(file, body);

        KitsConfig config = KitsConfig.loadOrCreate(file);

        assertTrue(config.kits().isEmpty());
        assertEquals(body, Files.readString(file));
    }

    @Test
    void enabledFlagIsAcceptedButIgnoredByModuleConfig() throws Exception {
        KitsConfig config = load(kitWith(""));
        assertTrue(config.kits().containsKey("test"));
        KitsConfig withoutToggle = load("kits:\n  test:\n    name: Test\n    icon: STONE\n"
                + "    items:\n      - material: STONE\n");
        assertTrue(withoutToggle.kits().containsKey("test"));
    }

    // ---- valid schema -----------------------------------------------------

    @Test
    void parsesFullKitSchemaAndDefaults() throws Exception {
        KitsConfig config = load("""
                enabled: true
                kits:
                  daily:
                    name: "&6Daily kit"
                    icon:
                      material: CHEST
                      name: "&6Daily"
                      lore:
                        - "&7Free stuff"
                    items:
                      - material: APPLE
                        amount: 3
                        name: "&aApple"
                        lore: ["&7Tasty"]
                        enchantments:
                          sharpness: 2
                          "minecraft:unbreaking": 1
                        damage: 0
                        unbreakable: true
                        custom-model-data: 7
                    commands:
                      - "say <player> claimed daily"
                      - "/give <player> stone 1"
                    cooldown-seconds: 3600
                    one-time: false
                    order: 2
                    slot: 10
                  vip:
                    name: "VIP kit"
                    icon: DIAMOND
                    items:
                      - material: DIAMOND_SWORD
                        enchantments: {}
                    permission: ""
                    slot: 0
                  defaults:
                    name: "Defaults"
                    icon: { material: STONE }
                    items:
                      - { material: STONE, amount: 1 }
                      - { material: DIRT }
                """);

        assertEquals(3, config.kits().size());
        assertEquals(List.of("defaults", "vip", "daily"),
                config.ordered().stream().map(KitDefinition::id).toList());
        assertEquals("daily", config.find("  DAILY ").orElseThrow().id());
        assertTrue(config.find("missing").isEmpty());
        assertTrue(config.find(null).isEmpty());

        KitDefinition daily = config.kits().get("daily");
        assertEquals("&6Daily kit", daily.name());
        assertEquals(Material.CHEST, daily.icon().material());
        assertEquals("&6Daily", daily.icon().name());
        assertEquals(List.of("&7Free stuff"), daily.icon().lore());
        assertEquals(3600, daily.cooldownSeconds());
        assertEquals(3_600_000L, daily.cooldownMillis());
        assertFalse(daily.oneTime());
        assertEquals("sparklee.kits.daily", daily.permission());
        assertTrue(daily.requiresPermission());
        assertEquals(2, daily.order());
        assertEquals(10, daily.slot());
        assertEquals(List.of("say <player> claimed daily", "give <player> stone 1"), daily.commands());

        KitItem item = daily.items().get(0);
        assertEquals(Material.APPLE, item.material());
        assertEquals(3, item.amount());
        assertEquals("&aApple", item.name());
        assertEquals(List.of("&7Tasty"), item.lore());
        assertEquals(Map.of("sharpness", 2, "unbreaking", 1), item.enchantments());
        assertEquals(List.of("sharpness", "unbreaking"), List.copyOf(item.enchantments().keySet()));
        assertEquals(0, item.damage());
        assertTrue(item.unbreakable());
        assertEquals(7, item.customModelData());

        KitDefinition vip = config.kits().get("vip");
        assertEquals("", vip.permission());
        assertFalse(vip.requiresPermission());
        assertEquals(0, vip.cooldownSeconds());
        assertFalse(vip.oneTime());
        assertEquals(0, vip.order());
        assertEquals(0, vip.slot());
        assertNull(vip.icon().name());
        assertTrue(vip.icon().lore().isEmpty());
        assertTrue(vip.commands().isEmpty());
        assertEquals(1, vip.items().get(0).amount());
        assertNull(vip.items().get(0).name());
        assertTrue(vip.items().get(0).enchantments().isEmpty());
        assertNull(vip.items().get(0).damage());
        assertFalse(vip.items().get(0).unbreakable());
        assertNull(vip.items().get(0).customModelData());

        KitDefinition defaults = config.kits().get("defaults");
        assertEquals("sparklee.kits.defaults", defaults.permission());
        assertNull(defaults.slot());
        assertEquals(2, defaults.items().size());
        assertEquals(1, defaults.items().get(1).amount());

        assertEquals(Map.of("vip", 0, "defaults", 1, "daily", 10), config.slots());
    }

    @Test
    void permissionNullAndQuotedEmptyMeanBasePermissionOnly() throws Exception {
        KitsConfig config = load("""
                kits:
                  a:
                    name: A
                    icon: STONE
                    items: [{material: STONE}]
                    permission:
                  b:
                    name: B
                    icon: STONE
                    items: [{material: STONE}]
                    permission: "   "
                  c:
                    name: C
                    icon: STONE
                    items: [{material: STONE}]
                    permission: "custom.node"
                """);
        assertEquals("", config.kits().get("a").permission());
        assertEquals("", config.kits().get("b").permission());
        assertEquals("custom.node", config.kits().get("c").permission());
    }

    @Test
    void enchantmentKeysAreNormalisedAndCaseInsensitive() throws Exception {
        KitsConfig config = load(items("""
                      - material: STONE_SWORD
                        enchantments:
                          "MINECRAFT:Sharpness": 1
                """));
        KitItem item = config.kits().get("test").items().get(0);
        assertEquals(Map.of("sharpness", 1), item.enchantments());
    }

    @Test
    void explicitSlotsSkipOccupiedAndFillRemainingInOrder() throws Exception {
        KitsConfig config = load("""
                kits:
                  first: {name: First, icon: STONE, items: [{material: STONE}], order: 1, slot: 2}
                  second: {name: Second, icon: STONE, items: [{material: STONE}], order: 2}
                  third: {name: Third, icon: STONE, items: [{material: STONE}], order: 3}
                """);
        assertEquals(Map.of("first", 2, "second", 0, "third", 1), config.slots());
    }

    // ---- invalid schema ---------------------------------------------------

    @Test
    void invalidYamlAndTopLevelKeysFailWithClearReason() throws Exception {
        assertBad("enabled: true\nkits: [unclosed\n", "not valid YAML");
        assertBad("enabled: true\nkits: {}\nextra: 1\n", "unknown key 'extra'");
        assertBad("enabled: true\nkits: nope\n", "kits must be a section");
        assertBad("enabled: true\nkits: []\n", "kits must be a section");
    }

    @Test
    void kitIdsAreValidatedAndSubcommandsAreReserved() throws Exception {
        String template = "kits:\n  %s:\n    name: T\n    icon: STONE\n    items: [{material: STONE}]\n";
        assertBad(template.replace("%s", "BadId"), "must use lowercase letters");
        assertBad(template.replace("%s", "has.dot"), "must use lowercase letters");
        assertBad(template.replace("%s", "-leading"), "must use lowercase letters");
        assertBad(template.replace("%s", "a".repeat(33)), "must use lowercase letters");
        assertBad(template.replace("%s", "reset"), "reserved for /kit subcommands");
        assertBad(template.replace("%s", "list"), "reserved for /kit subcommands");
    }

    @Test
    void kitBodyAndUnknownOptionsAreValidated() throws Exception {
        assertBad("kits:\n  test:\n", "kit 'test' must be a section");
        assertBad("kits:\n  test: nope\n", "kit 'test' must be a section");
        assertBad(kitWith("    unknown: 1\n"), "unknown option 'unknown' in kit 'test'");
        assertBad("kits:\n  test:\n    icon: STONE\n    items: [{material: STONE}]\n",
                "kit 'test' name must be text");
        assertBad("kits:\n  test:\n    name: \" \"\n    icon: STONE\n    items: [{material: STONE}]\n",
                "kit 'test' name must not be blank");
        assertBad("kits:\n  test:\n    name: 5\n    icon: STONE\n    items: [{material: STONE}]\n",
                "kit 'test' name must be text");
        assertBad("kits:\n  test:\n    name: T\n    items: [{material: STONE}]\n",
                "kit 'test' icon is required");
        assertBad("kits:\n  test:\n    name: T\n    icon: nope\n    items: [{material: STONE}]\n",
                "not a valid item material");
        assertBad("kits:\n  test:\n    name: T\n    icon: {}\n    items: [{material: STONE}]\n",
                "icon needs a material");
        assertBad("kits:\n  test:\n    name: T\n    icon: {material: STONE, extra: 1}\n"
                + "    items: [{material: STONE}]\n", "unknown option 'extra' in kit 'test' icon");
        assertBad("kits:\n  test:\n    name: T\n    icon: {material: AIR}\n"
                + "    items: [{material: STONE}]\n", "not a valid item material");
        assertBad("kits:\n  test:\n    name: T\n    icon: {material: NOT_A_THING}\n"
                + "    items: [{material: STONE}]\n", "not a valid item material");
        assertBad("kits:\n  test:\n    name: T\n    icon: {material: STONE, name: 5}\n"
                + "    items: [{material: STONE}]\n", "icon name must be text");
        assertBad("kits:\n  test:\n    name: T\n    icon: {material: STONE, lore: nope}\n"
                + "    items: [{material: STONE}]\n", "icon lore must be a list");
        assertBad("kits:\n  test:\n    name: T\n    icon: {material: STONE, lore: [5]}\n"
                + "    items: [{material: STONE}]\n", "icon lore line 1 must be text");
        assertBad("kits:\n  test:\n    name: T\n    icon: STONE\n",
                "kit 'test' needs an items list");
        assertBad("kits:\n  test:\n    name: T\n    icon: STONE\n    items: []\n",
                "kit 'test' items must not be empty");
        assertBad("kits:\n  test:\n    name: T\n    icon: STONE\n    items: nope\n",
                "kit 'test' items must be a non-empty list");
    }

    @Test
    void kitOptionsAreRangeAndTypeChecked() throws Exception {
        assertBad(kitWith("    cooldown-seconds: -1\n"),
                "cooldown-seconds must be a whole number between 0 and 315360000");
        assertBad(kitWith("    cooldown-seconds: 1.5\n"), "cooldown-seconds must be a whole number");
        assertBad(kitWith("    cooldown-seconds: 315360001\n"), "cooldown-seconds must be a whole number");
        assertBad(kitWith("    cooldown-seconds: \"10\"\n"), "cooldown-seconds must be a whole number");
        assertBad(kitWith("    one-time: \"yes\"\n"), "one-time must be true or false");
        assertBad(kitWith("    one-time: 1\n"), "one-time must be true or false");
        assertBad(kitWith("    permission: 5\n"), "permission must be a permission node or empty");
        assertBad(kitWith("    permission: \"bad perm!\"\n"), "must be a permission node like");
        assertBad(kitWith("    order: 1.5\n"), "order must be a whole number between");
        assertBad(kitWith("    order: \"first\"\n"), "order must be a whole number between");
        assertBad(kitWith("    slot: -1\n"), "slot must be a whole number between 0 and 53");
        assertBad(kitWith("    slot: 54\n"), "slot must be a whole number between 0 and 53");
        assertBad(kitWith("    slot: 1.2\n"), "slot must be a whole number between 0 and 53");
    }

    @Test
    void commandListIsSanitisedAndValidated() throws Exception {
        KitsConfig config = load(kitWith("    commands: [\"/say hello\", \"give <player> stone 1\"]\n"));
        assertEquals(List.of("say hello", "give <player> stone 1"), config.kits().get("test").commands());

        assertBad(kitWith("    commands: \"say hello\"\n"), "commands must be a list of console commands");
        assertBad(kitWith("    commands: [5]\n"), "command 1 must be text");
        assertBad(kitWith("    commands: [\"  \"]\n"), "command 1 must not be blank");
        assertBad(kitWith("    commands: [\"/\"]\n"), "command 1 must not be blank");
    }

    @Test
    void multilineCommandsAreRejected() throws Exception {
        String body = "enabled: true\nkits:\n  test:\n    name: Test\n    icon: STONE\n"
                + "    items: [{material: STONE}]\n    commands:\n      - \"say one\\nstop\"\n";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> load(body));
        assertTrue(error.getMessage().contains("command 1 must be a single line"), error.getMessage());
    }

    @Test
    void itemOptionsAreValidated() throws Exception {
        assertBad(items("      - 5\n"), "item 1 must be a section");
        assertBad(items("      - name: x\n"), "item 1 needs a material");
        assertBad(items("      - {material: AIR}\n"), "not a valid item material");
        assertBad(items("      - {material: STONE, extra: 1}\n"), "unknown option 'extra' in kit 'test' item 1");
        assertBad(items("      - {material: STONE, amount: 0}\n"), "amount must be a whole number between 1 and 64");
        assertBad(items("      - {material: STONE, amount: 65}\n"), "amount must be a whole number between 1 and 64");
        assertBad(items("      - {material: STONE, amount: 1.5}\n"), "amount must be a whole number between 1 and 64");
        assertBad(items("      - {material: STONE, amount: \"2\"}\n"), "amount must be a whole number between 1 and 64");
        assertBad(items("      - {material: STONE, name: 5}\n"), "item 1 name must be text");
        assertBad(items("      - {material: STONE, name: \"\"}\n"), "item 1 name must not be blank");
        assertBad(items("      - {material: STONE, lore: nope}\n"), "item 1 lore must be a list of text lines");
        assertBad(items("      - {material: STONE, lore: [5]}\n"), "item 1 lore line 1 must be text");
        assertBad(items("      - {material: STONE, damage: -1}\n"), "damage must be a whole number between 0 and 1000000");
        assertBad(items("      - {material: STONE, damage: 1000001}\n"), "damage must be a whole number between 0 and 1000000");
        assertBad(items("      - {material: STONE, unbreakable: 'yes'}\n"), "unbreakable must be true or false");
        assertBad(items("      - {material: STONE, custom-model-data: -1}\n"),
                "custom-model-data must be a whole number between 0 and 2147483647");
    }

    @Test
    void enchantmentNamesLevelsAndDuplicatesAreValidated() throws Exception {
        assertBad(items("      - {material: STONE_SWORD, enchantments: nope}\n"),
                "item 1 enchantments must be a section");
        assertBad(items("      - {material: STONE_SWORD, enchantments: [sharpness]}\n"),
                "item 1 enchantments must be a section");
        assertBad(items("      - {material: STONE_SWORD, enchantments: {banana: 1}}\n"),
                "has unknown enchantment 'banana'");
        assertBad(items("      - {material: STONE_SWORD, enchantments: {sharpness: 0}}\n"),
                "enchantments.sharpness must be a whole number between 1 and 255");
        assertBad(items("      - {material: STONE_SWORD, enchantments: {sharpness: 256}}\n"),
                "enchantments.sharpness must be a whole number between 1 and 255");
        assertBad(items("      - {material: STONE_SWORD, enchantments: {sharpness: \"2\"}}\n"),
                "enchantments.sharpness must be a whole number between 1 and 255");
        assertBad(items("""
                      - material: STONE_SWORD
                        enchantments:
                          sharpness: 1
                          "minecraft:sharpness": 2
                """), "lists enchantment 'sharpness' more than once");
    }

    @Test
    void duplicateExplicitSlotsAndTooManyKitsAreRejected() throws Exception {
        assertBad("""
                kits:
                  one: {name: One, icon: STONE, items: [{material: STONE}], slot: 3}
                  two: {name: Two, icon: STONE, items: [{material: STONE}], slot: 3}
                """, "kits 'one' and 'two' share slot 3");

        StringBuilder many = new StringBuilder("kits:\n");
        for (int i = 0; i < KitsConfig.MAX_KITS + 1; i++) {
            many.append("  kit").append(i)
                    .append(": {name: Kit ").append(i).append(", icon: STONE, items: [{material: STONE}]}\n");
        }
        assertBad(many.toString(), "at most 54 kits fit in the chest menu");
    }
}
