package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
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
    private final SearchInputManager inputManager;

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
        this.inputManager = new SearchInputManager(service, messages, scheduler, logger);
        this.inputManager.bindController(this);
    }

    public SearchInputManager inputManager() {
        return inputManager;
    }

    /** Loads a page asynchronously, then opens it on the player's entity thread. */
    public void openBrowse(Player player, int page) {
        openBrowse(player, AuctionQuery.defaults(), page);
    }

    public void openBrowse(Player player, AuctionQuery query, int page) {
        AuctionQuery effective = query == null ? AuctionQuery.defaults() : query;
        service.browse(effective, page).whenComplete((browse, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("browse", error);
                messages.send(player, "error");
                return;
            }
            view.open(player, AuctionMenu.browse(
                    effective, browse.page(), browse.totalPages(), browse.totalListings(),
                    browse.listings(), browse.now()));
        }));
    }

    public void openMyItems(Player player, AuctionQuery query, int requestedPage) {
        AuctionQuery effective = query == null ? AuctionQuery.defaults() : query;
        service.myItems(player).whenComplete((all, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("my items", error);
                messages.send(player, "error");
                return;
            }
            int total = all.size();
            int totalPages = Math.max(1, (total + AuctionMenu.PAGE_SIZE - 1) / AuctionMenu.PAGE_SIZE);
            int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
            int from = Math.min(total, page * AuctionMenu.PAGE_SIZE);
            int to = Math.min(total, from + AuctionMenu.PAGE_SIZE);
            view.open(player, AuctionMenu.myItems(page, totalPages, total, all.subList(from, to),
                    effective, service.now()));
        }));
    }

    public void openClaims(Player player, AuctionQuery query) {
        player.closeInventory();
        service.claimsView(player).whenComplete((claims, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("claims view", error);
                messages.send(player, "error");
                return;
            }
            if (claims.claims().isEmpty() && claims.payouts().isEmpty()) {
                messages.send(player, "claims.none");
                openBrowse(player, query == null ? AuctionQuery.defaults() : query, 0);
                return;
            }
            view.open(player, AuctionMenu.claims(claims, query == null ? AuctionQuery.defaults() : query));
        }));
    }

    public void openStats(Player player, AuctionQuery query) {
        if (!player.hasPermission(AuctionHouseCommands.PERMISSION_STATS)) {
            messages.send(player, "no-permission");
            return;
        }
        AuctionQuery effective = query == null ? AuctionQuery.defaults() : query;
        service.stats(player).whenComplete((stats, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("stats", error);
                messages.send(player, "error");
                return;
            }
            view.open(player, AuctionMenu.stats(stats, effective, service.now()));
        }));
    }

    public void openHistory(Player player, AuctionQuery query, int page) {
        if (!player.hasPermission(AuctionHouseCommands.PERMISSION_HISTORY)) {
            messages.send(player, "no-permission");
            return;
        }
        AuctionQuery effective = query == null ? AuctionQuery.defaults() : query;
        service.history(player, page).whenComplete((history, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("history", error);
                messages.send(player, "error");
                return;
            }
            view.open(player, AuctionMenu.history(history, effective, service.now()));
        }));
    }

    public void openLogs(Player player, AuctionQuery query, int page) {
        boolean admin = player.hasPermission(AuctionService.ADMIN_PERMISSION);
        if (!admin && !player.hasPermission(AuctionHouseCommands.PERMISSION_LOGS)) {
            messages.send(player, "no-permission");
            return;
        }
        AuctionQuery effective = query == null ? AuctionQuery.defaults() : query;
        service.logs(player, admin, page).whenComplete((logsPage, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("logs", error);
                messages.send(player, "error");
                return;
            }
            view.open(player, AuctionMenu.logs(logsPage, effective, service.now()));
        }));
    }

    public void openArchive(Player player, AuctionQuery query, int page, AuctionMenu.Screen screen) {
        if (!player.hasPermission(AuctionService.ADMIN_PERMISSION)) {
            messages.send(player, "no-permission");
            return;
        }
        AuctionQuery effective = query == null ? AuctionQuery.defaults() : query;
        service.archivePage(page).whenComplete((archive, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("archive", error);
                messages.send(player, "error");
                return;
            }
            view.open(player, AuctionMenu.archive(archive, effective,
                    screen == AuctionMenu.Screen.ADMIN ? AuctionMenu.Screen.ADMIN : AuctionMenu.Screen.ARCHIVE,
                    service.now()));
        }));
    }

    private void openCategories(Player player, AuctionMenu menu) {
        List<AuctionMenu.Option> options = new ArrayList<>();
        boolean categoriesEnabled = service.config().categoriesEnabled();
        for (CategorySettings category : service.config().categories().values()) {
            if (!category.enabled()) {
                continue;
            }
            if (!categoriesEnabled && !category.id().equals("all")) {
                continue;
            }
            options.add(new AuctionMenu.Option(category.id(), category.displayName(), "",
                    true, category.id().equals(menu.query().category())));
        }
        view.open(player, AuctionMenu.selector(AuctionMenu.Screen.CATEGORY, menu.query(), "filter",
                options, menu.now()));
    }

    private void openSort(Player player, AuctionMenu menu) {
        List<AuctionMenu.Option> options = new ArrayList<>();
        for (AuctionSort sort : AuctionSort.values()) {
            String label = SearchInputManager.plain(messages.get(player, "sort." + sort.key()));
            options.add(new AuctionMenu.Option(sort.key(), label, "", true,
                    sort == menu.query().sort()));
        }
        view.open(player, AuctionMenu.selector(AuctionMenu.Screen.SORT, menu.query(), "filter",
                options, menu.now()));
    }

    private void openCurrencies(Player player, AuctionMenu menu, String purpose) {
        List<AuctionMenu.Option> options = new ArrayList<>();
        boolean selling = "sell".equals(purpose);
        if (!selling) {
            options.add(new AuctionMenu.Option("", SearchInputManager.plain(messages.get(player, "gui.filter-all")),
                    "", true, menu.query().currencyId().isEmpty()));
        }
        for (CurrencyWallet wallet : service.currencies().wallets().values()) {
            String detail = wallet.available() ? wallet.settings().symbol() : wallet.unavailableReason();
            options.add(new AuctionMenu.Option(wallet.id(), wallet.settings().displayName(), detail,
                    wallet.available(), wallet.id().equals(menu.query().currencyId())));
        }
        view.open(player, AuctionMenu.selector(AuctionMenu.Screen.CURRENCY, menu.query(), purpose,
                options, menu.now()));
    }

    /** Routes a left click in an auction menu. Call on the player's entity thread. */
    public void handleClick(Player player, AuctionMenu menu, int rawSlot) {
        AuctionMenu.Action action = menu.actionFor(player.getUniqueId(), rawSlot);
        AuctionQuery query = menu.query();
        switch (action.type()) {
            case NONE -> {
            }
            case PREVIOUS -> openPage(player, menu, menu.page() - 1);
            case NEXT -> openPage(player, menu, menu.page() + 1);
            case CLAIMS -> openClaims(player, query);
            case OPEN_CONFIRM_BUY -> view.open(player,
                    AuctionMenu.confirmBuy(action.listing(), menu.page(), menu.now(), query, menu.origin()));
            case OPEN_CONFIRM_CANCEL -> view.open(player,
                    AuctionMenu.confirmCancel(action.listing(), menu.page(), menu.now(), query,
                            menu.screen() == AuctionMenu.Screen.MY_ITEMS ? AuctionMenu.Screen.MY_ITEMS : menu.origin()));
            case BACK -> back(player, menu);
            case CONFIRM_BUY -> confirmBuy(player, action.listing(), menu.page(), query);
            case CONFIRM_CANCEL -> confirmCancel(player, action.listing(), menu.page(), query,
                    menu.screen() == AuctionMenu.Screen.CONFIRM_CANCEL ? menu.origin() : menu.screen());
            case OPEN_CATEGORY -> openCategories(player, menu);
            case OPEN_CURRENCY -> openCurrencies(player, menu, "filter");
            case OPEN_SELL_CURRENCY -> openCurrencies(player, menu, "sell");
            case OPEN_SORT -> openSort(player, menu);
            case OPEN_MY_ITEMS -> openMyItems(player, query, 0);
            case OPEN_MORE -> view.open(player, AuctionMenu.more(query, menu.now()));
            case OPEN_STATS -> openStats(player, query);
            case OPEN_HISTORY -> openHistory(player, query, 0);
            case OPEN_LOGS -> openLogs(player, query, 0);
            case OPEN_ARCHIVE -> openArchive(player, query, 0, AuctionMenu.Screen.ARCHIVE);
            case OPEN_ADMIN -> openArchive(player, query, 0, AuctionMenu.Screen.ADMIN);
            case SELECT_CATEGORY -> openBrowse(player, query.withCategory(action.value()), 0);
            case SELECT_SORT -> openBrowse(player, query.withSort(AuctionSort.parse(action.value())), 0);
            case SELECT_CURRENCY -> selectCurrency(player, menu, action.value(), query);
            case SEARCH_CHAT -> {
                player.closeInventory();
                inputManager.beginChat(player, query);
            }
            case SEARCH_SIGN -> {
                player.closeInventory();
                inputManager.beginSign(player, query);
            }
            case SEARCH_ANVIL -> {
                player.closeInventory();
                inputManager.beginAnvil(player, query);
            }
            case CLAIM_ALL -> deliverClaimsAndBrowse(player, query);
            case ADMIN_RECOVER -> recoverArchive(player, menu, action.value(), query);
        }
    }

    /** Routes a right click on a browse/list item to its container preview when it has one. */
    public boolean handleRightClick(Player player, AuctionMenu menu, int rawSlot) {
        if (rawSlot < 0 || rawSlot >= AuctionMenu.PAGE_SIZE || rawSlot >= menu.listings().size()) {
            return false;
        }
        if (menu.screen() != AuctionMenu.Screen.BROWSE && menu.screen() != AuctionMenu.Screen.MY_ITEMS
                && menu.screen() != AuctionMenu.Screen.HISTORY) {
            return false;
        }
        AuctionListing listing = menu.listings().get(rawSlot);
        if (listing.previewData() == null || listing.previewData().isBlank()) {
            return false;
        }
        view.open(player, AuctionMenu.preview(listing, menu.page(), menu.query(), menu.now()));
        return true;
    }

    private void openPage(Player player, AuctionMenu menu, int requested) {
        int page = Math.max(0, Math.min(requested, menu.totalPages() - 1));
        switch (menu.screen()) {
            case BROWSE, PREVIEW -> openBrowse(player, menu.query(), page);
            case MY_ITEMS -> openMyItems(player, menu.query(), page);
            case HISTORY -> openHistory(player, menu.query(), page);
            case LOGS -> openLogs(player, menu.query(), page);
            case ARCHIVE -> openArchive(player, menu.query(), page, AuctionMenu.Screen.ARCHIVE);
            case ADMIN -> openArchive(player, menu.query(), page, AuctionMenu.Screen.ADMIN);
            default -> openBrowse(player, menu.query(), 0);
        }
    }

    private void back(Player player, AuctionMenu menu) {
        switch (menu.screen()) {
            case CONFIRM_BUY, CONFIRM_CANCEL -> {
                if (menu.origin() == AuctionMenu.Screen.MY_ITEMS) {
                    openMyItems(player, menu.query(), menu.page());
                } else {
                    openBrowse(player, menu.query(), menu.page());
                }
            }
            case PREVIEW -> openBrowse(player, menu.query(), menu.page());
            case BROWSE -> openBrowse(player, menu.query(), menu.page());
            default -> openBrowse(player, menu.query(), 0);
        }
    }

    private void selectCurrency(Player player, AuctionMenu menu, String value, AuctionQuery query) {
        if ("sell".equals(menu.purpose())) {
            CurrencyWallet wallet = service.currencies().wallet(value);
            if (wallet == null) {
                messages.send(player, "sell.currency-unavailable", "reason", "currency is not enabled");
                openCurrencies(player, menu, "sell");
                return;
            }
            if (!wallet.available()) {
                messages.send(player, "sell.currency-unavailable", "reason", wallet.unavailableReason());
                openCurrencies(player, menu, "sell");
                return;
            }
            player.closeInventory();
            inputManager.beginPrice(player, query, wallet.id());
            return;
        }
        openBrowse(player, query.withCurrency(value), 0);
    }

    private void recoverArchive(Player player, AuctionMenu menu, String archiveId, AuctionQuery query) {
        service.adminRecover(player, archiveId).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("admin recover", error);
                        messages.send(player, "error");
                        return;
                    }
                    sendAdminResult(player, result, "admin.recovered");
                    openArchive(player, query, menu.page(),
                            menu.screen() == AuctionMenu.Screen.ADMIN
                                    ? AuctionMenu.Screen.ADMIN : AuctionMenu.Screen.ARCHIVE);
                }));
    }

    void sendAdminResult(Player player, AuctionService.AdminResult result, String successKey) {
        switch (result.outcome()) {
            case CANCELLED -> messages.send(player, "admin.cancelled", "id",
                    result.listing() == null ? "-" : result.listing().id());
            case DELETED -> messages.send(player, "admin.deleted", "id",
                    result.listing() == null ? "-" : result.listing().id());
            case RECOVERED -> messages.send(player, successKey, "id",
                    result.archive() == null ? "-" : result.archive().id());
            case ALREADY_CLAIMABLE -> messages.send(player, "admin.already-claimable");
            case NOT_FOUND -> messages.send(player, "admin.not-found");
            case NOT_ACTIVE -> messages.send(player, "admin.not-active");
            case NOT_ALLOWED -> messages.send(player, "no-permission");
            case ERROR -> messages.send(player, "admin.error");
        }
    }

    /** Called on the player's entity thread after a GUI price prompt. */
    void sellHeld(Player player, double price, String currencyId, AuctionQuery query) {
        service.sell(player, price, currencyId).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("sell", error);
                        messages.send(player, "error");
                        openBrowse(player, query, 0);
                        return;
                    }
                    AuctionReplies.sendSellResult(messages, player, service, result);
                    openBrowse(player, query, 0);
                }));
    }

    private void confirmBuy(Player player, AuctionListing listing, int page, AuctionQuery query) {
        player.closeInventory();
        service.buy(player, listing.id()).whenComplete((result, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("buy", error);
                messages.send(player, "error");
                return;
            }
            String currency = result.listing() == null ? listing.currencyId() : result.listing().currencyId();
            String price = service.format(result.price(), currency);
            switch (result.outcome()) {
                case BOUGHT -> messages.send(player, "buy.bought",
                        "price", price, "seller", listing.sellerName());
                case NOT_FOUND -> messages.send(player, "buy.not-found");
                case OWN_LISTING -> messages.send(player, "buy.own");
                case EXPIRED -> messages.send(player, "buy.expired");
                case UNAVAILABLE -> messages.send(player, "buy.unavailable");
                case INVENTORY_FULL -> messages.send(player, "buy.inventory-full");
                case INSUFFICIENT_FUNDS -> messages.send(player, "buy.insufficient",
                        "price", price);
                case CURRENCY_UNAVAILABLE -> messages.send(player, "buy.currency-unavailable",
                        "reason", result.error() == null ? "" : result.error());
                case ITEM_CORRUPT -> messages.send(player, "buy.item-corrupt");
                case DELIVERY_FAILED -> messages.send(player, "buy.delivery-failed");
                case ERROR -> {
                    messages.send(player, "error");
                    return;
                }
            }
            openBrowse(player, query, page);
        }));
    }

    private void confirmCancel(
            Player player, AuctionListing listing, int page, AuctionQuery query, AuctionMenu.Screen origin) {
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
            if (origin == AuctionMenu.Screen.MY_ITEMS) {
                openMyItems(player, query, page);
            } else {
                openBrowse(player, query, page);
            }
        }));
    }

    private void deliverClaimsAndBrowse(Player player, AuctionQuery query) {
        player.closeInventory();
        service.claims(player).whenComplete((result, error) -> scheduler.executeForEntity(player, () -> {
            if (error != null) {
                log("claims", error);
                messages.send(player, "error");
                return;
            }
            AuctionReplies.sendClaimResult(messages, player, service, result);
            openBrowse(player, query, 0);
        }));
    }

    private void log(String action, Throwable error) {
        logger.log(Level.WARNING, "auctionhouse: GUI " + action + " failed", error);
    }
}
