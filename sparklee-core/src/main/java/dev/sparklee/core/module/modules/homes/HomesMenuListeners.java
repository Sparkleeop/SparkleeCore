package dev.sparklee.core.module.modules.homes;

import java.util.Objects;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/**
 * Bukkit listeners for the homes menu. Only top-inventory clicks on an
 * inventory carrying {@link HomesMenuHolder} are routed; every click inside a
 * homes menu is cancelled so nothing can be taken or moved, and clicks,
 * drags and closes in any other inventory are left alone.
 */
public final class HomesMenuListeners implements Listener {

    private final HomesMenuController controller;

    public HomesMenuListeners(HomesMenuController controller) {
        this.controller = Objects.requireNonNull(controller, "controller");
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof HomesMenuHolder holder)) {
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
        controller.handleClick(player, holder, rawSlot);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof HomesMenuHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof HomesMenuHolder holder
                && event.getPlayer() instanceof Player player) {
            controller.handleClose(player, holder);
        }
    }
}
