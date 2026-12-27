package dev.sparklee.core.module.modules.kits;

import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

/** Rendered edit GUI state for one kit. */
public record KitEditSession(String kitId, Component title, int size, List<Slot> slots) {

    public KitEditSession {
        Objects.requireNonNull(kitId, "kitId");
        Objects.requireNonNull(title, "title");
        slots = slots == null ? List.of() : List.copyOf(slots);
    }

    /**
     * One editable property button.
     *
     * @param slot     inventory slot
     * @param material icon material
     * @param name     button title
     * @param lore     button lore
     * @param property property key handled on click, or {@code null} for decoration
     * @param label    current value shown in the GUI/messages
     */
    public record Slot(
            int slot,
            Material material,
            Component name,
            List<Component> lore,
            String property,
            String label) {

        public Slot {
            Objects.requireNonNull(material, "material");
            Objects.requireNonNull(name, "name");
            lore = lore == null ? List.of() : List.copyOf(lore);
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
