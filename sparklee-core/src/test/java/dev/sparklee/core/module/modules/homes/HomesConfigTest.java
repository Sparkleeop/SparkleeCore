package dev.sparklee.core.module.modules.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.Material;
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

        HomesConfig config = HomesConfig.loadOrCreate(file);
        assertEquals(3, config.maxHomes());
        assertMockupDefaults(config.menu());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(template), "the core's toggle comment and enabled line stay first");
        assertTrue(after.contains("# Maximum number of homes each player may save."));
        assertTrue(after.contains("max-homes: 3"));
        assertEquals(1, occurrences(after, "max-homes:"));
        assertTrue(after.contains("# Player menu opened by /homes (4 rows x 9 columns, chest style)."));
        assertTrue(after.contains("  # Blue bed + blue dye: the primary home (\"home\", else the first by name)."));
        assertTrue(after.contains("  filler: GRAY_STAINED_GLASS_PANE"));
        assertTrue(after.contains("  new-home: WHITE_BANNER"));
        assertTrue(after.contains("  new-home-indicator: BLUE_DYE"));
        assertTrue(after.contains("  primary-bed: BLUE_BED"));
        assertTrue(after.contains("  primary-dye: BLUE_DYE"));
        assertTrue(after.contains("  bed: WHITE_BED"));
        assertTrue(after.contains("  other-dye: GRAY_DYE"));
        assertTrue(after.contains("  previous-page: ARROW"));
        assertTrue(after.contains("  next-page: ARROW"));
        assertEquals(1, occurrences(after, "\nmenu:"));

        // Loading again sees the keys and does not append a second copy.
        HomesConfig again = HomesConfig.loadOrCreate(file);
        assertEquals(3, again.maxHomes());
        assertMockupDefaults(again.menu());
        assertEquals(after, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void readsCustomValuesWithoutRewritingTheFile() throws Exception {
        Path file = dir.resolve("homes.yml");
        String custom = """
                enabled: true
                # my notes
                max-homes: 5
                menu:
                  title: "&6My Homes"
                  filler: BLACK_STAINED_GLASS_PANE
                  new-home: WHITE_BANNER
                  new-home-indicator: BLUE_DYE
                  primary-bed: BLUE_BED
                  primary-dye: BLUE_DYE
                  bed: LIGHT_GRAY_BED
                  other-dye: LIGHT_GRAY_DYE
                  previous-page: SPECTRAL_ARROW
                  next-page: SPECTRAL_ARROW
                """;
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        HomesConfig config = HomesConfig.loadOrCreate(file);
        assertEquals(5, config.maxHomes());
        assertEquals("&6My Homes", config.menu().title());
        assertEquals(Material.BLACK_STAINED_GLASS_PANE, config.menu().filler());
        assertEquals(Material.LIGHT_GRAY_BED, config.menu().bed());
        assertEquals(Material.LIGHT_GRAY_DYE, config.menu().otherDye());
        assertEquals(Material.SPECTRAL_ARROW, config.menu().previousPage());
        assertEquals(Material.SPECTRAL_ARROW, config.menu().nextPage());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void createsFileWithDefaultsWhenMissing() throws Exception {
        Path file = dir.resolve("nested/homes.yml");
        Files.createDirectories(file.getParent());

        HomesConfig config = HomesConfig.loadOrCreate(file);
        assertEquals(3, config.maxHomes());
        assertMockupDefaults(config.menu());
        String written = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(written.contains("max-homes: 3"));
        assertTrue(written.contains("menu:"));
        assertTrue(written.contains("  title: \"HOMES\""));
        assertTrue(written.contains("  filler: GRAY_STAINED_GLASS_PANE"));
    }

    @Test
    void oldConfigWithOnlyMaxHomesLoadsAndGetsMenuDefaultsAppended() throws Exception {
        Path file = dir.resolve("homes.yml");
        String old = "enabled: true\nmax-homes: 7\n";
        Files.writeString(file, old, StandardCharsets.UTF_8);

        HomesConfig config = HomesConfig.loadOrCreate(file);

        assertEquals(7, config.maxHomes());
        assertMockupDefaults(config.menu());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(old), "existing keys stay untouched");
        assertTrue(after.contains("# Player menu opened by /homes"));
        assertTrue(after.contains("menu:"));
        assertEquals(1, occurrences(after, "max-homes:"));
        assertEquals(1, occurrences(after, "\nmenu:"));
        // Second load leaves the now-complete file alone.
        HomesConfig.loadOrCreate(file);
        assertEquals(after, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void partialMenuSectionKeepsGivenValuesAndDefaultsTheRest() throws Exception {
        Path file = dir.resolve("homes.yml");
        String custom = """
                enabled: true
                max-homes: 2
                menu:
                  title: "&aMy &fHomes"
                  primary-bed: BLUE_BED
                  other-dye: LIGHT_GRAY_DYE
                """;
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        HomesConfig config = HomesConfig.loadOrCreate(file);

        assertEquals(2, config.maxHomes());
        assertEquals("&aMy &fHomes", config.menu().title());
        assertEquals(Material.BLUE_BED, config.menu().primaryBed());
        assertEquals(Material.LIGHT_GRAY_DYE, config.menu().otherDye());
        assertEquals(HomesConfig.MenuConfig.DEFAULT_FILLER, config.menu().filler());
        assertEquals(HomesConfig.MenuConfig.DEFAULT_NEW_HOME, config.menu().newHome());
        assertEquals(HomesConfig.MenuConfig.DEFAULT_NEW_HOME_INDICATOR, config.menu().newHomeIndicator());
        assertEquals(HomesConfig.MenuConfig.DEFAULT_PRIMARY_DYE, config.menu().primaryDye());
        assertEquals(HomesConfig.MenuConfig.DEFAULT_BED, config.menu().bed());
        assertEquals(HomesConfig.MenuConfig.DEFAULT_PREVIOUS_PAGE, config.menu().previousPage());
        assertEquals(HomesConfig.MenuConfig.DEFAULT_NEXT_PAGE, config.menu().nextPage());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8), "partial menu is not rewritten");
    }

    @Test
    void blankMenuSectionUsesDefaultsWithoutAppendingADuplicate() throws Exception {
        Path file = dir.resolve("homes.yml");
        String custom = "enabled: true\nmax-homes: 4\nmenu:\n";
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        HomesConfig config = HomesConfig.loadOrCreate(file);

        assertEquals(4, config.maxHomes());
        assertMockupDefaults(config.menu());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8));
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
            assertEquals(bad, Files.readString(file, StandardCharsets.UTF_8),
                    "an invalid file must not get defaults appended");
        }
    }

    @Test
    void rejectsInvalidMenuValuesWithoutRewritingTheFile() throws Exception {
        Path file = dir.resolve("homes.yml");
        String[][] cases = {
            {"menu:\n  filler: NOT_A_MATERIAL\n", "menu.filler", "NOT_A_MATERIAL", "not a valid item material"},
            {"menu:\n  primary-bed: AIR\n", "menu.primary-bed", "AIR", "not a valid item material"},
            {"menu:\n  bed: STONE_PICKAXE_FAKE\n", "menu.bed", "STONE_PICKAXE_FAKE", "not a valid item material"},
            {"menu:\n  bed: 12\n", "menu.bed", "must be a material name", "must be a material name"},
            {"menu:\n  title: \"\"\n", "menu.title", "must not be blank", "must not be blank"},
            {"menu:\n  title: \"   \"\n", "menu.title", "must not be blank", "must not be blank"},
            {"menu:\n  title: 5\n", "menu.title", "non-blank text", "non-blank text"},
            {"menu: 5\n", "menu must be a section", "menu must be a section", "menu must be a section"},
        };
        for (String[] bad : cases) {
            String yaml = "enabled: true\n" + bad[0];
            Files.writeString(file, yaml, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> HomesConfig.loadOrCreate(file), yaml);
            assertTrue(ex.getMessage().contains("features/homes.yml"), ex.getMessage());
            assertTrue(ex.getMessage().contains(bad[1]), ex.getMessage());
            assertTrue(ex.getMessage().contains(bad[2]), ex.getMessage());
            assertTrue(ex.getMessage().contains(bad[3]), ex.getMessage());
            assertEquals(yaml, Files.readString(file, StandardCharsets.UTF_8),
                    "an invalid menu must not get defaults appended");
        }
    }

    @Test
    void rejectsBrokenYaml() throws Exception {
        Path file = dir.resolve("homes.yml");
        Files.writeString(file, "enabled: [broken\n", StandardCharsets.UTF_8);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> HomesConfig.loadOrCreate(file));
        assertTrue(ex.getMessage().contains("not valid YAML"), ex.getMessage());
    }

    private static void assertMockupDefaults(HomesConfig.MenuConfig menu) {
        assertEquals("HOMES", menu.title());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, menu.filler());
        assertEquals(Material.WHITE_BANNER, menu.newHome());
        assertEquals(Material.BLUE_DYE, menu.newHomeIndicator());
        assertEquals(Material.BLUE_BED, menu.primaryBed());
        assertEquals(Material.BLUE_DYE, menu.primaryDye());
        assertEquals(Material.WHITE_BED, menu.bed());
        assertEquals(Material.GRAY_DYE, menu.otherDye());
        assertEquals(Material.ARROW, menu.previousPage());
        assertEquals(Material.ARROW, menu.nextPage());
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }
}
