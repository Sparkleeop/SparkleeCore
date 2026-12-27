package dev.sparklee.core.module.modules.rtp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RtpConfigTest {

    @TempDir
    Path dir;

    private Path file() {
        return dir.resolve("features/rtp.yml");
    }

    private static void assertThrowsMentioning(Class<? extends Throwable> type, String fragment, Runnable action) {
        Throwable thrown = assertThrows(type, action::run);
        String message = String.valueOf(thrown.getMessage());
        assertTrue(message.contains(fragment), "expected message to contain '" + fragment + "' but was: " + message);
    }

    @Test
    void missingFileCreatesCommentedDefaults() throws Exception {
        Path file = file();
        RtpConfig config = RtpConfig.loadOrCreate(file);

        assertTrue(Files.exists(file));
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("# SparkleeCore RTP settings."), "header comment");
        assertTrue(text.contains("# Cooldown used by destinations whose cooldown-seconds is -1."));
        assertTrue(text.contains("# Destinations shown in /rtp."));
        assertTrue(text.contains("# Sound enum names; unknown names are silent"));
        assertTrue(text.contains("enabled: true"));

        RtpConfig.Settings s = config.settings();
        assertEquals(300, s.defaultCooldownSeconds());
        assertEquals(5, s.warmupSeconds());
        assertTrue(s.cancelOnMove());
        assertTrue(s.cancelOnDamage());
        assertEquals(0.5d, s.moveTolerance());
        assertEquals(64, s.searchAttempts());
        assertEquals(100, s.defaultMinRadius());
        assertEquals(1500, s.defaultMaxRadius());
        assertEquals(-64, s.minY());
        assertEquals(320, s.maxY());
        assertEquals(127, s.netherMaxY());
        assertEquals(List.of(), s.blockedWorlds());
        assertEquals(RtpConfig.DEFAULT_UNSAFE_MATERIALS.size(), s.unsafeMaterials().size());
        for (String name : RtpConfig.DEFAULT_UNSAFE_MATERIALS) {
            Material material = Material.matchMaterial(name);
            assertNotNull(material, name);
            assertTrue(s.unsafeMaterials().contains(material), "default unsafe list contains " + name);
        }
        for (String leaf : List.of("OAK_LEAVES", "PALE_OAK_LEAVES", "CHERRY_LEAVES")) {
            assertTrue(s.unsafeMaterials().contains(Material.matchMaterial(leaf)), leaf);
        }
        for (String biome : List.of("minecraft:ocean", "minecraft:deep_ocean", "minecraft:warm_ocean",
                "minecraft:frozen_ocean")) {
            assertTrue(s.blacklistedBiomes().contains(biome), biome);
        }
        assertEquals(9, s.blacklistedBiomes().size());
        assertEquals("BLOCK_NOTE_BLOCK_HAT", s.sounds().tick());
        assertEquals("ENTITY_VILLAGER_NO", s.sounds().cancel());
        assertEquals("ENTITY_ENDEREYE_LAUNCH", s.sounds().teleport());
        assertEquals("BLOCK_NOTE_BLOCK_BASS", s.sounds().error());
        assertEquals("UI_BUTTON_CLICK", s.sounds().click());
        assertTrue(s.warmupActionBar().contains("<seconds>"));

        assertEquals("&bRandom Teleport", config.menu().title());
        assertEquals(27, config.menu().size());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, config.menu().filler().material());

        RtpConfig.AdminConfig admin = config.admin();
        assertEquals("&bRTP settings", admin.title());
        assertEquals(27, admin.size());
        assertEquals(27, admin.editSize());
        assertEquals(10, admin.toggle().slot());
        assertEquals(Material.LIME_DYE, admin.toggle().material());
        assertEquals(Material.GRAY_DYE, admin.toggle().disabledMaterial());
        assertEquals(11, admin.minRadius().slot());
        assertEquals(100, admin.minRadius().step());
        assertEquals(12, admin.maxRadius().slot());
        assertEquals(100, admin.maxRadius().step());
        assertEquals(13, admin.cooldown().slot());
        assertEquals(30, admin.cooldown().step());
        assertEquals(22, admin.back().slot());
        assertEquals(Material.ARROW, admin.back().material());

        List<String> ids = List.copyOf(config.destinations().keySet());
        assertEquals(List.of("overworld", "nether", "end"), ids);
        Destination overworld = config.destinations().get("overworld");
        assertEquals("Overworld", overworld.displayName());
        assertEquals("world", overworld.world());
        assertTrue(overworld.enabled());
        assertEquals(11, overworld.slot());
        assertEquals("", overworld.permission());
        assertEquals(100, overworld.minRadius());
        assertEquals(1500, overworld.maxRadius());
        assertNull(overworld.centerX());
        assertNull(overworld.centerZ());
        assertFalse(overworld.hasCustomCenter());
        assertEquals(-1, overworld.cooldownSeconds());
        assertEquals(300, overworld.effectiveCooldownSeconds(s));
        assertEquals(-1, overworld.warmupSeconds());
        assertEquals(5, overworld.effectiveWarmupSeconds(s));
        assertEquals(0d, overworld.cost());
        assertEquals(Material.GRASS_BLOCK, overworld.icon().material());
        assertEquals("&a<destination>", overworld.icon().name());
        assertEquals(4, overworld.icon().lore().size());

        Destination nether = config.destinations().get("nether");
        assertEquals("Nether", nether.displayName());
        assertEquals("world_nether", nether.world());
        assertEquals(13, nether.slot());
        assertEquals(100, nether.minRadius());
        assertEquals(1000, nether.maxRadius());
        assertEquals(Material.NETHERRACK, nether.icon().material());

        Destination end = config.destinations().get("end");
        assertEquals("End", end.displayName());
        assertEquals("world_the_end", end.world());
        assertEquals(15, end.slot());
        assertEquals(200, end.minRadius());
        assertEquals(1000, end.maxRadius());
        assertEquals(Material.END_STONE, end.icon().material());

        assertEquals(RtpConfig.defaults(), config);
    }

    @Test
    void fileHoldingOnlyCoreToggleIsReplacedWithFullTemplate() throws Exception {
        Path file = file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, "enabled: true\n", StandardCharsets.UTF_8);
        RtpConfig config = RtpConfig.loadOrCreate(file);
        assertEquals(3, config.destinations().size());
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.contains("destinations:"));
        assertTrue(text.contains("  blocked-worlds: []"));
        assertTrue(text.startsWith("# SparkleeCore RTP settings."), "header comment");
        assertTrue(text.contains("\nenabled: true\n"), text);

        Files.writeString(file, "enabled: false\n", StandardCharsets.UTF_8);
        RtpConfig disabled = RtpConfig.loadOrCreate(file);
        assertEquals(3, disabled.destinations().size(), "disabled toggle still gets the full template");
        String disabledText = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(disabledText.startsWith("# SparkleeCore RTP settings."), disabledText);
        assertTrue(disabledText.contains("\nenabled: false\n"), disabledText);
        assertTrue(disabledText.contains("destinations:"));
    }

    @Test
    void oldConfigKeepsValuesAndGetsMissingSectionsAppendedOnce() throws Exception {
        Path file = file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                enabled: true
                settings:
                  default-cooldown-seconds: 42
                  warmup-seconds: 0
                destinations:
                  spawn:
                    display-name: "&aSpawn"
                    world: world
                    min-radius: 10
                    max-radius: 20
                """, StandardCharsets.UTF_8);
        RtpConfig config = RtpConfig.loadOrCreate(file);
        assertEquals(42, config.settings().defaultCooldownSeconds());
        assertEquals(0, config.settings().warmupSeconds());
        assertEquals(64, config.settings().searchAttempts(), "unset settings take defaults");
        assertEquals(Set.of("spawn"), config.destinations().keySet());
        Destination spawn = config.destinations().get("spawn");
        assertEquals("&aSpawn", spawn.displayName());
        assertEquals("world", spawn.world());
        assertEquals(10, spawn.minRadius());
        assertEquals(20, spawn.maxRadius());
        assertEquals(10, spawn.slot(), "missing slot is auto-assigned inside the menu");
        assertTrue(spawn.enabled());
        assertEquals(-1, spawn.cooldownSeconds());
        assertEquals(42, spawn.effectiveCooldownSeconds(config.settings()));
        assertEquals(0, spawn.effectiveWarmupSeconds(config.settings()));
        assertEquals(Material.PAPER, spawn.icon().material());
        assertEquals(config.menu().filler().material(), Material.GRAY_STAINED_GLASS_PANE);

        String appended = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(appended.contains("# settings defaults:"), "existing settings section is not duplicated");
        assertTrue(appended.contains("# menu defaults:"));
        assertTrue(appended.contains("# admin-menu defaults:"));
        assertEquals(1, occurrences(appended, "default-cooldown-seconds:"));
        assertEquals(0, occurrences(appended, "spawn:\n          display-name"), "existing destination untouched");
        assertTrue(appended.contains("    max-radius: 20"));

        RtpConfig again = RtpConfig.loadOrCreate(file);
        assertEquals(config, again);
        assertEquals(0, occurrences(Files.readString(file, StandardCharsets.UTF_8), "# settings defaults:"));
        assertEquals(1, occurrences(Files.readString(file, StandardCharsets.UTF_8), "# menu defaults:"));
        assertEquals(1, occurrences(Files.readString(file, StandardCharsets.UTF_8), "# admin-menu defaults:"));
    }

    @Test
    void oldConfigWithOnlyDestinationsGetsSettingsButKeepsDestination() throws Exception {
        Path file = file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                enabled: true
                destinations:
                  lobby:
                    world: custom_world
                    enabled: false
                    slot: 12
                    cooldown-seconds: 0
                    warmup-seconds: 0
                """, StandardCharsets.UTF_8);
        RtpConfig config = RtpConfig.loadOrCreate(file);
        assertEquals(300, config.settings().defaultCooldownSeconds());
        assertEquals(Set.of("lobby"), config.destinations().keySet());
        Destination lobby = config.destinations().get("lobby");
        assertEquals("custom_world", lobby.world());
        assertFalse(lobby.enabled());
        assertEquals(12, lobby.slot());
        assertEquals(0, lobby.effectiveCooldownSeconds(config.settings()));
        assertEquals(0, lobby.effectiveWarmupSeconds(config.settings()));
        assertTrue(Files.readString(file, StandardCharsets.UTF_8).contains("# settings defaults:"));
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    @Test
    void invalidYamlThrowsWithoutTouchingFile() throws Exception {
        Path file = file();
        Files.createDirectories(file.getParent());
        String broken = "enabled: true\nsettings: [broken\n";
        Files.writeString(file, broken, StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> RtpConfig.loadOrCreate(file));
        assertEquals(broken, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void invalidValuesThrowWithoutModifyingFile() throws Exception {
        List<String> badConfigs = List.of(
                "settings:\n  default-cooldown-seconds: -1\n",
                "settings:\n  default-cooldown-seconds: 2592001\n",
                "settings:\n  warmup-seconds: -1\n",
                "settings:\n  warmup-seconds: 301\n",
                "settings:\n  move-tolerance: -0.1\n",
                "settings:\n  search-attempts: 0\n",
                "settings:\n  search-attempts: 501\n",
                "settings:\n  default-min-radius: 2000\n  default-max-radius: 1500\n",
                "settings:\n  min-y: 100\n  max-y: 64\n",
                "settings:\n  unsafe-materials: [NOT_A_BLOCK]\n",
                "settings:\n  unsafe-materials: STONE\n",
                "settings:\n  blacklisted-biomes: [\"bad biome!\"]\n",
                "settings:\n  sounds:\n    tick: \"not a sound!\"\n",
                "settings:\n  warmup-action-bar: 12\n",
                "menu:\n  size: 28\n",
                "menu:\n  title: \"  \"\n",
                "menu:\n  filler:\n    material: NOT_A_MATERIAL\n",
                "admin-menu:\n  edit-size: 12\n",
                "admin-menu:\n  toggle:\n    slot: 11\n",
                "admin-menu:\n  cooldown:\n    step: 0\n",
                "destinations: {}\n",
                "destinations:\n  \"bad id\":\n    world: world\n",
                "destinations:\n  overworld:\n    display-name: Overworld\n",
                "destinations:\n  overworld:\n    world: \"  \"\n",
                "destinations:\n  overworld:\n    world: world\n    cost: -5\n",
                "destinations:\n  overworld:\n    world: world\n    min-radius: 500\n    max-radius: 100\n",
                "destinations:\n  overworld:\n    world: world\n    cooldown-seconds: -2\n",
                "destinations:\n  overworld:\n    world: world\n    warmup-seconds: 301\n",
                "destinations:\n  overworld:\n    world: world\n    center-x: 10\n",
                "destinations:\n  overworld:\n    world: world\n    permission: vip\n",
                "destinations:\n  overworld:\n    world: world\n    slot: 30\n",
                "destinations:\n  overworld:\n    world: world\n    icon:\n      material: NOT_A_BLOCK\n",
                "destinations:\n  a:\n    world: world\n    slot: 11\n  b:\n    world: world\n    slot: 11\n");
        for (String body : badConfigs) {
            Path file = dir.resolve("bad-" + Math.abs(body.hashCode()) + ".yml");
            String original = "# keep me\nenabled: true\n" + body;
            Files.writeString(file, original, StandardCharsets.UTF_8);
            assertThrows(IllegalArgumentException.class, () -> RtpConfig.loadOrCreate(file), body);
            assertEquals(original, Files.readString(file, StandardCharsets.UTF_8), "file untouched for: " + body);
        }
    }

    @Test
    void customDestinationFieldsParseAndNormalize() throws Exception {
        Path file = file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                enabled: true
                settings:
                  blocked-worlds:
                    - World_Nether
                  blacklisted-biomes:
                    - ocean
                    - mypack:volcano
                destinations:
                  arena:
                    display-name: "&6Arena"
                    world: custom_world
                    enabled: false
                    slot: 0
                    permission: sparklee.rtp.arena
                    min-radius: 5
                    max-radius: 50
                    center-x: 12.5
                    center-z: -30
                    cooldown-seconds: 0
                    warmup-seconds: 0
                    cost: 12.5
                    icon:
                      material: DIAMOND
                      name: "&b<destination>"
                      lore: ["line one", "line two"]
                """, StandardCharsets.UTF_8);
        RtpConfig config = RtpConfig.loadOrCreate(file);
        assertEquals(List.of("world_nether"), config.settings().blockedWorlds());
        assertTrue(config.settings().blacklistedBiomes().contains("minecraft:ocean"));
        assertTrue(config.settings().blacklistedBiomes().contains("mypack:volcano"));
        assertTrue(RtpConfig.isBlockedWorld(config, "WORLD_NETHER"));
        assertTrue(RtpConfig.isBlockedWorld(config, "world_nether"));
        assertFalse(RtpConfig.isBlockedWorld(config, "world"));
        assertFalse(RtpConfig.isBlockedWorld(config, null));

        Destination arena = config.destinations().get("arena");
        assertNotNull(arena);
        assertEquals("&6Arena", arena.displayName());
        assertEquals("custom_world", arena.world());
        assertFalse(arena.enabled());
        assertEquals(0, arena.slot());
        assertEquals("sparklee.rtp.arena", arena.permission());
        assertEquals(5, arena.minRadius());
        assertEquals(50, arena.maxRadius());
        assertEquals(12.5, arena.centerX());
        assertEquals(-30.0, arena.centerZ());
        assertTrue(arena.hasCustomCenter());
        assertEquals(0, arena.cooldownSeconds());
        assertEquals(0, arena.effectiveCooldownSeconds(config.settings()));
        assertEquals(0, arena.warmupSeconds());
        assertEquals(0, arena.effectiveWarmupSeconds(config.settings()));
        assertEquals(12.5, arena.cost());
        assertEquals(Material.DIAMOND, arena.icon().material());
        assertEquals("&b<destination>", arena.icon().name());
        assertEquals(List.of("line one", "line two"), arena.icon().lore());
    }

    @Test
    void destinationCopyHelpersChangeOnlyRequestedField() throws Exception {
        RtpConfig config = RtpConfig.defaults();
        Destination original = config.destinations().get("overworld");
        Destination disabled = original.withEnabled(false);
        assertFalse(disabled.enabled());
        assertEquals(original.withEnabled(true), original);
        assertEquals(original.displayName(), disabled.displayName());
        assertEquals(original.icon(), disabled.icon());

        Destination min = original.withMinRadius(25);
        assertEquals(25, min.minRadius());
        assertEquals(original.maxRadius(), min.maxRadius());
        assertEquals(original.slot(), min.slot());

        Destination max = original.withMaxRadius(250);
        assertEquals(250, max.maxRadius());
        assertEquals(original.minRadius(), max.minRadius());

        Destination cooldown = original.withCooldownSeconds(90);
        assertEquals(90, cooldown.cooldownSeconds());
        assertEquals(90, cooldown.effectiveCooldownSeconds(config.settings()));
        assertEquals(original.warmupSeconds(), cooldown.warmupSeconds());
    }

    @Test
    void absentValuesFallBackToDefaults() throws Exception {
        Path file = file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                enabled: true
                destinations:
                  only:
                    world: world
                """, StandardCharsets.UTF_8);
        RtpConfig config = RtpConfig.loadOrCreate(file);
        assertEquals("Only", config.destinations().get("only").displayName());
        assertEquals(64, config.settings().searchAttempts());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, config.admin().editFiller().material());
    }

    @Test
    void blankSoundEntryMeansSilent() throws Exception {
        Path file = file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                enabled: true
                settings:
                  sounds:
                    tick: ""
                    cancel: "  "
                    teleport: ENTITY_ENDERMAN_TELEPORT
                destinations:
                  only:
                    world: world
                """, StandardCharsets.UTF_8);
        RtpConfig config = RtpConfig.loadOrCreate(file);
        assertNull(config.settings().sounds().tick());
        assertNull(config.settings().sounds().cancel());
        assertEquals("ENTITY_ENDERMAN_TELEPORT", config.settings().sounds().teleport());
        assertEquals("BLOCK_NOTE_BLOCK_BASS", config.settings().sounds().error(), "unset sound keeps default");
    }

    @Test
    void writeDestinationUpdatesFilePreservesCommentsAndOtherDestinations() throws Exception {
        Path file = file();
        RtpConfig before = RtpConfig.loadOrCreate(file);
        Destination overworld = before.destinations().get("overworld");
        Destination updated = overworld.withEnabled(false).withMinRadius(40).withMaxRadius(900).withCooldownSeconds(75);
        RtpConfig.writeDestination(file, updated);

        String saved = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(saved.contains("# SparkleeCore RTP settings."), "file header comment preserved");
        assertTrue(saved.contains("# Cooldown used by destinations whose cooldown-seconds is -1."),
                "settings comments preserved");
        assertTrue(saved.contains("# Destinations shown in /rtp."), "destination section comment preserved");
        assertTrue(saved.contains("# -1 uses settings.default-cooldown-seconds"), "per-destination comments preserved");
        assertTrue(saved.contains("nether:"));
        assertTrue(saved.contains("world_nether"));

        RtpConfig after = RtpConfig.loadOrCreate(file);
        Destination fresh = after.destinations().get("overworld");
        assertFalse(fresh.enabled());
        assertEquals(40, fresh.minRadius());
        assertEquals(900, fresh.maxRadius());
        assertEquals(75, fresh.cooldownSeconds());
        assertEquals(overworld.displayName(), fresh.displayName());
        assertEquals(overworld.world(), fresh.world());
        assertEquals(overworld.icon(), fresh.icon());
        assertEquals(before.destinations().get("nether"), after.destinations().get("nether"));
        assertEquals(before.destinations().get("end"), after.destinations().get("end"));
        assertEquals(before.settings(), after.settings());
    }

    @Test
    void writeDestinationRejectsUnknownOrMissingDestination() throws Exception {
        Path file = file();
        RtpConfig config = RtpConfig.loadOrCreate(file);
        String original = Files.readString(file, StandardCharsets.UTF_8);
        Destination ghost = config.destinations().get("overworld").withMinRadius(101);
        Destination unknown = new Destination("ghost", "Ghost", "world", true, 1, "", 10, 20,
                null, null, -1, -1, 0d, ghost.icon());
        assertThrows(IllegalArgumentException.class, () -> RtpConfig.writeDestination(file, unknown));
        assertEquals(original, Files.readString(file, StandardCharsets.UTF_8));
        assertThrows(java.io.IOException.class, () -> RtpConfig.writeDestination(dir.resolve("missing.yml"), ghost));
    }

    @Test
    void timeAndMoneyFormatting() {
        assertEquals("0s", RtpTime.format(0));
        assertEquals("0s", RtpTime.format(-500));
        assertEquals("1s", RtpTime.format(1));
        assertEquals("1s", RtpTime.format(500));
        assertEquals("1s", RtpTime.format(1000));
        assertEquals("59s", RtpTime.format(59_000));
        assertEquals("1m", RtpTime.format(60_000));
        assertEquals("1m 1s", RtpTime.format(61_000));
        assertEquals("4m 12s", RtpTime.formatSeconds(252));
        assertEquals("1h", RtpTime.format(3_600_000));
        assertEquals("1h 1m", RtpTime.format(3_660_000));
        assertEquals("2h 5m", RtpTime.formatSeconds(7500));
        assertEquals("1d", RtpTime.format(86_400_000));
        assertEquals("1d 1h", RtpTime.format(90_000_000));
        assertEquals("12.50", RtpTime.plainMoney(12.5));
        assertEquals("0.00", RtpTime.plainMoney(0));
    }
}
