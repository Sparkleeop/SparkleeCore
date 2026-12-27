package dev.sparklee.core.module.modules.shop;

import java.util.ArrayList;
import java.util.List;

/**
 * Chest-menu layout grid. Each row is nine characters:
 * {@code F} filler, {@code I} item/shop slot, {@code P} previous page,
 * {@code N} next page, {@code B} back, {@code C} close. Button slots are
 * therefore configured by their position in the grid.
 */
public record MenuLayout(int size, List<String> rows) {

    public static final char FILLER = 'F';
    public static final char ITEM = 'I';
    public static final char PREVIOUS = 'P';
    public static final char NEXT = 'N';
    public static final char BACK = 'B';
    public static final char CLOSE = 'C';

    public MenuLayout {
        if (!ShopConfig.isValidMenuSize(size)) {
            throw new IllegalArgumentException("menu size must be one of 27, 36, 45 or 54, was " + size);
        }
        if (rows == null || rows.size() != size / 9) {
            throw new IllegalArgumentException("layout needs exactly " + (size / 9)
                    + " rows of 9 characters for size " + size);
        }
        List<String> copy = new ArrayList<>(rows.size());
        boolean[] seenButton = new boolean[128];
        for (int row = 0; row < rows.size(); row++) {
            String line = rows.get(row);
            if (line == null || line.length() != 9) {
                throw new IllegalArgumentException("layout row " + (row + 1) + " must be 9 characters");
            }
            for (int column = 0; column < 9; column++) {
                char token = line.charAt(column);
                if (token != FILLER && token != ITEM && token != PREVIOUS && token != NEXT
                        && token != BACK && token != CLOSE) {
                    throw new IllegalArgumentException("layout row " + (row + 1) + " column " + (column + 1)
                            + " has unknown token '" + token + "' (use F, I, P, N, B, C)");
                }
                if (token == PREVIOUS || token == NEXT || token == BACK || token == CLOSE) {
                    if (seenButton[token]) {
                        throw new IllegalArgumentException(
                                "layout has more than one '" + token + "' button slot");
                    }
                    seenButton[token] = true;
                }
            }
            copy.add(line);
        }
        rows = List.copyOf(copy);
    }

    /** Slots carrying {@code token}, in row-major order. */
    public List<Integer> slots(char token) {
        List<Integer> out = new ArrayList<>();
        for (int slot = 0; slot < size; slot++) {
            if (rowAt(slot).charAt(slot % 9) == token) {
                out.add(slot);
            }
        }
        return List.copyOf(out);
    }

    /** First slot carrying {@code token}, or {@code null} when the layout has none. */
    public Integer firstSlot(char token) {
        List<Integer> found = slots(token);
        return found.isEmpty() ? null : found.get(0);
    }

    public boolean has(char token) {
        return firstSlot(token) != null;
    }

    public boolean isItemSlot(int slot) {
        return slot >= 0 && slot < size && rowAt(slot).charAt(slot % 9) == ITEM;
    }

    public boolean isFillerSlot(int slot) {
        return slot >= 0 && slot < size && rowAt(slot).charAt(slot % 9) == FILLER;
    }

    private String rowAt(int slot) {
        return rows.get(slot / 9);
    }

    /** Parses a YAML layout list of exactly {@code size / 9} rows of nine characters. */
    public static MenuLayout parse(Object raw, int size, String where) {
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(where + " must be a list of " + (size / 9) + " rows");
        }
        List<String> rows = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (!(entry instanceof String line)) {
                throw new IllegalArgumentException(where + " rows must be text");
            }
            rows.add(line);
        }
        try {
            return new MenuLayout(size, rows);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(where + ": " + ex.getMessage(), ex);
        }
    }

    /**
     * Default centered layout for the given size: filler border, item rows in
     * the middle and previous/back/next/close buttons in the bottom row.
     */
    public static MenuLayout defaultShop(int size) {
        if (!ShopConfig.isValidMenuSize(size)) {
            throw new IllegalArgumentException("menu size must be one of 27, 36, 45 or 54, was " + size);
        }
        List<String> rows = new ArrayList<>();
        rows.add("FFFFFFFFF");
        for (int row = 1; row < size / 9 - 1; row++) {
            rows.add("FIIIIIIIF");
        }
        rows.add("FFPBFFNFC");
        return new MenuLayout(size, rows);
    }
}
