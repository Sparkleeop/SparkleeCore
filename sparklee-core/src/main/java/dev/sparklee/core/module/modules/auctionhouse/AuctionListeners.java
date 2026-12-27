package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;

/**
 * Bukkit listeners for auction GUI clicks/right-click preview, search input
 * via chat, sign and anvil, and player join delivery.
 *
 * <p>All menu clicks are cancelled, so nothing can be taken out of or moved
 * into an auction menu; only top-inventory clicks are routed to the controller.
 */
public final class AuctionListeners implements Listener {

    private final AuctionService service;
    private final AuctionGuiController gui;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;

    public AuctionListeners(
            AuctionService service,
            AuctionGuiController gui,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger) {
        this.service = Objects.requireNonNull(service, "service");
        this.gui = Objects.requireNonNull(gui, "gui");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof AuctionMenuHolder holder)) {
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
        if (event.isRightClick() && gui.handleRightClick(player, holder.menu(), rawSlot)) {
            return;
        }
        gui.handleClick(player, holder.menu(), rawSlot);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof AuctionMenuHolder) {
            event.setCancelled(true);
        }
    }

    /** Search text typed in chat. Runs async on Paper; the controller hops to the entity thread. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!gui.inputManager().hasPending(player)) {
            return;
        }
        String text = SearchInputManager.plain(event.message());
        if (gui.inputManager().handleChat(player, text)) {
            event.setCancelled(true);
        }
    }

    /** Completed sign search prompt (virtual sign or any sign while a session is pending). */
    @EventHandler(ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        Player player = event.getPlayer();
        if (!gui.inputManager().hasPending(player)) {
            return;
        }
        event.setCancelled(true);
        gui.inputManager().completeSign(player, event.getLines());
    }

    /** Live anvil rename text while a search anvil is open. */
    @EventHandler
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) {
            return;
        }
        if (gui.inputManager().hasPending(player)) {
            gui.inputManager().recordAnvilText(player, event.getView().getRenameText());
        }
    }

    /** Anvil close completes the pending search with the typed text. */
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (gui.inputManager().hasPending(player)) {
            gui.inputManager().handleAnvilClose(player, event.getView());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        gui.inputManager().cancel(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        scheduler.executeForEntity(player, () -> service.claims(player).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: join delivery failed", error);
                        return;
                    }
                    if (result.delivered() > 0 || result.remaining() > 0 || result.payoutsPaid() > 0) {
                        AuctionReplies.sendClaimResult(messages, player, service, result);
                    }
                })));
    }
}
