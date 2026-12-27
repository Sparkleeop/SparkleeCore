package dev.sparklee.core.module.modules.auctionhouse;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Immutable GUI menu state and click routing, independent of Bukkit inventories. */
public final class AuctionMenu {

    public enum Screen {
        BROWSE, CONFIRM_BUY, CONFIRM_CANCEL, MY_ITEMS, CLAIMS, STATS, HISTORY, LOGS, ARCHIVE, ADMIN,
        CATEGORY, CURRENCY, SORT, MORE, PREVIEW
    }

    public enum ActionType {
        NONE, PREVIOUS, NEXT, CLAIMS, OPEN_CONFIRM_BUY, OPEN_CONFIRM_CANCEL, BACK, CONFIRM_BUY, CONFIRM_CANCEL,
        OPEN_CATEGORY, OPEN_CURRENCY, OPEN_SORT, OPEN_MY_ITEMS, OPEN_MORE, OPEN_STATS, OPEN_HISTORY,
        OPEN_LOGS, OPEN_ARCHIVE, OPEN_ADMIN, OPEN_SELL_CURRENCY, SELECT_CATEGORY, SELECT_CURRENCY,
        SELECT_SORT, SEARCH_CHAT, SEARCH_SIGN, SEARCH_ANVIL, CLAIM_ALL, ADMIN_RECOVER
    }

    public record Action(ActionType type, AuctionListing listing, String value) {
        public Action(ActionType type, AuctionListing listing) {
            this(type, listing, "");
        }

        private static Action of(ActionType type) {
            return new Action(type, null, "");
        }

        private static Action of(ActionType type, AuctionListing listing) {
            return new Action(type, listing, "");
        }

        private static Action of(ActionType type, String value) {
            return new Action(type, null, value == null ? "" : value);
        }
    }

    /** One selectable category, currency or sort entry. */
    public record Option(String id, String displayName, String detail, boolean enabled, boolean selected) {
        public Option {
            id = id == null ? "" : id;
            displayName = displayName == null ? id : displayName;
            detail = detail == null ? "" : detail;
        }
    }

    public static final int SIZE = 54;
    public static final int PAGE_SIZE = 45;
    public static final int PREV_SLOT = 45;
    public static final int CLAIMS_SLOT = 48;
    public static final int PAGE_SLOT = 49;
    public static final int NEXT_SLOT = 53;
    public static final int CATEGORY_SLOT = 46;
    public static final int SORT_SLOT = 47;
    public static final int CURRENCY_SLOT = 50;
    public static final int MY_ITEMS_SLOT = 51;
    public static final int MORE_SLOT = 52;
    public static final int BACK_SLOT = 46;
    public static final int PAGE_ACTION_SLOT = 48;

    public static final int CONFIRM_SIZE = 27;
    public static final int CONFIRM_BUTTON_SLOT = 11;
    public static final int CONFIRM_ITEM_SLOT = 13;
    public static final int CANCEL_BUTTON_SLOT = 15;

    public static final int SEARCH_CHAT_SLOT = 10;
    public static final int SEARCH_SIGN_SLOT = 11;
    public static final int SEARCH_ANVIL_SLOT = 12;
    public static final int STATS_SLOT = 13;
    public static final int HISTORY_SLOT = 14;
    public static final int LOGS_SLOT = 15;
    public static final int ARCHIVE_SLOT = 16;
    public static final int ADMIN_SLOT = 17;
    public static final int CATEGORY_MORE_SLOT = 18;
    public static final int CURRENCY_MORE_SLOT = 19;
    public static final int SELL_SLOT = 20;
    public static final int MORE_BACK_SLOT = 22;

    private final Screen screen;
    private final int page;
    private final int totalPages;
    private final int totalListings;
    private final List<AuctionListing> listings;
    private final AuctionListing selected;
    private final long now;
    private final AuctionQuery query;
    private final List<Option> options;
    private final String purpose;
    private final Screen origin;
    private final List<AuctionClaim> claims;
    private final List<AuctionPayout> payouts;
    private final List<AuctionStatsRow> stats;
    private final List<AuctionLogEntry> logs;
    private final List<AuctionArchive> archives;

    private AuctionMenu(
            Screen screen, int page, int totalPages, int totalListings,
            List<AuctionListing> listings, AuctionListing selected, long now,
            AuctionQuery query, List<Option> options, String purpose, Screen origin,
            List<AuctionClaim> claims, List<AuctionPayout> payouts, List<AuctionStatsRow> stats,
            List<AuctionLogEntry> logs, List<AuctionArchive> archives) {
        this.screen = Objects.requireNonNull(screen, "screen");
        this.page = Math.max(0, page);
        this.totalPages = Math.max(1, totalPages);
        this.totalListings = Math.max(0, totalListings);
        this.listings = List.copyOf(nullToEmpty(listings));
        this.selected = selected;
        this.now = now;
        this.query = query == null ? AuctionQuery.defaults() : query;
        this.options = List.copyOf(nullToEmpty(options));
        this.purpose = purpose == null ? "" : purpose;
        this.origin = origin == null ? Screen.BROWSE : origin;
        this.claims = List.copyOf(nullToEmpty(claims));
        this.payouts = List.copyOf(nullToEmpty(payouts));
        this.stats = List.copyOf(nullToEmpty(stats));
        this.logs = List.copyOf(nullToEmpty(logs));
        this.archives = List.copyOf(nullToEmpty(archives));
    }

    private static <T> List<T> nullToEmpty(List<T> value) {
        return value == null ? List.of() : value;
    }

    public static AuctionMenu browse(
            int page, int totalPages, int totalListings, List<AuctionListing> listings, long now) {
        return browse(AuctionQuery.defaults(), page, totalPages, totalListings, listings, now);
    }

    public static AuctionMenu browse(
            AuctionQuery query, int page, int totalPages, int totalListings,
            List<AuctionListing> listings, long now) {
        return new AuctionMenu(Screen.BROWSE, page, totalPages, totalListings, listings, null, now,
                query, List.of(), "", Screen.BROWSE, null, null, null, null, null);
    }

    public static AuctionMenu confirmBuy(AuctionListing selected, int page, long now) {
        return confirmBuy(selected, page, now, AuctionQuery.defaults(), Screen.BROWSE);
    }

    public static AuctionMenu confirmBuy(
            AuctionListing selected, int page, long now, AuctionQuery query, Screen origin) {
        Objects.requireNonNull(selected, "selected");
        return new AuctionMenu(Screen.CONFIRM_BUY, page, 1, 0, List.of(), selected, now,
                query, List.of(), "", origin == Screen.MY_ITEMS ? Screen.MY_ITEMS : Screen.BROWSE,
                null, null, null, null, null);
    }

    public static AuctionMenu confirmCancel(AuctionListing selected, int page, long now) {
        return confirmCancel(selected, page, now, AuctionQuery.defaults(), Screen.BROWSE);
    }

    public static AuctionMenu confirmCancel(
            AuctionListing selected, int page, long now, AuctionQuery query, Screen origin) {
        Objects.requireNonNull(selected, "selected");
        return new AuctionMenu(Screen.CONFIRM_CANCEL, page, 1, 0, List.of(), selected, now,
                query, List.of(), "", origin == Screen.MY_ITEMS ? Screen.MY_ITEMS : Screen.BROWSE,
                null, null, null, null, null);
    }

    public static AuctionMenu myItems(
            int page, int totalPages, int total, List<AuctionListing> listings, AuctionQuery query, long now) {
        return new AuctionMenu(Screen.MY_ITEMS, page, totalPages, total, listings, null, now,
                query, List.of(), "", Screen.BROWSE, null, null, null, null, null);
    }

    public static AuctionMenu claims(AuctionService.ClaimsView view, AuctionQuery query) {
        Objects.requireNonNull(view, "view");
        int total = view.claims().size() + view.payouts().size();
        return new AuctionMenu(Screen.CLAIMS, 0, 1, total, List.of(), null, view.now(),
                query, List.of(), "", Screen.BROWSE, view.claims(), view.payouts(), null, null, null);
    }

    public static AuctionMenu stats(
            List<AuctionStatsRow> stats, AuctionQuery query, long now) {
        return new AuctionMenu(Screen.STATS, 0, 1, stats == null ? 0 : stats.size(), List.of(), null, now,
                query, List.of(), "", Screen.BROWSE, null, null, stats, null, null);
    }

    public static AuctionMenu history(AuctionService.HistoryPage history, AuctionQuery query) {
        return history(history, query, System.currentTimeMillis());
    }

    public static AuctionMenu history(AuctionService.HistoryPage history, AuctionQuery query, long now) {
        Objects.requireNonNull(history, "history");
        return new AuctionMenu(Screen.HISTORY, history.page(), history.totalPages(), history.total(),
                history.listings(), null, now, query, List.of(), "",
                Screen.BROWSE, null, null, null, null, null);
    }

    public static AuctionMenu logs(AuctionService.LogPage logsPage, AuctionQuery query, long now) {
        Objects.requireNonNull(logsPage, "logsPage");
        return new AuctionMenu(Screen.LOGS, logsPage.page(), logsPage.totalPages(), logsPage.total(),
                List.of(), null, now, query, List.of(), "", Screen.BROWSE,
                null, null, null, logsPage.entries(), null);
    }

    public static AuctionMenu archive(
            AuctionService.ArchivePage archivePage, AuctionQuery query, Screen screen, long now) {
        Objects.requireNonNull(archivePage, "archivePage");
        Screen target = screen == Screen.ADMIN ? Screen.ADMIN : Screen.ARCHIVE;
        return new AuctionMenu(target, archivePage.page(), archivePage.totalPages(), archivePage.total(),
                List.of(), null, now, query, List.of(), "", Screen.BROWSE,
                null, null, null, null, archivePage.entries());
    }

    public static AuctionMenu selector(
            Screen screen, AuctionQuery query, String purpose, List<Option> options, long now) {
        if (screen != Screen.CATEGORY && screen != Screen.CURRENCY && screen != Screen.SORT) {
            throw new IllegalArgumentException("selector screen must be CATEGORY, CURRENCY or SORT");
        }
        return new AuctionMenu(screen, 0, 1, options == null ? 0 : options.size(), List.of(), null, now,
                query, options, purpose, Screen.BROWSE, null, null, null, null, null);
    }

    public static AuctionMenu more(AuctionQuery query, long now) {
        return new AuctionMenu(Screen.MORE, 0, 1, 0, List.of(), null, now,
                query, List.of(), "", Screen.BROWSE, null, null, null, null, null);
    }

    public static AuctionMenu preview(AuctionListing selected, int page, AuctionQuery query, long now) {
        Objects.requireNonNull(selected, "selected");
        return new AuctionMenu(Screen.PREVIEW, page, 1, 0, List.of(), selected, now,
                query, List.of(), "", Screen.BROWSE, null, null, null, null, null);
    }

    public Screen screen() { return screen; }
    public int page() { return page; }
    public int totalPages() { return totalPages; }
    public int totalListings() { return totalListings; }
    public List<AuctionListing> listings() { return listings; }
    public AuctionListing selected() { return selected; }
    public long now() { return now; }
    public AuctionQuery query() { return query; }
    public List<Option> options() { return options; }
    public String purpose() { return purpose; }
    public Screen origin() { return origin; }
    public List<AuctionClaim> claims() { return claims; }
    public List<AuctionPayout> payouts() { return payouts; }
    public List<AuctionStatsRow> stats() { return stats; }
    public List<AuctionLogEntry> logs() { return logs; }
    public List<AuctionArchive> archives() { return archives; }

    public int pageSize() {
        return screen == Screen.CONFIRM_BUY || screen == Screen.CONFIRM_CANCEL ? CONFIRM_SIZE : SIZE;
    }

    public int size() {
        return pageSize();
    }

    /** Routes a raw slot click for a viewer to a menu action. */
    public Action actionFor(UUID viewerId, int rawSlot) {
        Objects.requireNonNull(viewerId, "viewerId");
        if (rawSlot < 0 || rawSlot >= size()) {
            return Action.of(ActionType.NONE);
        }
        return switch (screen) {
            case BROWSE -> browseAction(viewerId, rawSlot);
            case MY_ITEMS, CLAIMS, STATS, HISTORY, LOGS, ARCHIVE, ADMIN -> listAction(viewerId, rawSlot);
            case CATEGORY, CURRENCY, SORT -> selectorAction(rawSlot);
            case MORE -> moreAction(rawSlot);
            case PREVIEW -> rawSlot == BACK_SLOT ? Action.of(ActionType.BACK) : Action.of(ActionType.NONE);
            case CONFIRM_BUY -> {
                if (rawSlot == CONFIRM_BUTTON_SLOT) {
                    yield Action.of(ActionType.CONFIRM_BUY, selected);
                }
                if (rawSlot == CANCEL_BUTTON_SLOT) {
                    yield Action.of(ActionType.BACK);
                }
                yield Action.of(ActionType.NONE);
            }
            case CONFIRM_CANCEL -> {
                if (rawSlot == CONFIRM_BUTTON_SLOT) {
                    yield Action.of(ActionType.CONFIRM_CANCEL, selected);
                }
                if (rawSlot == CANCEL_BUTTON_SLOT) {
                    yield Action.of(ActionType.BACK);
                }
                yield Action.of(ActionType.NONE);
            }
        };
    }

    private Action browseAction(UUID viewerId, int rawSlot) {
        if (rawSlot < PAGE_SIZE) {
            if (rawSlot >= listings.size()) {
                return Action.of(ActionType.NONE);
            }
            AuctionListing listing = listings.get(rawSlot);
            if (listing.sellerId().equals(viewerId)) {
                return Action.of(ActionType.OPEN_CONFIRM_CANCEL, listing);
            }
            return Action.of(ActionType.OPEN_CONFIRM_BUY, listing);
        }
        return switch (rawSlot) {
            case PREV_SLOT -> page > 0 ? Action.of(ActionType.PREVIOUS) : Action.of(ActionType.NONE);
            case NEXT_SLOT -> page + 1 < totalPages ? Action.of(ActionType.NEXT) : Action.of(ActionType.NONE);
            case CLAIMS_SLOT -> Action.of(ActionType.CLAIMS);
            case CATEGORY_SLOT -> Action.of(ActionType.OPEN_CATEGORY);
            case SORT_SLOT -> Action.of(ActionType.OPEN_SORT);
            case CURRENCY_SLOT -> Action.of(ActionType.OPEN_CURRENCY);
            case MY_ITEMS_SLOT -> Action.of(ActionType.OPEN_MY_ITEMS);
            case MORE_SLOT -> Action.of(ActionType.OPEN_MORE);
            default -> Action.of(ActionType.NONE);
        };
    }

    private Action listAction(UUID viewerId, int rawSlot) {
        if (rawSlot < PAGE_SIZE) {
            return switch (screen) {
                case MY_ITEMS -> rawSlot < listings.size()
                        ? Action.of(ActionType.OPEN_CONFIRM_CANCEL, listings.get(rawSlot))
                        : Action.of(ActionType.NONE);
                case CLAIMS -> rawSlot < claims.size() + payouts.size()
                        ? Action.of(ActionType.CLAIM_ALL)
                        : Action.of(ActionType.NONE);
                case ARCHIVE, ADMIN -> rawSlot < archives.size()
                        ? Action.of(ActionType.ADMIN_RECOVER, archives.get(rawSlot).id())
                        : Action.of(ActionType.NONE);
                case HISTORY -> Action.of(ActionType.NONE);
                default -> Action.of(ActionType.NONE);
            };
        }
        if (rawSlot == PREV_SLOT) {
            return page > 0 ? Action.of(ActionType.PREVIOUS) : Action.of(ActionType.NONE);
        }
        if (rawSlot == NEXT_SLOT) {
            return page + 1 < totalPages ? Action.of(ActionType.NEXT) : Action.of(ActionType.NONE);
        }
        if (rawSlot == BACK_SLOT) {
            return Action.of(ActionType.BACK);
        }
        if (screen == Screen.CLAIMS && rawSlot == PAGE_ACTION_SLOT) {
            return Action.of(ActionType.CLAIM_ALL);
        }
        return Action.of(ActionType.NONE);
    }

    private Action selectorAction(int rawSlot) {
        if (rawSlot < PAGE_SIZE) {
            if (rawSlot >= options.size()) {
                return Action.of(ActionType.NONE);
            }
            String id = options.get(rawSlot).id();
            return switch (screen) {
                case CATEGORY -> Action.of(ActionType.SELECT_CATEGORY, id);
                case CURRENCY -> Action.of(ActionType.SELECT_CURRENCY, id);
                case SORT -> Action.of(ActionType.SELECT_SORT, id);
                default -> Action.of(ActionType.NONE);
            };
        }
        if (rawSlot == BACK_SLOT) {
            return Action.of(ActionType.BACK);
        }
        return Action.of(ActionType.NONE);
    }

    private Action moreAction(int rawSlot) {
        return switch (rawSlot) {
            case SEARCH_CHAT_SLOT -> Action.of(ActionType.SEARCH_CHAT);
            case SEARCH_SIGN_SLOT -> Action.of(ActionType.SEARCH_SIGN);
            case SEARCH_ANVIL_SLOT -> Action.of(ActionType.SEARCH_ANVIL);
            case STATS_SLOT -> Action.of(ActionType.OPEN_STATS);
            case HISTORY_SLOT -> Action.of(ActionType.OPEN_HISTORY);
            case LOGS_SLOT -> Action.of(ActionType.OPEN_LOGS);
            case ARCHIVE_SLOT -> Action.of(ActionType.OPEN_ARCHIVE);
            case ADMIN_SLOT -> Action.of(ActionType.OPEN_ADMIN);
            case CATEGORY_MORE_SLOT -> Action.of(ActionType.OPEN_CATEGORY);
            case CURRENCY_MORE_SLOT -> Action.of(ActionType.OPEN_CURRENCY);
            case SELL_SLOT -> Action.of(ActionType.OPEN_SELL_CURRENCY);
            case MORE_BACK_SLOT -> Action.of(ActionType.BACK);
            default -> Action.of(ActionType.NONE);
        };
    }

    /** Short human-readable time left for the GUI, for example {@code 2d 4h}, {@code 3m 12s}. */
    public static String formatTimeLeft(long millisLeft) {
        long seconds = Math.max(0, millisLeft) / 1000L;
        long days = seconds / 86_400L;
        long hours = (seconds % 86_400L) / 3_600L;
        long minutes = (seconds % 3_600L) / 60L;
        long secs = seconds % 60L;
        if (days > 0) {
            return days + "d " + hours + "h";
        }
        if (hours > 0) {
            return hours + "h " + minutes + "m";
        }
        if (minutes > 0) {
            return minutes + "m " + secs + "s";
        }
        return secs + "s";
    }
}
