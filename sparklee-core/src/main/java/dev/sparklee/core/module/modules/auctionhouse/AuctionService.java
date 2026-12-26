package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.module.modules.economy.MoneyProvider;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Auction house business logic.
 *
 * <p>Database and economy calls stay async; every inventory read/write and
 * GUI open is scheduled on the player's entity thread through the scheduler
 * facade, which works on Paper and on Folia. Only plain values cross threads:
 * listed items are Base64 YAML text, and decoded copies are used again on the
 * entity thread. Money moves only after a conditional listing claim has been
 * won, failed deliveries refund the buyer and restore the listing, and
 * payouts/claims that cannot be delivered right away stay in the database.
 */
public final class AuctionService {

    public enum SellOutcome { LISTED, INVALID_PRICE, NO_ITEM, MAX_LISTINGS, INSUFFICIENT_FEE, ITEM_MISSING, ERROR }

    public record SellResult(SellOutcome outcome, AuctionListing listing, double fee, String error) {
    }

    public enum BuyOutcome {
        BOUGHT, NOT_FOUND, OWN_LISTING, EXPIRED, UNAVAILABLE, INVENTORY_FULL,
        INSUFFICIENT_FUNDS, ITEM_CORRUPT, DELIVERY_FAILED, ERROR
    }

    public record BuyResult(BuyOutcome outcome, AuctionListing listing, double price, String error) {
    }

    public enum CancelOutcome { CANCELLED, NOT_FOUND, NOT_OWNER, NOT_ACTIVE, ERROR }

    public record CancelResult(CancelOutcome outcome, AuctionListing listing, boolean delivered) {
    }

    public record ClaimResult(int delivered, int remaining, int payoutsPaid, double payoutTotal, boolean error) {
    }

    public record BrowsePage(int page, int totalPages, int totalListings, List<AuctionListing> listings, long now) {
    }

    private record PayoutBatch(int paidCount, double total) {
    }

    private final AuctionStore store;
    private final MoneyProvider economy;
    private final SparkleeScheduler scheduler;
    private final AuctionHouseConfig config;
    private final Logger logger;
    private final LongSupplier clock;
    private final Supplier<Collection<? extends Player>> onlinePlayers;
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final ConcurrentLinkedQueue<AuctionPayout> unqueuedPayouts = new ConcurrentLinkedQueue<>();

    public AuctionService(
            AuctionStore store,
            MoneyProvider economy,
            SparkleeScheduler scheduler,
            AuctionHouseConfig config,
            Logger logger) {
        this(store, economy, scheduler, config, logger, System::currentTimeMillis,
                () -> Bukkit.getServer() == null ? List.of() : Bukkit.getOnlinePlayers());
    }

    /** Test seam with an injectable clock and online-player source. */
    AuctionService(
            AuctionStore store,
            MoneyProvider economy,
            SparkleeScheduler scheduler,
            AuctionHouseConfig config,
            Logger logger,
            LongSupplier clock,
            Supplier<Collection<? extends Player>> onlinePlayers) {
        this.store = Objects.requireNonNull(store, "store");
        this.economy = Objects.requireNonNull(economy, "economy");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.config = Objects.requireNonNull(config, "config");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.onlinePlayers = Objects.requireNonNull(onlinePlayers, "onlinePlayers");
    }

    public AuctionStore store() {
        return store;
    }

    public AuctionHouseConfig config() {
        return config;
    }

    public String format(double amount) {
        return economy.format(amount);
    }

    public boolean isActive() {
        return active.get();
    }

    /** Stops scheduling entity work and periodic deliveries; persisted rows stay intact. */
    public void deactivate() {
        active.set(false);
    }

    // ---- startup recovery and expiry ------------------------------------

    /**
     * Recovers rows interrupted by a previous shutdown, creates any missing
     * claims, expires due listings and delivers due items/payouts to online
     * players. Called once when the module enables.
     */
    public CompletableFuture<Void> recover() {
        long now = clock.getAsLong();
        return store.ready()
                .thenCompose(ignored -> store.listByStatus(ListingStatus.PENDING))
                .thenCompose(list -> forEachSequential(list, this::recoverPending))
                .thenCompose(ignored -> store.listByStatus(ListingStatus.RESERVED))
                .thenCompose(list -> forEachSequential(list, listing ->
                        store.recoverReservedAsActive(listing.id()).thenApply(changed -> null)))
                .thenCompose(ignored -> store.listByStatus(ListingStatus.PAID))
                .thenCompose(list -> forEachSequential(list, listing -> recoverPaid(listing, now)))
                .thenCompose(ignored -> flushMemoryPayouts())
                .thenCompose(ignored -> expireDue(now))
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> {
                    deliverOnline();
                    return CompletableFuture.completedFuture(null);
                });
    }

    /** Periodic sweep: expire listings, repair missing claims, deliver to online players. */
    public CompletableFuture<Void> sweep() {
        long now = clock.getAsLong();
        return flushMemoryPayouts()
                .thenCompose(ignored -> expireDue(now))
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> {
                    deliverOnline();
                    return CompletableFuture.completedFuture(null);
                });
    }

    private CompletableFuture<Void> recoverPending(AuctionListing listing) {
        return store.recoverPendingAsCancelled(listing.id()).thenCompose(changed -> {
            if (!Boolean.TRUE.equals(changed)) {
                return CompletableFuture.completedFuture(null);
            }
            return ensureClaimForListing(listing, "CANCELLED")
                    .thenCompose(ignored -> refundListingFee(
                            listing.sellerId(), listing.sellerName(), listing.fee(), listing.id()));
        });
    }

    private CompletableFuture<Void> recoverPaid(AuctionListing listing, long now) {
        UUID buyerId = listing.buyerId();
        if (buyerId == null) {
            return CompletableFuture.completedFuture(null);
        }
        String buyerName = listing.buyerName() == null
                ? AuctionStore.truncateName(null, buyerId)
                : listing.buyerName();
        // Money was taken but the item was not delivered before shutdown: keep the
        // refund in the payout queue, then return the item to sale or claim it back.
        return queuePayout("refund-" + listing.id(), buyerId, buyerName, listing.price(), "REFUND")
                .thenCompose(ignored -> {
                    if (listing.expiresAt() <= now) {
                        return store.recoverPaidAsExpired(listing.id(), buyerId)
                                .thenCompose(changed -> Boolean.TRUE.equals(changed)
                                        ? ensureClaimForListing(listing, "EXPIRED")
                                        : CompletableFuture.completedFuture(null));
                    }
                    return store.recoverPaidAsActive(listing.id(), buyerId).thenApply(changed -> null);
                });
    }

    /** ACTIVE -> EXPIRED for every due listing, each with an idempotent seller claim. */
    private CompletableFuture<Void> expireDue(long now) {
        return expireBatch(now);
    }

    private CompletableFuture<Void> expireBatch(long now) {
        return store.listExpiredActive(now, 100).thenCompose(list -> {
            if (list.isEmpty()) {
                return CompletableFuture.completedFuture(null);
            }
            return forEachSequential(list, listing ->
                            store.expireListing(listing.id(), now).thenCompose(changed ->
                                    Boolean.TRUE.equals(changed)
                                            ? ensureClaimForListing(listing, "EXPIRED")
                                            : CompletableFuture.completedFuture(null)))
                    .thenCompose(ignored -> expireBatch(now));
        });
    }

    /** Creates any seller claim missing for an expired/cancelled/broken listing. */
    private CompletableFuture<Void> reconcileClaims() {
        return store.listClaimableWithoutClaim()
                .thenCompose(list -> forEachSequential(list, listing ->
                        ensureClaimForListing(listing, listing.status().name())));
    }

    private CompletableFuture<Void> ensureClaimForListing(AuctionListing listing, String reason) {
        return store.insertClaimIfAbsent(new AuctionClaim(
                listing.id(), listing.sellerId(), listing.sellerName(),
                listing.itemData(), reason, clock.getAsLong()));
    }

    /** Delivers due claims and queued payouts to every online player (silent sweep). */
    private void deliverOnline() {
        if (!active.get()) {
            return;
        }
        scheduler.executeGlobal(() -> {
            if (!active.get()) {
                return;
            }
            for (Player player : onlinePlayers.get()) {
                deliverForPlayer(player).exceptionally(error -> {
                    log("online delivery", error);
                    return null;
                });
            }
        });
    }

    // ---- browse ---------------------------------------------------------

    public CompletableFuture<BrowsePage> browse(int requestedPage) {
        long now = clock.getAsLong();
        return expireDue(now)
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> store.countBuyable(now))
                .thenCompose(total -> {
                    int totalPages = Math.max(1, (total + AuctionMenu.PAGE_SIZE - 1) / AuctionMenu.PAGE_SIZE);
                    int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
                    int offset = page * AuctionMenu.PAGE_SIZE;
                    return store.listActive(now, AuctionMenu.PAGE_SIZE, offset)
                            .thenApply(list -> new BrowsePage(page, totalPages, total, list, now));
                });
    }

    // ---- listing --------------------------------------------------------

    /** Lists the item in the seller's main hand. Call on the seller's entity thread. */
    public CompletableFuture<SellResult> sell(Player seller, double price) {
        Objects.requireNonNull(seller, "seller");
        if (!config.isValidPrice(price)) {
            return CompletableFuture.completedFuture(
                    new SellResult(SellOutcome.INVALID_PRICE, null, 0, "invalid price"));
        }
        UUID sellerId = seller.getUniqueId();
        String sellerName = AuctionStore.truncateName(seller.getName(), sellerId);
        ItemStack hand = seller.getInventory().getItemInMainHand();
        if (hand == null || hand.isEmpty() || hand.getAmount() <= 0) {
            return CompletableFuture.completedFuture(new SellResult(SellOutcome.NO_ITEM, null, 0, null));
        }
        String itemData;
        try {
            itemData = ItemCodec.encode(hand);
        } catch (RuntimeException ex) {
            logger.log(Level.WARNING, "auctionhouse: cannot serialize held item for " + sellerName, ex);
            return CompletableFuture.completedFuture(new SellResult(SellOutcome.ERROR, null, 0, ex.getMessage()));
        }
        int amount = hand.getAmount();
        long now = clock.getAsLong();
        long expiresAt = now + config.durationMillis();
        double fee = config.feeFor(price);
        String id = UUID.randomUUID().toString();
        AuctionListing pending = new AuctionListing(
                id, sellerId, sellerName, itemData, price, fee, now, expiresAt,
                ListingStatus.PENDING, null, null, null);

        CompletableFuture<SellResult> result = new CompletableFuture<>();
        store.countActiveListings(sellerId, clock.getAsLong()).whenComplete((count, countError) -> {
            if (countError != null) {
                log("sell count", countError);
                result.complete(new SellResult(SellOutcome.ERROR, null, fee, "count failed"));
                return;
            }
            if (count >= config.maxListingsPerPlayer()) {
                result.complete(new SellResult(SellOutcome.MAX_LISTINGS, null, fee, null));
                return;
            }
            chargeListingFee(sellerId, sellerName, fee).whenComplete((charged, feeError) -> {
                if (feeError != null) {
                    log("sell fee", feeError);
                    result.complete(new SellResult(SellOutcome.ERROR, null, fee, "fee failed"));
                    return;
                }
                if (!Boolean.TRUE.equals(charged)) {
                    result.complete(new SellResult(SellOutcome.INSUFFICIENT_FEE, null, fee, null));
                    return;
                }
                store.insertListing(pending).whenComplete((ignored, insertError) -> {
                    if (insertError != null) {
                        log("sell insert", insertError);
                        refundListingFee(sellerId, sellerName, fee, id).whenComplete((v, refundError) ->
                                result.complete(new SellResult(SellOutcome.ERROR, null, fee, "insert failed")));
                        return;
                    }
                    // Only now, on the entity thread, remove the item from the hand.
                    // If removal fails, the reserved row is dropped and the fee refunded.
                    runOnEntity(seller,
                            () -> takeHandAndActivate(seller, pending, amount, itemData, result),
                            () -> abandonListing(pending, result));
                });
            });
        });
        return result;
    }

    private CompletableFuture<Boolean> chargeListingFee(UUID sellerId, String sellerName, double fee) {
        if (fee <= 0) {
            return CompletableFuture.completedFuture(true);
        }
        return safeWithdraw(sellerId, sellerName, fee);
    }

    private CompletableFuture<Void> refundListingFee(UUID sellerId, String sellerName, double fee, String listingId) {
        if (fee <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        return safeDeposit(sellerId, sellerName, fee)
                .handle((ok, error) -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: fee refund deposit failed for " + sellerName, error);
                    }
                    return error == null && Boolean.TRUE.equals(ok);
                })
                .thenCompose(refunded -> Boolean.TRUE.equals(refunded)
                        ? CompletableFuture.completedFuture(null)
                        : queuePayout("fee-" + listingId, sellerId, sellerName, fee, "LISTING_FEE"));
    }

    private void takeHandAndActivate(
            Player seller, AuctionListing pending, int amount, String itemData, CompletableFuture<SellResult> result) {
        ItemStack current = seller.getInventory().getItemInMainHand();
        boolean matches;
        try {
            ItemStack original = ItemCodec.decode(itemData);
            matches = current != null && !current.isEmpty() && current.getAmount() >= amount
                    && current.isSimilar(original);
        } catch (RuntimeException ex) {
            matches = false;
        }
        if (!matches) {
            abandonListing(pending, result);
            return;
        }
        int left = current.getAmount() - amount;
        if (left <= 0) {
            seller.getInventory().setItemInMainHand(null);
        } else {
            ItemStack remainder = current.clone();
            remainder.setAmount(left);
            seller.getInventory().setItemInMainHand(remainder);
        }
        store.activateListing(pending.id()).whenComplete((changed, error) -> {
            if (error != null || !Boolean.TRUE.equals(changed)) {
                if (error != null) {
                    log("sell activate", error);
                }
                // The item already left the hand: persist it as a claim for the seller
                // so it can never vanish, and return the fee.
                ensureClaimForListing(pending, "LISTING_FAILED")
                        .thenCompose(ignored -> refundListingFee(
                                pending.sellerId(), pending.sellerName(), pending.fee(), pending.id()))
                        .whenComplete((ignored, claimError) -> {
                            if (claimError != null) {
                                log("sell activation claim", claimError);
                            }
                            result.complete(new SellResult(SellOutcome.ERROR, null, pending.fee(), "activation failed"));
                        });
                return;
            }
            AuctionListing active = new AuctionListing(
                    pending.id(), pending.sellerId(), pending.sellerName(), pending.itemData(),
                    pending.price(), pending.fee(), pending.createdAt(), pending.expiresAt(),
                    ListingStatus.ACTIVE, null, null, null);
            result.complete(new SellResult(SellOutcome.LISTED, active, pending.fee(), null));
        });
    }

    private void abandonListing(AuctionListing pending, CompletableFuture<SellResult> result) {
        store.deletePending(pending.id()).handle((deleted, error) -> {
            if (error != null) {
                log("sell abandon", error);
            }
            return null;
        }).thenCompose(ignored -> refundListingFee(
                        pending.sellerId(), pending.sellerName(), pending.fee(), pending.id()))
                .whenComplete((ignored, refundError) -> {
                    if (refundError != null) {
                        log("sell abandon refund", refundError);
                    }
                    result.complete(new SellResult(SellOutcome.ITEM_MISSING, null, pending.fee(), null));
                });
    }

    // ---- purchase -------------------------------------------------------

    public CompletableFuture<BuyResult> buy(Player buyer, String listingId) {
        Objects.requireNonNull(buyer, "buyer");
        Objects.requireNonNull(listingId, "listingId");
        UUID buyerId = buyer.getUniqueId();
        String buyerName = AuctionStore.truncateName(buyer.getName(), buyerId);
        CompletableFuture<BuyResult> result = new CompletableFuture<>();
        long now = clock.getAsLong();
        store.findListing(listingId).whenComplete((found, error) -> {
            if (error != null) {
                log("buy find", error);
                result.complete(new BuyResult(BuyOutcome.ERROR, null, 0, "lookup failed"));
                return;
            }
            if (found.isEmpty()) {
                result.complete(new BuyResult(BuyOutcome.NOT_FOUND, null, 0, null));
                return;
            }
            AuctionListing listing = found.get();
            if (listing.sellerId().equals(buyerId)) {
                result.complete(new BuyResult(BuyOutcome.OWN_LISTING, listing, listing.price(), null));
                return;
            }
            if (listing.status() == ListingStatus.EXPIRED) {
                result.complete(new BuyResult(BuyOutcome.EXPIRED, listing, listing.price(), null));
                return;
            }
            if (listing.status() != ListingStatus.ACTIVE) {
                result.complete(new BuyResult(BuyOutcome.UNAVAILABLE, listing, listing.price(), null));
                return;
            }
            if (listing.expiresAt() <= now) {
                expireListingAndClaim(listing, now).whenComplete((ignored, expireError) ->
                        result.complete(new BuyResult(BuyOutcome.EXPIRED, listing, listing.price(), null)));
                return;
            }
            runOnEntity(buyer,
                    () -> precheckAndPurchase(buyer, listing, buyerId, buyerName, result),
                    () -> result.complete(new BuyResult(BuyOutcome.UNAVAILABLE, listing, listing.price(), null)));
        });
        return result;
    }

    private void precheckAndPurchase(
            Player buyer, AuctionListing listing, UUID buyerId, String buyerName,
            CompletableFuture<BuyResult> result) {
        ItemStack item;
        try {
            item = ItemCodec.decode(listing.itemData());
        } catch (RuntimeException ex) {
            store.markBrokenActive(listing.id())
                    .thenCompose(changed -> Boolean.TRUE.equals(changed)
                            ? ensureClaimForListing(listing, "BROKEN")
                            : CompletableFuture.completedFuture(null))
                    .whenComplete((ignored, error) -> {
                        if (error != null) {
                            log("buy corrupt listing", error);
                        }
                        result.complete(new BuyResult(BuyOutcome.ITEM_CORRUPT, listing, listing.price(), ex.getMessage()));
                    });
            return;
        }
        if (!InventoryUtil.canFit(buyer.getInventory(), item)) {
            result.complete(new BuyResult(BuyOutcome.INVENTORY_FULL, listing, listing.price(), null));
            return;
        }
        long now = clock.getAsLong();
        // Atomic winner selection: only one buyer can turn ACTIVE into RESERVED.
        store.claimForBuyer(listing.id(), buyerId, buyerName, now).whenComplete((claimed, claimError) -> {
            if (claimError != null) {
                log("buy claim", claimError);
                result.complete(new BuyResult(BuyOutcome.ERROR, listing, listing.price(), "claim failed"));
                return;
            }
            if (!Boolean.TRUE.equals(claimed)) {
                store.findListing(listing.id()).whenComplete((latest, findError) -> {
                    BuyOutcome outcome = findError != null
                            ? BuyOutcome.UNAVAILABLE
                            : latest.map(l -> l.status() == ListingStatus.EXPIRED
                                    ? BuyOutcome.EXPIRED : BuyOutcome.UNAVAILABLE)
                                    .orElse(BuyOutcome.UNAVAILABLE);
                    result.complete(new BuyResult(outcome, latest.orElse(listing), listing.price(), null));
                });
                return;
            }
            // Money is withdrawn only after the listing claim was won.
            safeWithdraw(buyerId, buyerName, listing.price()).whenComplete((withdrawn, withdrawError) -> {
                if (withdrawError != null || !Boolean.TRUE.equals(withdrawn)) {
                    store.revertReserved(listing.id(), buyerId).whenComplete((reverted, revertError) -> {
                        if (revertError != null) {
                            log("buy revert reserved", revertError);
                        }
                        if (withdrawError != null) {
                            log("buy withdraw", withdrawError);
                            result.complete(new BuyResult(BuyOutcome.ERROR, listing, listing.price(), "withdraw failed"));
                        } else {
                            result.complete(new BuyResult(
                                    BuyOutcome.INSUFFICIENT_FUNDS, listing, listing.price(), null));
                        }
                    });
                    return;
                }
                store.markPaid(listing.id(), buyerId, clock.getAsLong()).whenComplete((paid, paidError) -> {
                    if (paidError != null || !Boolean.TRUE.equals(paid)) {
                        if (paidError != null) {
                            log("buy mark paid", paidError);
                        }
                        refundBuyer(listing, buyerId, buyerName, "refund-" + listing.id())
                                .thenCompose(ignored -> store.revertReserved(listing.id(), buyerId))
                                .whenComplete((ignored, error) ->
                                        result.complete(new BuyResult(
                                                BuyOutcome.ERROR, listing, listing.price(), "mark paid failed")));
                        return;
                    }
                    deliverPurchase(buyer, listing, buyerId, buyerName, result);
                });
            });
        });
    }

    private void deliverPurchase(
            Player buyer, AuctionListing listing, UUID buyerId, String buyerName,
            CompletableFuture<BuyResult> result) {
        runOnEntity(buyer, () -> {
            ItemStack item;
            try {
                item = ItemCodec.decode(listing.itemData());
            } catch (RuntimeException ex) {
                refundBuyer(listing, buyerId, buyerName, "refund-" + listing.id())
                        .thenCompose(ignored -> store.markBrokenPaid(listing.id(), buyerId))
                        .thenCompose(changed -> Boolean.TRUE.equals(changed)
                                ? ensureClaimForListing(listing, "BROKEN")
                                : CompletableFuture.completedFuture(null))
                        .whenComplete((ignored, error) -> {
                            if (error != null) {
                                log("buy broken delivery", error);
                            }
                            result.complete(new BuyResult(
                                    BuyOutcome.ITEM_CORRUPT, listing, listing.price(), ex.getMessage()));
                        });
                return;
            }
            boolean granted;
            try {
                granted = InventoryUtil.grant(buyer.getInventory(), item);
            } catch (RuntimeException ex) {
                log("buy grant", ex);
                granted = false;
            }
            if (!granted) {
                deliveryFailed(listing, buyerId, buyerName, result, BuyOutcome.INVENTORY_FULL);
                return;
            }
            store.markSold(listing.id(), buyerId, clock.getAsLong()).whenComplete((sold, soldError) -> {
                if (soldError != null) {
                    log("buy mark sold", soldError);
                } else if (!Boolean.TRUE.equals(sold)) {
                    logger.warning("auctionhouse: listing " + listing.id()
                            + " delivered to buyer but could not be marked SOLD");
                }
                payoutSeller(listing).whenComplete((ignored, payoutError) -> {
                    if (payoutError != null) {
                        log("buy seller payout", payoutError);
                    }
                    result.complete(new BuyResult(BuyOutcome.BOUGHT, listing, listing.price(), null));
                });
            });
        }, () -> deliveryFailed(listing, buyerId, buyerName, result, BuyOutcome.DELIVERY_FAILED));
    }

    private void deliveryFailed(
            AuctionListing listing, UUID buyerId, String buyerName,
            CompletableFuture<BuyResult> result, BuyOutcome outcome) {
        // Refund first, then put the listing back to ACTIVE; if the refund cannot be
        // credited it is queued in the database payout table.
        refundBuyer(listing, buyerId, buyerName, "refund-" + listing.id())
                .thenCompose(ignored -> store.revertPaid(listing.id(), buyerId))
                .whenComplete((ignored, error) -> {
                    if (error != null) {
                        log("buy delivery failure", error);
                    }
                    result.complete(new BuyResult(outcome, listing, listing.price(), null));
                });
    }

    private CompletableFuture<Void> refundBuyer(
            AuctionListing listing, UUID buyerId, String buyerName, String payoutId) {
        if (listing.price() <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        return safeDeposit(buyerId, buyerName, listing.price())
                .handle((ok, error) -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: buyer refund failed for " + buyerName, error);
                    }
                    return error == null && Boolean.TRUE.equals(ok);
                })
                .thenCompose(refunded -> Boolean.TRUE.equals(refunded)
                        ? CompletableFuture.completedFuture(null)
                        : queuePayout(payoutId, buyerId, buyerName, listing.price(), "REFUND"));
    }

    private CompletableFuture<Void> payoutSeller(AuctionListing listing) {
        if (listing.price() <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        return safeDeposit(listing.sellerId(), listing.sellerName(), listing.price())
                .handle((ok, error) -> {
                    if (error != null) {
                        logger.log(Level.WARNING,
                                "auctionhouse: seller payout failed for " + listing.sellerName() + ", queueing", error);
                    }
                    return error == null && Boolean.TRUE.equals(ok);
                })
                .thenCompose(paid -> Boolean.TRUE.equals(paid)
                        ? CompletableFuture.completedFuture(null)
                        : queuePayout("sale-" + listing.id(),
                                listing.sellerId(), listing.sellerName(), listing.price(), "SALE"));
    }

    private CompletableFuture<Void> expireListingAndClaim(AuctionListing listing, long now) {
        return store.expireListing(listing.id(), now).thenCompose(changed ->
                Boolean.TRUE.equals(changed)
                        ? ensureClaimForListing(listing, "EXPIRED")
                        : CompletableFuture.completedFuture(null));
    }

    // ---- cancellation ---------------------------------------------------

    public CompletableFuture<CancelResult> cancel(Player seller, String listingId) {
        Objects.requireNonNull(seller, "seller");
        Objects.requireNonNull(listingId, "listingId");
        UUID sellerId = seller.getUniqueId();
        CompletableFuture<CancelResult> result = new CompletableFuture<>();
        store.findListing(listingId).whenComplete((found, error) -> {
            if (error != null) {
                log("cancel find", error);
                result.complete(new CancelResult(CancelOutcome.ERROR, null, false));
                return;
            }
            if (found.isEmpty()) {
                result.complete(new CancelResult(CancelOutcome.NOT_FOUND, null, false));
                return;
            }
            AuctionListing listing = found.get();
            if (!listing.sellerId().equals(sellerId)) {
                result.complete(new CancelResult(CancelOutcome.NOT_OWNER, listing, false));
                return;
            }
            // Conditional ACTIVE -> CANCELLED: a sold listing cannot be cancelled.
            store.cancelListing(listing.id(), sellerId).whenComplete((changed, cancelError) -> {
                if (cancelError != null) {
                    log("cancel update", cancelError);
                    result.complete(new CancelResult(CancelOutcome.ERROR, listing, false));
                    return;
                }
                if (!Boolean.TRUE.equals(changed)) {
                    store.findListing(listing.id()).whenComplete((latest, findError) ->
                            result.complete(new CancelResult(CancelOutcome.NOT_ACTIVE, latest.orElse(listing), false)));
                    return;
                }
                ensureClaimForListing(listing, "CANCELLED").whenComplete((ignored, claimError) -> {
                    if (claimError != null) {
                        log("cancel claim", claimError);
                        result.complete(new CancelResult(CancelOutcome.CANCELLED, listing, false));
                        return;
                    }
                    deliverCancelClaim(seller, listing, result);
                });
            });
        });
        return result;
    }

    private void deliverCancelClaim(Player seller, AuctionListing listing, CompletableFuture<CancelResult> result) {
        runOnEntity(seller, () -> {
            ItemStack item;
            try {
                item = ItemCodec.decode(listing.itemData());
            } catch (RuntimeException ex) {
                result.complete(new CancelResult(CancelOutcome.CANCELLED, listing, false));
                return;
            }
            if (!InventoryUtil.grant(seller.getInventory(), item)) {
                result.complete(new CancelResult(CancelOutcome.CANCELLED, listing, false));
                return;
            }
            store.deleteClaim(listing.id()).whenComplete((deleted, error) -> {
                if (error != null) {
                    log("cancel delete claim", error);
                }
                result.complete(new CancelResult(CancelOutcome.CANCELLED, listing, true));
            });
        }, () -> result.complete(new CancelResult(CancelOutcome.CANCELLED, listing, false)));
    }

    // ---- claims and queued payouts --------------------------------------

    /** Expires due listings, repairs claims and delivers this player's due items and payouts. */
    public CompletableFuture<ClaimResult> claims(Player player) {
        Objects.requireNonNull(player, "player");
        long now = clock.getAsLong();
        return flushMemoryPayouts()
                .thenCompose(ignored -> expireDue(now))
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> deliverForPlayer(player));
    }

    /** Delivers this player's stored claims and queued payouts without sweeping the world first. */
    public CompletableFuture<ClaimResult> deliverForPlayer(Player player) {
        Objects.requireNonNull(player, "player");
        UUID ownerId = player.getUniqueId();
        String ownerName = AuctionStore.truncateName(player.getName(), ownerId);
        CompletableFuture<ClaimResult> result = new CompletableFuture<>();
        store.claimsForOwner(ownerId).whenComplete((claims, claimsError) -> {
            if (claimsError != null) {
                log("claims query", claimsError);
                result.complete(new ClaimResult(0, 0, 0, 0, true));
                return;
            }
            int total = claims.size();
            Runnable grantTask = () -> {
                int delivered = 0;
                List<String> deliveredIds = new ArrayList<>();
                for (AuctionClaim claim : claims) {
                    ItemStack item;
                    try {
                        item = ItemCodec.decode(claim.itemData());
                    } catch (RuntimeException ex) {
                        logger.warning("auctionhouse: claim " + claim.id()
                                + " item cannot be decoded; keeping it in storage");
                        continue;
                    }
                    if (InventoryUtil.grant(player.getInventory(), item)) {
                        delivered++;
                        deliveredIds.add(claim.id());
                    }
                }
                int deliveredCount = delivered;
                int remaining = Math.max(0, total - deliveredCount);
                forEachSequential(deliveredIds, id -> store.deleteClaim(id)
                                .handle((deleted, error) -> {
                                    if (error != null) {
                                        log("claim delete", error);
                                    }
                                    return null;
                                }).thenApply(ignored -> null))
                        .thenCompose(ignored -> deliverPayouts(player, ownerId, ownerName))
                        .whenComplete((batch, payoutError) -> {
                            if (payoutError != null) {
                                log("claims payouts", payoutError);
                            }
                            int paid = batch == null ? 0 : batch.paidCount();
                            double totalPaid = batch == null ? 0 : batch.total();
                            result.complete(new ClaimResult(deliveredCount, remaining, paid, totalPaid, false));
                        });
            };
            runOnEntity(player, grantTask, () -> deliverPayouts(player, ownerId, ownerName)
                    .whenComplete((batch, payoutError) -> {
                        if (payoutError != null) {
                            log("claims payouts", payoutError);
                        }
                        int paid = batch == null ? 0 : batch.paidCount();
                        double totalPaid = batch == null ? 0 : batch.total();
                        result.complete(new ClaimResult(0, total, paid, totalPaid, false));
                    }));
        });
        return result;
    }

    private CompletableFuture<PayoutBatch> deliverPayouts(Player player, UUID ownerId, String ownerName) {
        return store.payoutsForOwner(ownerId).thenCompose(payouts -> {
            int[] paidCount = {0};
            double[] paidTotal = {0};
            CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
            for (AuctionPayout payout : payouts) {
                chain = chain.thenCompose(ignored -> safeDeposit(ownerId, ownerName, payout.amount())
                        .handle((ok, error) -> {
                            if (error != null) {
                                logger.log(Level.WARNING, "auctionhouse: queued payout failed for "
                                        + ownerName + " (" + payout.id() + ")", error);
                            }
                            return error == null && Boolean.TRUE.equals(ok);
                        })
                        .thenCompose(paid -> {
                            if (!Boolean.TRUE.equals(paid)) {
                                return CompletableFuture.completedFuture(null);
                            }
                            paidCount[0]++;
                            paidTotal[0] += payout.amount();
                            return store.deletePayout(payout.id())
                                    .handle((deleted, error) -> {
                                        if (error != null || !Boolean.TRUE.equals(deleted)) {
                                            if (error != null) {
                                                log("payout delete", error);
                                            } else {
                                                logger.warning("auctionhouse: paid payout " + payout.id()
                                                        + " could not be removed from the queue");
                                            }
                                        }
                                        return null;
                                    });
                        }));
            }
            return chain.thenApply(ignored -> new PayoutBatch(paidCount[0], paidTotal[0]));
        });
    }

    private CompletableFuture<Void> queuePayout(String payoutId, UUID ownerId, String ownerName,
            double amount, String reason) {
        if (amount <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        AuctionPayout payout = new AuctionPayout(
                payoutId, ownerId, AuctionStore.truncateName(ownerName, ownerId), amount, reason, clock.getAsLong());
        return store.insertPayoutIfAbsent(payout).handle((ignored, error) -> {
            if (error != null) {
                logger.log(Level.SEVERE, "auctionhouse: could not persist payout " + payoutId
                        + " for " + ownerName + "; keeping it in memory for the next sweep", error);
                unqueuedPayouts.add(payout);
            }
            return null;
        });
    }

    private CompletableFuture<Void> flushMemoryPayouts() {
        if (unqueuedPayouts.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<AuctionPayout> pending = new ArrayList<>(unqueuedPayouts);
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (AuctionPayout payout : pending) {
            chain = chain.thenCompose(ignored -> store.insertPayoutIfAbsent(payout)
                    .handle((v, error) -> {
                        if (error == null) {
                            unqueuedPayouts.remove(payout);
                        }
                        return null;
                    }));
        }
        return chain;
    }

    // ---- shared helpers -------------------------------------------------

    private <T> CompletableFuture<Void> forEachSequential(List<T> items, Function<T, CompletableFuture<Void>> action) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (T item : items) {
            chain = chain.thenCompose(ignored -> action.apply(item));
        }
        return chain;
    }

    /**
     * Runs {@code task} on the player's entity thread, or calls {@code retired}
     * when the entity is gone, the auction house is disabled, or the scheduler
     * refuses the task. Exactly one of them runs.
     */
    private void runOnEntity(Player player, Runnable task, Runnable retired) {
        if (!active.get()) {
            retired.run();
            return;
        }
        boolean scheduled;
        try {
            scheduled = scheduler.executeForEntity(player, () -> {
                if (!active.get()) {
                    retired.run();
                    return;
                }
                try {
                    task.run();
                } catch (Throwable ex) {
                    logger.log(Level.WARNING, "auctionhouse: entity task failed", ex);
                    retired.run();
                }
            });
        } catch (Throwable ex) {
            logger.log(Level.WARNING, "auctionhouse: could not schedule entity task", ex);
            retired.run();
            return;
        }
        if (!scheduled) {
            retired.run();
        }
    }

    private CompletableFuture<Boolean> safeWithdraw(UUID account, String name, double amount) {
        try {
            CompletableFuture<Boolean> future = economy.withdraw(account, name, amount);
            return future == null
                    ? CompletableFuture.failedFuture(new IllegalStateException("economy returned no result"))
                    : future;
        } catch (Throwable ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }

    private CompletableFuture<Boolean> safeDeposit(UUID account, String name, double amount) {
        try {
            CompletableFuture<Boolean> future = economy.deposit(account, name, amount);
            return future == null
                    ? CompletableFuture.failedFuture(new IllegalStateException("economy returned no result"))
                    : future;
        } catch (Throwable ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }

    private void log(String action, Throwable error) {
        logger.log(Level.WARNING, "auctionhouse: " + action + " failed", error);
    }
}
