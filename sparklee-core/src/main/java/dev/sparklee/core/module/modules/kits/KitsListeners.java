package dev.sparklee.core.module.modules.kits;

import java.util.Objects;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/**
 * Bukkit listeners for kit menu clicks. Every menu click is cancelled so
 * nothing can be taken out of or moved into a kit menu; only top-inventory
 * clicks are routed to the GUI controller.
 */
public final class KitsListeners implements Listener {

    private final KitsGuiController gui;

    public KitsListeners(KitsGuiController gui) {
        this.gui = Objects.requireNonNull(gui, "gui");
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof KitMenuHolder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!top.equals(event.getClickedInventory())) {
            return;
        }
        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= top.getSize()) {
            return;
        }
        gui.handleClick(player, holder.menu(), rawSlot);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof KitMenuHolder) {
            event.setCancelled(true);
        }
    }
}
