package dev.sparklee.core.module.modules.shop;

import java.util.Objects;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;

/**
 * Routes only marker-holder shop inventories. Every click, drag and double
 * click inside a shop GUI is cancelled first; sell GUI storage slots and
 * bottom-inventory shift-click deposits are handled manually on the entity
 * thread ownership checked by the scheduler rule that events already run on it.
 */
public final class ShopListeners implements Listener {

    private final ShopController controller;

    public ShopListeners(ShopController controller) {
        this.controller = Objects.requireNonNull(controller, "controller");
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof ShopGuiHolder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClick() == org.bukkit.event.inventory.ClickType.DOUBLE_CLICK
                || event.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
            return;
        }
        int rawSlot = event.getRawSlot();
        if (holder.type() == ShopGuiType.SELL) {
            if (rawSlot >= 0 && rawSlot < top.getSize()) {
                controller.handleClick(player, holder, rawSlot, event.getClick(), event.isShiftClick());
                return;
            }
            if (event.isShiftClick() && event.getClickedInventory() != null
                    && event.getClickedInventory() != top) {
                int local = rawSlot - top.getSize();
                if (local >= 0) {
                    controller.depositFromPlayer(player, holder, local, event.getClickedInventory().getItem(local));
                }
            }
            return;
        }
        if (event.getClickedInventory() == null || !event.getClickedInventory().equals(top)) {
            return;
        }
        if (rawSlot < 0 || rawSlot >= top.getSize()) {
            return;
        }
        controller.handleClick(player, holder, rawSlot, event.getClick(), event.isShiftClick());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ShopGuiHolder) {
            event.setCancelled(true);
            // Dragging is never routed; the event remains cancelled even for player-inventory slots.
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ShopGuiHolder holder
                && event.getPlayer() instanceof Player player) {
            controller.handleClose(player, holder);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        controller.handleQuit(event.getPlayer());
    }
}
