package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.entity.Player;

/**
 * Handles menu clicks and menu-to-menu transitions. Click events already run
 * on the player's entity thread; async results hop back there before any
 * message, inventory open or close.
 */
public final class AuctionGuiController {

    private final AuctionService service;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final MenuView view;

    public AuctionGuiController(
            AuctionService service,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger,
            MenuView view) {
        this.service = Objects.requireNonNull(service, "service");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.view = Objects.requireNonNull(view, "view");
    }

    /** Loads a page asynchronously, then opens it on the player's entity thread. */
    public void openBrowse(Player player, int page) {
        service.browse(page).whenComplete((browse, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("browse", error);
                messages.send(player, "error");
                return;
            }
            view.open(player, AuctionMenu.browse(
                    browse.page(), browse.totalPages(), browse.totalListings(),
                    browse.listings(), browse.now()));
        }));
    }

    /** Routes a click in an auction menu. Call on the player's entity thread. */
    public void handleClick(Player player, AuctionMenu menu, int rawSlot) {
        AuctionMenu.Action action = menu.actionFor(player.getUniqueId(), rawSlot);
        switch (action.type()) {
            case NONE -> {
            }
            case PREVIOUS -> openBrowse(player, Math.max(0, menu.page() - 1));
            case NEXT -> openBrowse(player, menu.page() + 1);
            case CLAIMS -> {
                player.closeInventory();
                deliverClaims(player);
            }
            case OPEN_CONFIRM_BUY -> view.open(player,
                    AuctionMenu.confirmBuy(action.listing(), menu.page(), menu.now()));
            case OPEN_CONFIRM_CANCEL -> view.open(player,
                    AuctionMenu.confirmCancel(action.listing(), menu.page(), menu.now()));
            case BACK -> openBrowse(player, menu.page());
            case CONFIRM_BUY -> confirmBuy(player, action.listing(), menu.page());
            case CONFIRM_CANCEL -> confirmCancel(player, action.listing(), menu.page());
        }
    }

    private void confirmBuy(Player player, AuctionListing listing, int page) {
        player.closeInventory();
        service.buy(player, listing.id()).whenComplete((result, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("buy", error);
                messages.send(player, "error");
                return;
            }
            switch (result.outcome()) {
                case BOUGHT -> messages.send(player, "buy.bought",
                        "price", service.format(result.price()), "seller", listing.sellerName());
                case NOT_FOUND -> messages.send(player, "buy.not-found");
                case OWN_LISTING -> messages.send(player, "buy.own");
                case EXPIRED -> messages.send(player, "buy.expired");
                case UNAVAILABLE -> messages.send(player, "buy.unavailable");
                case INVENTORY_FULL -> messages.send(player, "buy.inventory-full");
                case INSUFFICIENT_FUNDS -> messages.send(player, "buy.insufficient",
                        "price", service.format(result.price()));
                case ITEM_CORRUPT -> messages.send(player, "buy.item-corrupt");
                case DELIVERY_FAILED -> messages.send(player, "buy.delivery-failed");
                case ERROR -> {
                    messages.send(player, "error");
                    return;
                }
            }
            openBrowse(player, page);
        }));
    }

    private void confirmCancel(Player player, AuctionListing listing, int page) {
        player.closeInventory();
        service.cancel(player, listing.id()).whenComplete((result, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("cancel", error);
                messages.send(player, "error");
                return;
            }
            switch (result.outcome()) {
                case CANCELLED -> messages.send(player,
                        result.delivered() ? "cancel.cancelled" : "cancel.claim-stored");
                case NOT_FOUND -> messages.send(player, "buy.not-found");
                case NOT_OWNER -> messages.send(player, "cancel.not-owner");
                case NOT_ACTIVE -> messages.send(player, "cancel.not-active");
                case ERROR -> {
                    messages.send(player, "error");
                    return;
                }
            }
            openBrowse(player, page);
        }));
    }

    private void deliverClaims(Player player) {
        service.claims(player).whenComplete((result, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("claims", error);
                messages.send(player, "error");
                return;
            }
            AuctionReplies.sendClaimResult(messages, player, service, result);
            openBrowse(player, 0);
        }));
    }

    private void log(String action, Throwable error) {
        logger.log(Level.WARNING, "auctionhouse: GUI " + action + " failed", error);
    }
}
