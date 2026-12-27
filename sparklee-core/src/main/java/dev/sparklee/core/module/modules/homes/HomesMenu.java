package dev.sparklee.core.module.modules.homes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable chest menu state for one viewer, modelled on the HOMES mockup:
 * four rows of nine slots (36). Pure values only, so it can be built on the
 * player's entity thread and handed to the Bukkit view or click routing
 * without touching server state.
 *
 * <p>Layout (0-based columns, slots in brackets):
 * <pre>
 * row 1: filler everywhere                                [0..8]
 * row 2: filler, banner [10], filler, beds [12..16], filler
 * row 3: filler, dye [19], filler, dyes [21..25], filler
 * row 4: filler, with previous/next page arrows [30] [32] when paged
 * </pre>
 *
 * <p>The bed columns are a home slot each, up to {@code max-homes} (five fit
 * on a page). The first home is the primary home: one named {@code home} when
 * present, otherwise the first by name. It gets the blue bed and blue dye;
 * every other saved home and every empty slot gets the pale bed and gray dye.
 * Above five homes the bottom row shows page arrows.
 */
public final class HomesMenu {

    /** What one slot shows and does; the view maps it to the configured icon. */
    public enum Kind {
        FILLER,
        NEW_HOME,
        NEW_HOME_INDICATOR,
        PRIMARY_HOME,
        HOME,
        EMPTY,
        PRIMARY_DYE,
        OTHER_DYE,
        PREVIOUS_PAGE,
        NEXT_PAGE
    }

    /**
     * One slot of the menu.
     *
     * @param kind what the slot shows
     * @param slot chest slot, 0 to 35
     * @param home saved home for {@link Kind#PRIMARY_HOME} and {@link Kind#HOME}, otherwise {@code null}
     */
    public record Entry(Kind kind, int slot, Home home) {

        public Entry {
            Objects.requireNonNull(kind, "kind");
            if (slot < 0 || slot >= SIZE) {
                throw new IllegalArgumentException("slot out of range: " + slot);
            }
            if ((kind == Kind.PRIMARY_HOME || kind == Kind.HOME) && home == null) {
                throw new IllegalArgumentException(kind + " needs a home");
            }
        }
    }

    public static final int ROWS = 4;
    public static final int COLUMNS = 9;
    public static final int SIZE = ROWS * COLUMNS;
    /** Bed columns on one page: mockup columns 5 to 9, chest columns 4 to 8. */
    public static final int VISIBLE_SLOTS = 5;
    public static final int NEW_HOME_SLOT = 10;
    public static final int NEW_HOME_INDICATOR_SLOT = 19;
    public static final int FIRST_BED_SLOT = 12;
    public static final int FIRST_DYE_SLOT = 21;
    public static final int PREVIOUS_PAGE_SLOT = 30;
    public static final int NEXT_PAGE_SLOT = 32;

    private final List<Entry> entries;
    private final Map<Integer, Entry> bySlot;
    private final List<Home> homes;
    private final int page;
    private final int pages;

    private HomesMenu(
            List<Entry> entries, Map<Integer, Entry> bySlot, List<Home> homes, int page, int pages) {
        this.entries = entries;
        this.bySlot = bySlot;
        this.homes = homes;
        this.page = page;
        this.pages = pages;
    }

    /** First page of the menu for {@code config} and the player's homes. */
    public static HomesMenu build(HomesConfig config, List<Home> homes) {
        return build(config, homes, 0);
    }

    /** Menu page {@code requestedPage} (clamped into range) for {@code config} and the player's homes. */
    public static HomesMenu build(HomesConfig config, List<Home> homes, int requestedPage) {
        Objects.requireNonNull(config, "config");
        return build(config.maxHomes(), homes, requestedPage);
    }

    /**
     * Builds a menu for the given home limit and homes. The result is
     * deterministic: the same homes and page always give the same slots.
     */
    public static HomesMenu build(int maxHomes, List<Home> homes, int requestedPage) {
        Objects.requireNonNull(homes, "homes");
        if (maxHomes < 1) {
            throw new IllegalArgumentException("maxHomes must be at least 1, was " + maxHomes);
        }
        List<Home> ordered = primaryFirst(List.copyOf(homes));
        int visible = Math.min(maxHomes, VISIBLE_SLOTS);
        // Every configured slot needs a page, and homes saved before the limit
        // was lowered still stay reachable.
        int capacity = Math.max(maxHomes, ordered.size());
        int pages = Math.max(1, (capacity + visible - 1) / visible);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        int columns = Math.min(visible, capacity - page * visible);

        Kind[] kinds = new Kind[SIZE];
        Home[] slotHomes = new Home[SIZE];
        Arrays.fill(kinds, Kind.FILLER);
        kinds[NEW_HOME_SLOT] = Kind.NEW_HOME;
        kinds[NEW_HOME_INDICATOR_SLOT] = Kind.NEW_HOME_INDICATOR;

        for (int column = 0; column < columns; column++) {
            int index = page * visible + column;
            int bedSlot = FIRST_BED_SLOT + column;
            int dyeSlot = FIRST_DYE_SLOT + column;
            boolean primary = index == 0 && index < ordered.size();
            if (index < ordered.size()) {
                kinds[bedSlot] = primary ? Kind.PRIMARY_HOME : Kind.HOME;
                slotHomes[bedSlot] = ordered.get(index);
            } else {
                kinds[bedSlot] = Kind.EMPTY;
            }
            // Blue dye only under a real primary home; empty slots stay pale/gray.
            kinds[dyeSlot] = primary ? Kind.PRIMARY_DYE : Kind.OTHER_DYE;
        }

        if (pages > 1) {
            if (page > 0) {
                kinds[PREVIOUS_PAGE_SLOT] = Kind.PREVIOUS_PAGE;
            }
            if (page < pages - 1) {
                kinds[NEXT_PAGE_SLOT] = Kind.NEXT_PAGE;
            }
        }

        List<Entry> entries = new ArrayList<>(SIZE);
        Map<Integer, Entry> bySlot = new HashMap<>();
        for (int slot = 0; slot < SIZE; slot++) {
            Entry entry = new Entry(kinds[slot], slot, slotHomes[slot]);
            entries.add(entry);
            bySlot.put(slot, entry);
        }
        return new HomesMenu(List.copyOf(entries), Collections.unmodifiableMap(bySlot),
                ordered, page, pages);
    }

    /**
     * Sorts homes by name and moves the primary home first: the one named
     * {@code home} when present, otherwise the first by name. Homes beyond the
     * limit stay visible so nothing saved is hidden.
     */
    private static List<Home> primaryFirst(List<Home> homes) {
        List<Home> sorted = new ArrayList<>(homes);
        sorted.sort(Comparator.comparing(Home::name));
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i).name().equals(Home.DEFAULT_NAME)) {
                sorted.add(0, sorted.remove(i));
                break;
            }
        }
        return List.copyOf(sorted);
    }

    /** All 36 slots in slot order. */
    public List<Entry> entries() {
        return entries;
    }

    /** Entry displayed in {@code slot}, or {@code null} when the slot is outside the menu. */
    public Entry entryAt(int slot) {
        return bySlot.get(slot);
    }

    /** Homes in display order (primary first, then by name); never stale-checked here. */
    public List<Home> homes() {
        return homes;
    }

    /** Zero-based page currently shown. */
    public int page() {
        return page;
    }

    /** Number of pages needed for the configured slots and all saved homes; at least 1. */
    public int pages() {
        return pages;
    }

    public int size() {
        return SIZE;
    }
}
