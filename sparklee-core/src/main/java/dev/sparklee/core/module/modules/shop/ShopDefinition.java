package dev.sparklee.core.module.modules.shop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Material;

/**
 * One loaded shop file from {@code shops/*.yml}.
 */
public record ShopDefinition(
        String id,
        int order,
        String title,
        ShopIcon icon,
        Integer mainSlot,
        int size,
        String permission,
        Set<String> disabledWorlds,
        Set<String> disabledGamemodes,
        MenuLayout layout,
        ShopIcon filler,
        List<ShopItem> items) {

    public ShopDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(icon, "icon");
        if (!ShopConfig.isValidMenuSize(size)) {
            throw new IllegalArgumentException("shop '" + id + "' size must be one of 27, 36, 45 or 54");
        }
        permission = permission == null ? "" : permission.trim();
        disabledWorlds = disabledWorlds == null ? Set.of() : Set.copyOf(disabledWorlds);
        disabledGamemodes = disabledGamemodes == null ? Set.of() : Set.copyOf(disabledGamemodes);
        Objects.requireNonNull(layout, "layout");
        if (layout.size() != size) {
            throw new IllegalArgumentException("shop '" + id + "' layout size " + layout.size()
                    + " does not match menu size " + size);
        }
        items = items == null ? List.of() : List.copyOf(items);
        Map<String, ShopItem> ids = new LinkedHashMap<>();
        for (ShopItem item : items) {
            if (item == null) {
                throw new IllegalArgumentException("shop '" + id + "' has a null item");
            }
            if (ids.put(item.id(), item) != null) {
                throw new IllegalArgumentException("shop '" + id + "' lists item '" + item.id() + "' twice");
            }
        }
    }

    public Optional<ShopItem> findItem(String itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        String wanted = itemId.trim().toLowerCase(Locale.ROOT);
        for (ShopItem item : items) {
            if (item.id().equals(wanted)) {
                return Optional.of(item);
            }
        }
        return Optional.empty();
    }

    /** Number of configured pages; at least one even for an empty shop. */
    public int pages() {
        int max = 1;
        for (ShopItem item : items) {
            max = Math.max(max, item.page());
        }
        return max;
    }

    /** Items on one zero-based page, ordered by slot. */
    public List<ShopItem> itemsOnPage(int requestedPage) {
        int page = Math.max(0, Math.min(requestedPage, pages() - 1));
        List<ShopItem> out = new ArrayList<>();
        for (ShopItem item : items) {
            if (item.page() == page + 1) {
                out.add(item);
            }
        }
        out.sort((a, b) -> Integer.compare(a.slot(), b.slot()));
        return List.copyOf(out);
    }

    public boolean requiresPermission() {
        return !permission.isEmpty();
    }

    /** Required shop material check on a live server (enum-level check for headless tests). */
    public static boolean isAir(Material material) {
        return ShopIcon.isAir(material);
    }
}
