package dev.sparklee.core.module.modules.kits;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.entity.Player;

/**
 * Handles chest menu opening and clicks. Click events already run on the
 * player's entity thread; async database results hop back there before any
 * message or inventory open.
 */
public final class KitsGuiController {

    private final KitsService service;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final KitMenuView view;

    public KitsGuiController(
            KitsService service,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger,
            KitMenuView view) {
        this.service = Objects.requireNonNull(service, "service");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.view = Objects.requireNonNull(view, "view");
    }

    /** Loads the player's claim state asynchronously, then opens the kit menu. */
    public void openMenu(Player player) {
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            messages.send(player, "no-permission");
            return;
        }
        service.snapshot(player.getUniqueId()).whenComplete((snapshot, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("load menu", error);
                        messages.send(player, "error");
                        return;
                    }
                    KitMenu menu = KitMenu.build(
                            service.config(), player, snapshot.claims(), snapshot.now());
                    if (menu.entries().isEmpty()) {
                        messages.send(player, "menu.empty");
                        return;
                    }
                    view.open(player, menu);
                }));
    }

    /** Routes a click in a kit menu. Call on the player's entity thread. */
    public void handleClick(Player player, KitMenu menu, int rawSlot) {
        KitMenu.Entry entry = menu.entryAt(rawSlot);
        if (entry == null) {
            return;
        }
        if (!KitsService.hasClaimPermission(player, entry.kit())) {
            messages.send(player, "claim.no-permission", "kit", KitsReplies.plainName(entry.kit().name()));
            return;
        }
        service.claim(player, entry.kit().id()).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("claim", error);
                        messages.send(player, "error");
                        return;
                    }
                    KitsReplies.sendClaim(messages, player, result);
                    if (result.outcome() != KitsService.ClaimOutcome.ERROR) {
                        openMenu(player);
                    }
                }));
    }

    private void log(String action, Throwable error) {
        logger.log(Level.WARNING, "kits: GUI " + action + " failed", error);
    }
}
