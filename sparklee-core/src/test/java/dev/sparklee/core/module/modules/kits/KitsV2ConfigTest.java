package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsV2ConfigTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.v2config");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private KitsConfig load(String yaml) throws Exception {
        Path file = dataFolder.resolve("features").resolve("kits.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, yaml);
        return KitsConfig.loadOrCreate(file);
    }

    private static final String V2_CONFIG = """
            enabled: true
            settings:
              short-commands: false
              first-join-kit: "starter"
              drop-on-full: true
              menus-folder: "custom-menus"
              main-menu: "hub"
            defaults:
              cooldown-seconds: 120
              one-time: true
              permission: "custom.<kit>"
              auto-armor: true
              auto-offhand: true
              drop-on-full: true
              price: 10.5
              requirements:
                - "%player_level% >= 10"
              one-time-requirements:
                - { expression: "%player_name% == Alice", message: "&cOnly Alice" }
              actions:
                claim:
                  - { type: console, command: "say claimed <kit> <player>" }
                  - { type: player, command: "spawn" }
                  - { type: message, text: "&aHi <player>" }
                  - { type: actionbar, text: "&eReady" }
                  - { type: title, title: "&6Title", subtitle: "&7Sub" }
                  - { type: sound, sound: "UI_BUTTON_CLICK", volume: 0.5, pitch: 1.2 }
                error:
                  - { type: sound, sound: "ENTITY_VILLAGER_NO" }
              display:
                default: { material: CHEST, name: "&6<kit>", lore: ["&7Default"], status: "&aReady" }
                cooldown: { material: CLOCK, status: "&cWait" }
            kits:
              full:
                name: "&6Full"
                icon: CHEST
                items:
                  - { material: DIAMOND_SWORD, amount: 1, offhand: false }
                  - { material: SHIELD, amount: 1, offhand: true }
                commands: ["say legacy <player>"]
                cooldown-seconds: 30
                one-time: false
                permission: "custom.full"
                order: 3
                slot: 5
                category: Seasonal
                auto-armor: false
                auto-offhand: false
                drop-on-full: false
                price: 12.5
                requirements:
                  - "%player_level% >= 5"
                  - { type: price, amount: 2.5 }
                one-time-requirements:
                  - { expression: "%player_name% == Alice", message: "Only Alice" }
                actions:
                  claim:
                    - { type: console, command: "say full <player> <kit>" }
                    - { type: player, command: "/fly" }
                    - { type: message, text: "&aFull claimed" }
                    - { type: actionbar, text: "&eFull ready" }
                    - { type: title, title: "&6Full", subtitle: "&7<player>" }
                    - { type: sound, sound: "ENTITY_PLAYER_LEVELUP", volume: 0.7, pitch: 1.4 }
                  error:
                    - { type: console, command: "say denied <player>" }
                    - { type: sound, sound: "BLOCK_NOTE_BLOCK_BASS" }
                display:
                  default: { material: CHEST, name: "&6<kit>", lore: ["&7Line"], status: "&aAvailable" }
                  no-permission: { material: BARRIER, name: "&cLocked", status: "&cNo permission" }
                  cooldown: { material: CLOCK, name: "&e<kit>", lore: ["&7<time>"], status: "&c<time>" }
                  one-time-claimed: { material: HOPPER, name: "&8Claimed", status: "&8Claimed" }
                  one-time-requirements: { material: BARRIER, name: "&cNeeds", status: "&cNeeds" }
              inheriting:
                name: "Inherit"
                icon: DIAMOND
                items: [{ material: APPLE }]
            """;

    @Test
    void parsesV2SettingsDefaultsRequirementsActionsAndDisplays() throws Exception {
        KitsConfig config = load(V2_CONFIG);

        KitsSettings settings = config.settings();
        assertFalse(settings.shortCommands());
        assertEquals("starter", settings.firstJoinKit());
        assertTrue(settings.dropOnFull());
        assertEquals("custom-menus", settings.menusFolder());
        assertEquals("hub", settings.mainMenu());

        KitDefaults defaults = config.defaults();
        assertEquals(120, defaults.cooldownSeconds());
        assertTrue(defaults.oneTime());
        assertEquals("custom.<kit>", defaults.permissionTemplate());
        assertTrue(defaults.autoArmor());
        assertTrue(defaults.autoOffhand());
        assertEquals(Boolean.TRUE, defaults.dropOnFull());
        assertEquals(10.5, defaults.price());
        assertEquals(2, defaults.requirements().size());
        assertFalse(defaults.requirements().get(0).oneTime());
        assertTrue(defaults.requirements().get(1).oneTime());
        assertEquals(6, defaults.claimActions().size());
        assertEquals(1, defaults.errorActions().size());
        assertDefaultDisplay(defaults.displays());
        assertEquals(KitDisplayState.COOLDOWN, defaults.displays().keySet().stream()
                .filter(state -> state == KitDisplayState.COOLDOWN).findFirst().orElseThrow());

        KitDefinition full = config.find("FULL").orElseThrow();
        assertEquals("full", full.id());
        assertEquals("&6Full", full.name());
        assertEquals(30, full.cooldownSeconds());
        assertFalse(full.oneTime());
        assertEquals("custom.full", full.permission());
        assertEquals(3, full.order());
        assertEquals(5, full.slot());
        assertEquals("seasonal", full.category());
        assertFalse(full.autoArmor());
        assertFalse(full.autoOffhand());
        assertEquals(Boolean.FALSE, full.dropOnFull());
        assertFalse(full.effectiveDropOnFull(config.settings().dropOnFull()));
        assertEquals(15.0, full.price(), "price 12.5 plus price requirement 2.5");
        assertEquals(List.of("say legacy <player>"), full.commands());
        assertEquals(1, full.items().get(1).offhand() ? 1 : 0);
        assertTrue(full.items().get(1).offhand());
        assertFalse(full.items().get(0).offhand());

        assertEquals(2, full.requirements().size(), "price requirements become price, not conditions");
        KitRequirement level = full.requirements().get(0);
        assertEquals("%player_level%", level.expression());
        assertEquals(">=", level.operator());
        assertEquals("5", level.expected());
        assertFalse(level.oneTime());
        assertEquals("%player_name%", full.requirements().get(1).expression());
        assertEquals("==", full.requirements().get(1).operator());
        assertEquals("Alice", full.requirements().get(1).expected());
        assertTrue(full.requirements().get(1).oneTime());
        assertEquals("Only Alice", full.requirements().get(1).message());

        assertEquals(6, full.claimActions().size());
        assertEquals(KitAction.Type.CONSOLE, full.claimActions().get(0).type());
        assertEquals("say full <player> <kit>", full.claimActions().get(0).value());
        assertEquals(KitAction.Type.PLAYER, full.claimActions().get(1).type());
        assertEquals("fly", full.claimActions().get(1).value());
        assertEquals(KitAction.Type.MESSAGE, full.claimActions().get(2).type());
        assertEquals(KitAction.Type.ACTIONBAR, full.claimActions().get(3).type());
        KitAction title = full.claimActions().get(4);
        assertEquals(KitAction.Type.TITLE, title.type());
        assertEquals("&6Full", title.value());
        assertEquals("&7<player>", title.subtitle());
        KitAction sound = full.claimActions().get(5);
        assertEquals(KitAction.Type.SOUND, sound.type());
        assertEquals("ENTITY_PLAYER_LEVELUP", sound.value());
        assertEquals(0.7f, sound.volume());
        assertEquals(1.4f, sound.pitch());
        assertEquals(2, full.errorActions().size());

        assertEquals(5, full.displays().size());
        KitDisplay cooldown = full.displayFor(KitDisplayState.COOLDOWN);
        assertEquals(Material.CLOCK, cooldown.material());
        assertEquals("&e<kit>", cooldown.name());
        assertEquals(List.of("&7<time>"), cooldown.lore());
        assertEquals("&c<time>", cooldown.status());
        assertEquals(Material.BARRIER, full.displayFor(KitDisplayState.NO_PERMISSION).material());
        assertEquals(Material.HOPPER, full.displayFor(KitDisplayState.ONE_TIME_CLAIMED).material());
        assertEquals(Material.BARRIER, full.displayFor(KitDisplayState.ONE_TIME_REQUIREMENTS).material());
    }

    @Test
    void kitsMissingOptionalPropertiesInheritTheDefaultsSection() throws Exception {
        KitsConfig config = load(V2_CONFIG);
        KitDefinition kit = config.kits().get("inheriting");
        assertNotNull(kit);
        assertEquals(120, kit.cooldownSeconds());
        assertTrue(kit.oneTime());
        assertEquals("custom.inheriting", kit.permission());
        assertTrue(kit.autoArmor());
        assertTrue(kit.autoOffhand());
        assertEquals(Boolean.TRUE, kit.dropOnFull());
        assertTrue(kit.effectiveDropOnFull(false));
        assertEquals(10.5, kit.price());
        assertEquals(2, kit.requirements().size());
        assertEquals("%player_level%", kit.requirements().get(0).expression());
        assertTrue(kit.requirements().get(1).oneTime());
        assertEquals(6, kit.claimActions().size());
        assertEquals(1, kit.errorActions().size());
        assertDefaultDisplay(kit.displays());
        assertEquals(Material.CLOCK, kit.displayFor(KitDisplayState.COOLDOWN).material(),
                "unconfigured states fall back to the default display");
        assertEquals("default", kit.category());
        assertNull(kit.slot());
        assertEquals(0, kit.order());
    }

    @Test
    void oldV1ConfigWithoutSettingsOrDefaultsKeepsHistoricalValues() throws Exception {
        KitsConfig config = load("""
                enabled: true
                kits:
                  starter:
                    name: "&6Starter"
                    icon: CHEST
                    items:
                      - { material: STONE, amount: 1 }
                """);
        assertEquals(KitsSettings.builtIn(), config.settings());
        assertEquals(KitDefaults.builtIn(), config.defaults());
        KitDefinition starter = config.kits().get("starter");
        assertEquals(0, starter.cooldownSeconds());
        assertFalse(starter.oneTime());
        assertEquals("sparklee.kits.starter", starter.permission());
        assertEquals(0, starter.order());
        assertNull(starter.slot());
        assertEquals("default", starter.category());
        assertFalse(starter.autoArmor());
        assertFalse(starter.autoOffhand());
        assertNull(starter.dropOnFull());
        assertFalse(starter.effectiveDropOnFull(false));
        assertEquals(0d, starter.price());
        assertTrue(starter.requirements().isEmpty());
        assertTrue(starter.claimActions().isEmpty());
        assertTrue(starter.errorActions().isEmpty());
        assertTrue(starter.displays().isEmpty());
        assertTrue(config.firstPricedKit().isEmpty());
    }

    @Test
    void invalidV2ValuesFailConfigLoadingWithClearReasons() throws Exception {
        Files.deleteIfExists(dataFolder.resolve("features").resolve("kits.yml"));
        assertMessage("""
                enabled: true
                settings: { drop-on-full: sometimes }
                kits: {}
                """, "settings drop-on-full");
        Files.deleteIfExists(dataFolder.resolve("features").resolve("kits.yml"));
        assertMessage("""
                enabled: true
                settings: { menus-folder: "../escape" }
                kits: {}
                """, "menus-folder");
        Files.deleteIfExists(dataFolder.resolve("features").resolve("kits.yml"));
        assertMessage("""
                enabled: true
                defaults: { price: -1 }
                kits: {}
                """, "defaults price");
        Files.deleteIfExists(dataFolder.resolve("features").resolve("kits.yml"));
        assertMessage("""
                enabled: true
                kits:
                  bad:
                    name: Bad
                    icon: CHEST
                    items: [{ material: STONE }]
                    requirements: ["player_level >= 10"]
                """, "must look like");
        Files.deleteIfExists(dataFolder.resolve("features").resolve("kits.yml"));
        assertMessage("""
                enabled: true
                kits:
                  bad:
                    name: Bad
                    icon: CHEST
                    items: [{ material: STONE }]
                    actions:
                      claim: [{ type: shout, text: "hi" }]
                """, "unknown action type");
        Files.deleteIfExists(dataFolder.resolve("features").resolve("kits.yml"));
        assertMessage("""
                enabled: true
                kits:
                  bad:
                    name: Bad
                    icon: CHEST
                    items: [{ material: STONE }]
                    display:
                      cooldown: { material: NOT_A_BLOCK, status: "&cWait" }
                """, "not a valid item material");
    }

    @Test
    void firstPricedKitFindsPricedKitsInConfiguredOrder() throws Exception {
        KitsConfig config = load("""
                enabled: true
                kits:
                  free:
                    name: Free
                    icon: CHEST
                    items: [{ material: STONE }]
                  first:
                    name: First
                    icon: CHEST
                    items: [{ material: STONE }]
                    cooldown-seconds: 1
                    price: 5
                  second:
                    name: Second
                    icon: CHEST
                    items: [{ material: STONE }]
                    cooldown-seconds: 2
                    price: 9
                """);
        assertEquals("first", config.firstPricedKit().orElseThrow().id());
        KitsConfig none = load("""
                enabled: true
                kits:
                  free:
                    name: Free
                    icon: CHEST
                    items: [{ material: STONE }]
                """);
        assertTrue(none.firstPricedKit().isEmpty());
    }

    private static void assertDefaultDisplay(Map<KitDisplayState, KitDisplay> displays) {
        KitDisplay display = displays.get(KitDisplayState.DEFAULT);
        assertNotNull(display);
        assertEquals(Material.CHEST, display.material());
        assertEquals("&6<kit>", display.name());
        assertEquals(List.of("&7Default"), display.lore());
        assertEquals("&aReady", display.status());
    }

    private void assertMessage(String yaml, String fragment) throws Exception {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> load(yaml));
        assertTrue(error.getMessage().contains(fragment),
                "expected '" + fragment + "' in: " + error.getMessage());
    }
}
