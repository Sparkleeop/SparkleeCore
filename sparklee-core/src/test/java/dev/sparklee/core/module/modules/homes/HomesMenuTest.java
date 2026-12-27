package dev.sparklee.core.module.modules.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.module.modules.homes.HomesMenu.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class HomesMenuTest {

    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static Home home(String name) {
        return new Home(OWNER, name, "world", 1, 64, 2, 0, 0);
    }

    private static HomesConfig config(int maxHomes) {
        return new HomesConfig(maxHomes);
    }

    private static void assertKind(HomesMenu menu, int slot, Kind expected) {
        HomesMenu.Entry entry = menu.entryAt(slot);
        assertNotNull(entry, "slot " + slot);
        assertEquals(expected, entry.kind(), "slot " + slot);
        assertEquals(slot, entry.slot());
    }

    @Test
    void mockupsFiveColumnLayoutWithDefaultMaterials() {
        // max-homes 5 shows exactly the mockup: banner at column 2, five beds
        // at columns 5-9, dyes under each icon, filler everywhere else.
        HomesConfig config = config(5);
        HomesMenu menu = HomesMenu.build(config, List.of(home("home")));

        assertEquals(36, menu.size());
        assertEquals(4, HomesMenu.ROWS);
        assertEquals(9, HomesMenu.COLUMNS);
        assertEquals(5, HomesMenu.VISIBLE_SLOTS);
        assertEquals(0, menu.page());
        assertEquals(1, menu.pages());

        // Row 1 and row 4 are all filler; so are columns 1, 3 and 9.
        for (int slot = 0; slot <= 8; slot++) {
            assertKind(menu, slot, Kind.FILLER);
        }
        for (int slot = 27; slot <= 35; slot++) {
            assertKind(menu, slot, Kind.FILLER);
        }
        for (int slot : new int[] {9, 11, 17, 18, 20, 26}) {
            assertKind(menu, slot, Kind.FILLER);
        }

        // Banner at slot 10 (column 2), its dye directly below at slot 19.
        assertKind(menu, 10, Kind.NEW_HOME);
        assertKind(menu, 19, Kind.NEW_HOME_INDICATOR);
        assertNull(menu.entryAt(10).home());

        // Primary bed at slot 12 (column 4), pale beds at 13-16.
        assertKind(menu, 12, Kind.PRIMARY_HOME);
        assertEquals("home", menu.entryAt(12).home().name());
        for (int slot = 13; slot <= 16; slot++) {
            assertKind(menu, slot, Kind.EMPTY);
            assertNull(menu.entryAt(slot).home());
        }

        // Dyes sit directly under each bed: blue under the primary, gray under
        // the pale beds (other saved homes and empty slots).
        assertKind(menu, 21, Kind.PRIMARY_DYE);
        for (int slot = 22; slot <= 25; slot++) {
            assertKind(menu, slot, Kind.OTHER_DYE);
        }

        // State colours map to the configured materials.
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, material(config, menu, 0));
        assertEquals(Material.WHITE_BANNER, material(config, menu, 10));
        assertEquals(Material.BLUE_DYE, material(config, menu, 19));
        assertEquals(Material.BLUE_BED, material(config, menu, 12));
        assertEquals(Material.WHITE_BED, material(config, menu, 13));
        assertEquals(Material.BLUE_DYE, material(config, menu, 21));
        assertEquals(Material.GRAY_DYE, material(config, menu, 22));
        assertEquals(Material.GRAY_DYE, material(config, menu, 25));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, material(config, menu, 26));

        // Every slot has a name key; actionable icons also have lore.
        assertEquals("menu.filler-name", HomesMenuIcons.nameKey(Kind.FILLER));
        assertEquals("menu.new-home-name", HomesMenuIcons.nameKey(Kind.NEW_HOME));
        assertEquals("menu.primary-bed-name", HomesMenuIcons.nameKey(Kind.PRIMARY_HOME));
        assertEquals("menu.bed-name", HomesMenuIcons.nameKey(Kind.HOME));
        assertEquals("menu.empty-name", HomesMenuIcons.nameKey(Kind.EMPTY));
        assertEquals("menu.previous-page-name", HomesMenuIcons.nameKey(Kind.PREVIOUS_PAGE));
        assertEquals("menu.next-page-name", HomesMenuIcons.nameKey(Kind.NEXT_PAGE));
        assertEquals("menu.new-home-lore", HomesMenuIcons.loreKey(Kind.NEW_HOME));
        assertEquals("menu.primary-bed-lore", HomesMenuIcons.loreKey(Kind.PRIMARY_HOME));
        assertEquals("menu.bed-lore", HomesMenuIcons.loreKey(Kind.HOME));
        assertEquals("menu.empty-lore", HomesMenuIcons.loreKey(Kind.EMPTY));
        assertNull(HomesMenuIcons.loreKey(Kind.FILLER));
        assertNull(HomesMenuIcons.loreKey(Kind.NEW_HOME_INDICATOR));
        assertNull(HomesMenuIcons.loreKey(Kind.PRIMARY_DYE));
        assertNull(HomesMenuIcons.loreKey(Kind.OTHER_DYE));
    }

    @Test
    void defaultMaxHomesThreeShowsThreeBedColumnsAndTheRestFiller() {
        HomesConfig config = config(3);
        HomesMenu menu = HomesMenu.build(config, List.of());

        assertEquals(1, menu.pages());
        assertKind(menu, 10, Kind.NEW_HOME);
        assertKind(menu, 19, Kind.NEW_HOME_INDICATOR);
        // With no saved homes every visible slot is empty: pale bed and gray dye.
        for (int slot = 12; slot <= 14; slot++) {
            assertKind(menu, slot, Kind.EMPTY);
            assertNull(menu.entryAt(slot).home());
        }
        // Columns beyond max-homes are plain filler, not fake slots.
        assertKind(menu, 15, Kind.FILLER);
        assertKind(menu, 16, Kind.FILLER);
        assertKind(menu, 24, Kind.FILLER);
        assertKind(menu, 25, Kind.FILLER);
        assertKind(menu, 21, Kind.OTHER_DYE);
        assertKind(menu, 22, Kind.OTHER_DYE);
        assertKind(menu, 23, Kind.OTHER_DYE);
        assertNull(menu.entryAt(99));
        assertNull(menu.entryAt(-1));
    }

    @Test
    void primaryIsHomeWhenPresentOtherwiseFirstByName() {
        HomesConfig config = config(5);

        HomesMenu withHome = HomesMenu.build(config,
                List.of(home("zoo"), home("home"), home("base")));
        assertEquals(Kind.PRIMARY_HOME, withHome.entryAt(12).kind());
        assertEquals("home", withHome.entryAt(12).home().name());
        assertEquals(Kind.HOME, withHome.entryAt(13).kind());
        assertEquals("base", withHome.entryAt(13).home().name());
        assertEquals(Kind.HOME, withHome.entryAt(14).kind());
        assertEquals("zoo", withHome.entryAt(14).home().name());
        assertEquals(Kind.EMPTY, withHome.entryAt(15).kind());
        assertEquals(Kind.EMPTY, withHome.entryAt(16).kind());
        assertEquals(Material.BLUE_BED, material(config, withHome, 12));
        assertEquals(Material.WHITE_BED, material(config, withHome, 13));
        assertEquals(Material.BLUE_DYE, material(config, withHome, 21));
        assertEquals(Material.GRAY_DYE, material(config, withHome, 22));
        assertEquals(Material.GRAY_DYE, material(config, withHome, 23));
        assertEquals(Material.GRAY_DYE, material(config, withHome, 24));
        assertEquals(Material.GRAY_DYE, material(config, withHome, 25));
        assertEquals(List.of("home", "base", "zoo"),
                withHome.homes().stream().map(Home::name).toList());

        HomesMenu withoutHome = HomesMenu.build(config, List.of(home("zoo"), home("base")));
        assertEquals(Kind.PRIMARY_HOME, withoutHome.entryAt(12).kind());
        assertEquals("base", withoutHome.entryAt(12).home().name());
        assertEquals(Kind.HOME, withoutHome.entryAt(13).kind());
        assertEquals("zoo", withoutHome.entryAt(13).home().name());
        assertEquals(Kind.EMPTY, withoutHome.entryAt(14).kind());
        assertEquals(Material.BLUE_DYE, material(config, withoutHome, 21));
        assertEquals(Material.GRAY_DYE, material(config, withoutHome, 22));
    }

    @Test
    void maxHomesAboveFivePaginatesWithArrowRowAndKeepsMockupFillersOtherwise() {
        HomesConfig config = config(7);
        List<Home> homes = List.of(
                home("zoo"), home("base"), home("farm"), home("home"), home("mine"), home("port"));
        HomesMenu first = HomesMenu.build(config, homes);

        assertEquals(7, config.maxHomes());
        assertEquals(2, first.pages());
        assertEquals(0, first.page());
        // Page one shows five beds: primary first, then the four next names.
        assertEquals(List.of("home", "base", "farm", "mine", "port", "zoo"),
                first.homes().stream().map(Home::name).toList());
        assertEquals("home", first.entryAt(12).home().name());
        assertEquals("base", first.entryAt(13).home().name());
        assertEquals("farm", first.entryAt(14).home().name());
        assertEquals("mine", first.entryAt(15).home().name());
        assertEquals("port", first.entryAt(16).home().name());
        assertKind(first, 12, Kind.PRIMARY_HOME);
        assertKind(first, 13, Kind.HOME);
        assertKind(first, 14, Kind.HOME);
        assertKind(first, 15, Kind.HOME);
        assertKind(first, 16, Kind.HOME);
        assertKind(first, 21, Kind.PRIMARY_DYE);
        for (int slot = 22; slot <= 25; slot++) {
            assertKind(first, slot, Kind.OTHER_DYE);
        }
        // No previous arrow on the first page; next arrow in the bottom row.
        assertKind(first, 30, Kind.FILLER);
        assertKind(first, 32, Kind.NEXT_PAGE);
        for (int slot = 27; slot <= 35; slot++) {
            if (slot != 32) {
                assertKind(first, slot, Kind.FILLER);
            }
        }
        assertEquals(Material.ARROW, material(config, first, 32));

        HomesMenu second = HomesMenu.build(config, homes, 1);
        assertEquals(1, second.page());
        assertEquals(2, second.pages());
        // Only slots 6 and 7 exist on page two, so only two bed columns show.
        assertKind(second, 12, Kind.HOME);
        assertEquals("zoo", second.entryAt(12).home().name());
        assertKind(second, 13, Kind.EMPTY);
        for (int slot = 14; slot <= 16; slot++) {
            assertKind(second, slot, Kind.FILLER);
        }
        assertKind(second, 21, Kind.OTHER_DYE);
        assertKind(second, 22, Kind.OTHER_DYE);
        for (int slot = 23; slot <= 25; slot++) {
            assertKind(second, slot, Kind.FILLER);
        }
        assertKind(second, 30, Kind.PREVIOUS_PAGE);
        assertKind(second, 32, Kind.FILLER);
        // Primary (blue) is only ever on the first page.
        assertFalse(second.entries().stream().anyMatch(entry ->
                entry.kind() == Kind.PRIMARY_HOME || entry.kind() == Kind.PRIMARY_DYE));
    }

    @Test
    void emptySlotsOnLaterPagesStillShowPaleBedAndGrayDyeUpToMaxHomes() {
        HomesConfig config = config(7);
        HomesMenu second = HomesMenu.build(config, List.of(home("home")), 1);

        assertEquals(2, second.pages());
        assertEquals(1, second.page());
        assertKind(second, 12, Kind.EMPTY);
        assertKind(second, 13, Kind.EMPTY);
        assertKind(second, 21, Kind.OTHER_DYE);
        assertKind(second, 22, Kind.OTHER_DYE);
        assertKind(second, 14, Kind.FILLER);
        assertKind(second, 23, Kind.FILLER);
        assertKind(second, 30, Kind.PREVIOUS_PAGE);
        assertEquals("home", HomesMenu.build(config, List.of(home("home"))).entryAt(12).home().name());
    }

    @Test
    void pagesClampAndHomesBeyondALoweredLimitStayReachable() {
        int[] maxHomes = {2};
        List<Home> homes = new ArrayList<>(List.of(
                home("home"), home("a"), home("b"), home("c"), home("d")));
        HomesConfig config = new HomesConfig(maxHomes[0]);

        // Five saved homes but max-homes 2: two bed columns per page, three pages.
        HomesMenu clampedLow = HomesMenu.build(config, homes, -5);
        assertEquals(0, clampedLow.page());
        assertEquals(3, clampedLow.pages());
        HomesMenu clampedHigh = HomesMenu.build(config, homes, 99);
        assertEquals(2, clampedHigh.page());
        assertEquals(3, clampedHigh.pages());

        List<String> seen = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            HomesMenu menu = HomesMenu.build(config, homes, page);
            assertEquals(page, menu.page());
            int columns = page < 2 ? 2 : 1; // page three holds only home d
            for (int column = 0; column < columns; column++) {
                HomesMenu.Entry entry = menu.entryAt(12 + column);
                assertTrue(entry.kind() == Kind.PRIMARY_HOME || entry.kind() == Kind.HOME,
                        "slot " + (12 + column) + " on page " + page);
                seen.add(entry.home().name());
            }
            assertKind(menu, 12 + columns, Kind.FILLER);
            assertKind(menu, 21 + columns, Kind.FILLER);
            if (page == 0) {
                assertKind(menu, 12, Kind.PRIMARY_HOME);
                assertKind(menu, 30, Kind.FILLER);
                assertKind(menu, 32, Kind.NEXT_PAGE);
            } else if (page == 1) {
                assertKind(menu, 30, Kind.PREVIOUS_PAGE);
                assertKind(menu, 32, Kind.NEXT_PAGE);
            } else {
                assertKind(menu, 30, Kind.PREVIOUS_PAGE);
                assertKind(menu, 32, Kind.FILLER);
            }
        }
        assertEquals(List.of("home", "a", "b", "c", "d"), seen,
                "every saved home is shown exactly once, the primary first on page one");
    }

    @Test
    void rejectsInvalidArguments() {
        assertThrows(IllegalArgumentException.class, () -> HomesMenu.build(0, List.of(), 0));
        assertThrows(NullPointerException.class, () -> HomesMenu.build(config(3), null));
        assertThrows(NullPointerException.class, () -> HomesMenuIcons.material(null, Kind.FILLER));
    }

    private static Material material(HomesConfig config, HomesMenu menu, int slot) {
        return HomesMenuIcons.material(config, menu.entryAt(slot).kind());
    }
}
