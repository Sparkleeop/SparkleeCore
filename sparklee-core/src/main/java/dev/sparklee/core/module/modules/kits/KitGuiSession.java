package dev.sparklee.core.module.modules.kits;

import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

/**
 * Rendered, immutable state of one configurable kit menu page. Click routing
 * and fake-player tests operate on this model without needing Bukkit
 * inventories.
 */
public record KitGuiSession(
        String menuId,
        int page,
        int totalPages,
        int size,
        Component title,
        List<Slot> slots,
        List<String> visibleKitIds) {

    public KitGuiSession {
        Objects.requireNonNull(menuId, "menuId");
        Objects.requireNonNull(title, "title");
        slots = slots == null ? List.of() : List.copyOf(slots);
        visibleKitIds = visibleKitIds == null ? List.of() : List.copyOf(visibleKitIds);
    }

    /**
     * One clickable slot in a rendered page.
     *
     * @param slot                    raw inventory slot
     * @param material                icon material
     * @param name                    rendered display name
     * @param lore                    rendered lore lines
     * @param kitId                   kit referenced by this slot, or null for a button/filler
     * @param state                   kit display state, or null for a static button
     * @param cooldownRemainingMillis remaining cooldown for COOLDOWN state
     * @param item                    configured static/kit item, or null for filler
     */
    public record Slot(
            int slot,
            Material material,
            Component name,
            List<Component> lore,
            String kitId,
            KitDisplayState state,
            long cooldownRemainingMillis,
            KitMenuItem item) {

        public Slot {
            Objects.requireNonNull(material, "material");
            Objects.requireNonNull(name, "name");
            lore = lore == null ? List.of() : List.copyOf(lore);
        }

        public boolean isKit() {
            return kitId != null;
        }

        public KitMenuItem.Action action() {
            if (item != null) {
                return item.action();
            }
            return kitId != null ? KitMenuItem.Action.KIT : KitMenuItem.Action.NONE;
        }
    }

    public Slot slotAt(int rawSlot) {
        for (Slot slot : slots) {
            if (slot.slot() == rawSlot) {
                return slot;
            }
        }
        return null;
    }
}
