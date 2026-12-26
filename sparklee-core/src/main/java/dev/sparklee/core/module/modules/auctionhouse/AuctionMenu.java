package dev.sparklee.core.module.modules.auctionhouse;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Immutable GUI menu state and click routing, independent of Bukkit inventories. */
public final class AuctionMenu {

    public enum Screen { BROWSE, CONFIRM_BUY, CONFIRM_CANCEL }

    public enum ActionType {
        NONE, PREVIOUS, NEXT, CLAIMS, OPEN_CONFIRM_BUY, OPEN_CONFIRM_CANCEL, BACK, CONFIRM_BUY, CONFIRM_CANCEL
    }

    public record Action(ActionType type, AuctionListing listing) {
        private static Action of(ActionType type) {
            return new Action(type, null);
        }

        private static Action of(ActionType type, AuctionListing listing) {
            return new Action(type, listing);
        }
    }

    public static final int SIZE = 54;
    public static final int PAGE_SIZE = 45;
    public static final int PREV_SLOT = 45;
    public static final int CLAIMS_SLOT = 48;
    public static final int PAGE_SLOT = 49;
    public static final int NEXT_SLOT = 53;

    public static final int CONFIRM_SIZE = 27;
    public static final int CONFIRM_BUTTON_SLOT = 11;
    public static final int CONFIRM_ITEM_SLOT = 13;
    public static final int CANCEL_BUTTON_SLOT = 15;

    private final Screen screen;
    private final int page;
    private final int totalPages;
    private final int totalListings;
    private final List<AuctionListing> listings;
    private final AuctionListing selected;
    private final long now;

    private AuctionMenu(
            Screen screen, int page, int totalPages, int totalListings,
            List<AuctionListing> listings, AuctionListing selected, long now) {
        this.screen = Objects.requireNonNull(screen, "screen");
        this.page = page;
        this.totalPages = Math.max(1, totalPages);
        this.totalListings = totalListings;
        this.listings = List.copyOf(listings);
        this.selected = selected;
        this.now = now;
    }

    public static AuctionMenu browse(
            int page, int totalPages, int totalListings, List<AuctionListing> listings, long now) {
        return new AuctionMenu(Screen.BROWSE, page, totalPages, totalListings, listings, null, now);
    }

    public static AuctionMenu confirmBuy(AuctionListing selected, int page, long now) {
        Objects.requireNonNull(selected, "selected");
        return new AuctionMenu(Screen.CONFIRM_BUY, page, 1, 0, List.of(), selected, now);
    }

    public static AuctionMenu confirmCancel(AuctionListing selected, int page, long now) {
        Objects.requireNonNull(selected, "selected");
        return new AuctionMenu(Screen.CONFIRM_CANCEL, page, 1, 0, List.of(), selected, now);
    }

    public Screen screen() {
        return screen;
    }

    public int page() {
        return page;
    }

    public int totalPages() {
        return totalPages;
    }

    public int totalListings() {
        return totalListings;
    }

    public List<AuctionListing> listings() {
        return listings;
    }

    public AuctionListing selected() {
        return selected;
    }

    public long now() {
        return now;
    }

    public int size() {
        return screen == Screen.BROWSE ? SIZE : CONFIRM_SIZE;
    }

    /** Routes a raw slot click for a viewer to a menu action. */
    public Action actionFor(UUID viewerId, int rawSlot) {
        Objects.requireNonNull(viewerId, "viewerId");
        if (rawSlot < 0) {
            return Action.of(ActionType.NONE);
        }
        return switch (screen) {
            case BROWSE -> browseAction(viewerId, rawSlot);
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
        if (rawSlot == PREV_SLOT) {
            return page > 0 ? Action.of(ActionType.PREVIOUS) : Action.of(ActionType.NONE);
        }
        if (rawSlot == NEXT_SLOT) {
            return page + 1 < totalPages ? Action.of(ActionType.NEXT) : Action.of(ActionType.NONE);
        }
        if (rawSlot == CLAIMS_SLOT) {
            return Action.of(ActionType.CLAIMS);
        }
        return Action.of(ActionType.NONE);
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
