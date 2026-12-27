package dev.sparklee.core.module.modules.kits;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;

/**
 * Bukkit listeners for kit menus, previews, the admin edit GUI, edit chat
 * prompts and the first-join kit. Every menu/preview/edit click is cancelled
 * so nothing can be taken out of or moved into a plugin inventory; only
 * top-inventory clicks are routed to controllers.
 */
public final class KitsListeners implements Listener {

    private final KitsGuiController gui;
    private final KitsEditor editor;
    private final KitsService service;
    private final SparkleeScheduler scheduler;
    private final Logger logger;

    /** Legacy listener used by older tests (single-chest menu only). */
    public KitsListeners(KitsGuiController gui) {
        this(gui, null, null, null, Logger.getLogger("SparkleeCore.kits"));
    }

    public KitsListeners(
            KitsGuiController gui,
            KitsEditor editor,
            KitsService service,
            SparkleeScheduler scheduler,
            Logger logger) {
        this.gui = Objects.requireNonNull(gui, "gui");
        this.editor = editor;
        this.service = service;
        this.scheduler = scheduler;
        this.logger = logger == null ? Logger.getLogger("SparkleeCore.kits") : logger;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        Object holder = top.getHolder();
        if (!(holder instanceof KitMenuHolder
                || holder instanceof KitGuiHolder
                || holder instanceof KitEditHolder
                || holder instanceof KitPreviewHolder)) {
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
        if (holder instanceof KitMenuHolder legacy) {
            gui.handleClick(player, legacy.menu(), rawSlot);
        } else if (holder instanceof KitGuiHolder configured) {
            gui.handleGuiClick(player, configured.session(), rawSlot, event.isShiftClick());
        } else if (holder instanceof KitEditHolder edit && editor != null) {
            editor.handleClick(player, edit.session(), rawSlot);
        }
        // Preview holders are read-only; the click is only cancelled.
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        Object holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof KitMenuHolder
                || holder instanceof KitGuiHolder
                || holder instanceof KitEditHolder
                || holder instanceof KitPreviewHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        if (editor == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!editor.hasPendingPrompt(player)) {
            return;
        }
        event.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        Runnable apply = () -> editor.handleChatInput(player, text);
        if (scheduler != null) {
            if (!scheduler.executeForEntity(player, apply)) {
                logger.warning("kits: could not schedule edit input for " + player.getName());
            }
        } else {
            apply.run();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (service == null) {
            return;
        }
        String kitId = service.config().settings().firstJoinKit();
        if (kitId == null || kitId.isBlank()) {
            return;
        }
        Player player = event.getPlayer();
        if (player.hasPlayedBefore()) {
            return;
        }
        service.deliverFirstJoin(player, kitId).whenComplete((result, error) -> {
            if (error != null) {
                logger.log(Level.WARNING,
                        "kits: first-join kit '" + kitId + "' failed for " + player.getName(), error);
            } else if (result != null && result.outcome() == KitsService.ClaimOutcome.ERROR) {
                logger.warning("kits: first-join kit '" + kitId + "' could not be delivered to "
                        + player.getName());
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (editor != null) {
            editor.clearPending(event.getPlayer());
        }
    }
}
