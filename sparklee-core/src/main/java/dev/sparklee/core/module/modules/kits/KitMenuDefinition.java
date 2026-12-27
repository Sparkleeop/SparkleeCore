package dev.sparklee.core.module.modules.kits;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * One configurable menu loaded from {@code kits/<id>.yml}.
 *
 * @param id           menu id
 * @param title        title template (MiniMessage/legacy/hex/PAPI)
 * @param size         chest size: multiple of 9 between 9 and 54
 * @param filler       optional filler item for empty slots
 * @param contentSlots slots assigned paginated kit entries
 * @param category     kit category filter, or blank/empty for all kits
 * @param items        static buttons or explicit kit entries
 */
public record KitMenuDefinition(
        String id,
        String title,
        int size,
        KitDisplay filler,
        List<Integer> contentSlots,
        String category,
        List<KitMenuItem> items) {

    public KitMenuDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        if (size < 9 || size > 54 || size % 9 != 0) {
            throw new IllegalArgumentException("menu '" + id + "' size must be 9, 18, 27, 36, 45 or 54");
        }
        if (title.isBlank()) {
            throw new IllegalArgumentException("menu '" + id + "' title must not be blank");
        }
        contentSlots = contentSlots == null ? List.of() : List.copyOf(contentSlots);
        for (int slot : contentSlots) {
            if (slot < 0 || slot >= size) {
                throw new IllegalArgumentException(
                        "menu '" + id + "' content slot " + slot + " must be between 0 and " + (size - 1));
            }
        }
        if (contentSlots.stream().distinct().count() != contentSlots.size()) {
            throw new IllegalArgumentException("menu '" + id + "' lists a content slot more than once");
        }
        category = category == null ? "" : category.trim().toLowerCase(Locale.ROOT);
        items = items == null ? List.of() : List.copyOf(items);
        long staticSlots = items.stream().filter(item -> !item.isKitItem() && item.slot() != null)
                .map(KitMenuItem::slot).distinct().count();
        long staticCount = items.stream().filter(item -> !item.isKitItem() && item.slot() != null).count();
        if (staticSlots != staticCount) {
            throw new IllegalArgumentException("menu '" + id + "' lists two static items in the same slot");
        }
        for (KitMenuItem item : items) {
            if (item.slot() != null && (item.slot() < 0 || item.slot() >= size)) {
                throw new IllegalArgumentException(
                        "menu '" + id + "' item slot " + item.slot() + " must be between 0 and " + (size - 1));
            }
        }
    }

    /** Kits selected by this menu's category, in configured order. */
    public List<KitDefinition> kitsFor(KitsConfig config) {
        Objects.requireNonNull(config, "config");
        if (category.isEmpty() || category.equals("all") || category.equals("*")) {
            return config.ordered();
        }
        return config.ordered().stream()
                .filter(kit -> kit.category().equalsIgnoreCase(category))
                .toList();
    }
}
