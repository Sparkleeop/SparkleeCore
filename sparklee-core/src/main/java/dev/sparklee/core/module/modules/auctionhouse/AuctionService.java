package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.module.modules.economy.MoneyProvider;
import dev.sparklee.core.text.Messages;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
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
 * Auction house business logic for Paper and Folia.
 *
 * <p>Database and economy calls stay async; every inventory read/write and
 * GUI open is scheduled on the player's entity thread. Only plain values cross
 * threads: listed items are Base64 YAML text, and decoded copies are used again
 * on the entity thread. Money moves only after a conditional listing claim has
 * been won, failed deliveries refund the buyer and restore the listing, and
 * payouts/claims that cannot be delivered right away stay in the database
 * tagged with their currency. Claims and payouts that cannot be delivered right
 * away stay in the database; a per-service in-flight guard plus the durable
 * settlement marker ensure each row is delivered at most once on this server.
 */
public final class AuctionService {

    public static final UUID SYSTEM_ID = new UUID(0L, 0L);
    public static final String ADMIN_PERMISSION = "sparklee.auctionhouse.admin";
    public static final int PAGE_SIZE = 45;

    public enum SellOutcome {
        LISTED, INVALID_PRICE, NO_ITEM, MAX_LISTINGS, SERVER_FULL, INSUFFICIENT_FEE,
        CURRENCY_UNAVAILABLE, BLACKLISTED, ITEM_MISSING, ERROR
    }

    public record SellResult(
            SellOutcome outcome, AuctionListing listing, double fee, String error, String currencyId) {
        public SellResult(SellOutcome outcome, AuctionListing listing, double fee, String error) {
            this(outcome, listing, fee, error,
                    listing == null ? null : listing.currencyId());
        }
    }

    public enum BuyOutcome {
        BOUGHT, NOT_FOUND, OWN_LISTING, EXPIRED, UNAVAILABLE, CURRENCY_UNAVAILABLE, INVENTORY_FULL,
        INSUFFICIENT_FUNDS, ITEM_CORRUPT, DELIVERY_FAILED, ERROR
    }

    public record BuyResult(BuyOutcome outcome, AuctionListing listing, double price, String error) {
    }

    public enum CancelOutcome { CANCELLED, NOT_FOUND, NOT_OWNER, NOT_ACTIVE, ERROR }

    public record CancelResult(CancelOutcome outcome, AuctionListing listing, boolean delivered) {
    }

    public record ClaimResult(
            int delivered, int remaining, int payoutsPaid, double payoutTotal, boolean error,
            java.util.Map<String, Double> payoutsByCurrency) {
        public ClaimResult(int delivered, int remaining, int payoutsPaid, double payoutTotal, boolean error) {
            this(delivered, remaining, payoutsPaid, payoutTotal, error, java.util.Map.of());
        }

        public ClaimResult {
            payoutsByCurrency = payoutsByCurrency == null ? java.util.Map.of() : java.util.Map.copyOf(payoutsByCurrency);
        }
    }

    public record BrowsePage(int page, int totalPages, int totalListings, List<AuctionListing> listings, long now) {
    }

    public record ClaimsView(List<AuctionClaim> claims, List<AuctionPayout> payouts, long now) {
    }

    public record HistoryPage(int page, int totalPages, int total, List<AuctionListing> listings) {
    }

    public record LogPage(int page, int totalPages, int total, List<AuctionLogEntry> entries) {
    }

    public record ArchivePage(int page, int totalPages, int total, List<AuctionArchive> entries) {
    }

    public enum AdminOutcome {
        CANCELLED, DELETED, RECOVERED, NOT_FOUND, NOT_ACTIVE, NOT_ALLOWED, ALREADY_CLAIMABLE, ERROR
    }

    public record AdminResult(AdminOutcome outcome, AuctionListing listing, AuctionArchive archive, String error) {
    }

    private record PayoutBatch(int paidCount, double total, java.util.Map<String, Double> byCurrency) {
    }

    private final AuctionStore store;
    private final CurrencyRegistry currencies;
    private final SparkleeScheduler scheduler;
    private final AuctionHouseConfig config;
    private final Logger logger;
    private final LongSupplier clock;
    private final Supplier<Collection<? extends Player>> onlinePlayers;
    private final WebhookNotifier webhook;
    private final ActionBarAnnouncer announcer;
    private final Messages messages;
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final ConcurrentLinkedQueue<AuctionPayout> unqueuedPayouts = new ConcurrentLinkedQueue<>();
    private final Set<String> claimsInFlight = ConcurrentHashMap.newKeySet();
    private final Set<String> payoutsInFlight = ConcurrentHashMap.newKeySet();
    private final Set<String> blockedPayouts = ConcurrentHashMap.newKeySet();

    public AuctionService(
            AuctionStore store,
            MoneyProvider economy,
            SparkleeScheduler scheduler,
            AuctionHouseConfig config,
            Logger logger) {
        this(store, CurrencyRegistry.single(economy, config), scheduler, config, logger,
                System::currentTimeMillis,
                () -> Bukkit.getServer() == null ? List.of() : Bukkit.getOnlinePlayers(), null, null, null);
    }

    /** Legacy test seam with injectable clock/online-player source and one shared provider. */
    AuctionService(
            AuctionStore store,
            MoneyProvider economy,
            SparkleeScheduler scheduler,
            AuctionHouseConfig config,
            Logger logger,
            LongSupplier clock,
            Supplier<Collection<? extends Player>> onlinePlayers) {
        this(store, CurrencyRegistry.single(economy, config), scheduler, config, logger, clock, onlinePlayers, null, null, null);
    }

    public AuctionService(
            AuctionStore store,
            CurrencyRegistry currencies,
            SparkleeScheduler scheduler,
            AuctionHouseConfig config,
            Logger logger) {
        this(store, currencies, scheduler, config, logger, System::currentTimeMillis,
                () -> Bukkit.getServer() == null ? List.of() : Bukkit.getOnlinePlayers(), null, null, null);
    }

    public AuctionService(
            AuctionStore store,
            CurrencyRegistry currencies,
            SparkleeScheduler scheduler,
            AuctionHouseConfig config,
            Logger logger,
            LongSupplier clock,
            Supplier<Collection<? extends Player>> onlinePlayers,
            WebhookNotifier webhook,
            ActionBarAnnouncer announcer,
            Messages messages) {
        this.store = Objects.requireNonNull(store, "store");
        this.currencies = Objects.requireNonNull(currencies, "currencies");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.config = Objects.requireNonNull(config, "config");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.onlinePlayers = Objects.requireNonNull(onlinePlayers, "onlinePlayers");
        this.webhook = webhook;
        this.announcer = announcer;
        this.messages = messages;
    }

    public AuctionStore store() { return store; }
    public AuctionHouseConfig config() { return config; }
    public CurrencyRegistry currencies() { return currencies; }
    /** Current time from the service clock; use for GUI rendering so tests and prod agree. */
    public long now() { return clock.getAsLong(); }

    public boolean isActive() { return active.get(); }

    public void deactivate() { active.set(false); }

    public String format(double amount) {
        return currencies.defaultWallet().format(amount);
    }

    public String format(double amount, String currencyId) {
        CurrencyWallet wallet = currencies.walletOrDefault(currencyId);
        return wallet.format(amount);
    }

    public String format(CurrencyWallet wallet, double amount) {
        return (wallet == null ? currencies.defaultWallet() : wallet).format(amount);
    }

    public String formatExact(double amount, String currencyId) {
        CurrencyWallet wallet = currencies.walletOrDefault(currencyId);
        return wallet.formatExact(amount);
    }

    public int listingLimitFor(Player player) {
        return config.listingLimitFor(player::hasPermission);
    }

    // ---- startup recovery and expiry ------------------------------------

    /** Local startup recovery: clean settled payout rows and repair rows left in flight by a previous run. */
    public CompletableFuture<Void> recover() {
        long now = clock.getAsLong();
        return store.ready()
                .thenCompose(ignored -> store.deleteSettledPayouts())
                .thenCompose(ignored -> flushMemoryPayouts())
                .thenCompose(ignored -> recoverInFlight(now))
                .thenCompose(ignored -> expireDue(now))
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> deliverOnline());
    }

    private CompletableFuture<Void> recoverInFlight(long now) {
        return store.listByStatus(ListingStatus.PENDING)
                .thenCompose(list -> forEachSequential(list, this::recoverPending))
                .thenCompose(ignored -> store.listByStatus(ListingStatus.RESERVED))
                .thenCompose(list -> forEachSequential(list, listing ->
                        store.recoverReservedAsActive(listing.id()).thenApply(changed -> null)))
                .thenCompose(ignored -> store.listByStatus(ListingStatus.PAID))
                .thenCompose(list -> forEachSequential(list, listing -> recoverPaid(listing, now)));
    }

    /** Periodic expiry sweep: clean settled payouts, expire listings, repair claims and deliver to online players. */
    public CompletableFuture<Void> sweep() {
        if (!active.get()) {
            return CompletableFuture.completedFuture(null);
        }
        long now = clock.getAsLong();
        return store.deleteSettledPayouts()
                .thenCompose(ignored -> flushMemoryPayouts())
                .thenCompose(ignored -> expireDue(now))
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> deliverOnline());
    }

    private CompletableFuture<Void> recoverPending(AuctionListing listing) {
        return store.recoverPendingAsCancelled(listing.id()).thenCompose(changed -> {
            if (!Boolean.TRUE.equals(changed)) {
                return CompletableFuture.completedFuture(null);
            }
            return ensureClaimForListing(listing, "CANCELLED")
                    .thenCompose(ignored -> refundListingFee(
                            listing.sellerId(), listing.sellerName(), listing.fee(), listing.id(), listing.currencyId()));
        });
    }

    private CompletableFuture<Void> recoverPaid(AuctionListing listing, long now) {
        UUID buyerId = listing.buyerId();
        if (buyerId == null) {
            return CompletableFuture.completedFuture(null);
        }
        String buyerName = listing.buyerName() == null
                ? AuctionStore.truncateName(null, buyerId) : listing.buyerName();
        return queuePayout("refund-" + listing.id(), buyerId, buyerName, listing.price(), "REFUND", listing.currencyId())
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

    private CompletableFuture<Void> expireDue(long now) {
        return expireBatch(now);
    }

    private CompletableFuture<Void> expireBatch(long now) {
        return store.listExpiredActive(now, 100).thenCompose(list -> {
            if (list.isEmpty()) {
                return CompletableFuture.completedFuture(null);
            }
            return forEachSequential(list, listing -> expireListingAndClaim(listing, now))
                    .thenCompose(ignored -> expireBatch(now));
        });
    }

    private CompletableFuture<Void> reconcileClaims() {
        return store.listClaimableWithoutClaim()
                .thenCompose(list -> forEachSequential(list, listing ->
                        ensureClaimForListing(listing, listing.status().name())));
    }

    private CompletableFuture<Void> expireListingAndClaim(AuctionListing listing, long now) {
        return store.expireListing(listing.id(), now).thenCompose(changed -> {
            if (!Boolean.TRUE.equals(changed)) {
                return CompletableFuture.completedFuture(null);
            }
            return ensureClaimForListing(listing, "EXPIRED")
                    .thenCompose(ignored -> addStats(listing.sellerId(), listing.sellerName(), listing.currencyId(),
                            new AuctionStore.StatsDelta(0, 0, 0, 0, 1, 0, 0)))
                    .thenCompose(ignored -> audit(SYSTEM_ID, "System", "EXPIRE", listing.id(),
                            "seller=" + listing.sellerName() + ";currency=" + listing.currencyId()))
                    .thenCompose(ignored -> notifyOwner("notify-expire-" + listing.id(), listing.sellerId(),
                            listing.sellerName(), "notify.expired", "item", listingName(listing)));
        });
    }

    private CompletableFuture<Void> ensureClaimForListing(AuctionListing listing, String reason) {
        long now = clock.getAsLong();
        AuctionClaim claim = new AuctionClaim(
                listing.id(), listing.sellerId(), listing.sellerName(), listing.itemData(), reason, now);
        AuctionArchive archive = new AuctionArchive(
                "claim-" + listing.id(), listing.id(), listing.sellerId(), listing.sellerName(),
                listing.itemData(), listing.currencyId(), reason, now);
        return store.insertClaimIfAbsent(claim)
                .thenCompose(ignored -> store.insertArchiveIfAbsent(archive));
    }

    private CompletableFuture<Void> deliverOnline() {
        if (!active.get()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> outer = new CompletableFuture<>();
        try {
            scheduler.executeGlobal(() -> {
                if (!active.get()) {
                    outer.complete(null);
                    return;
                }
                List<CompletableFuture<Void>> futures = new ArrayList<>();
                Collection<? extends Player> players = onlinePlayers.get();
                if (players != null) {
                    for (Player player : players) {
                        try {
                            futures.add(deliverForPlayer(player).thenApply(result -> null));
                        } catch (Throwable error) {
                            log("online delivery", error);
                        }
                    }
                }
                if (futures.isEmpty()) {
                    outer.complete(null);
                } else {
                    CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                            .whenComplete((ignored, error) -> outer.complete(null));
                }
            });
        } catch (Throwable error) {
            outer.complete(null);
        }
        return outer;
    }

    // ---- browse ---------------------------------------------------------

    public CompletableFuture<BrowsePage> browse(int requestedPage) {
        return browse(AuctionQuery.defaults(), requestedPage);
    }

    public CompletableFuture<BrowsePage> browse(AuctionQuery query, int requestedPage) {
        AuctionQuery effective = query == null ? AuctionQuery.defaults() : query;
        long now = clock.getAsLong();
        return expireDue(now)
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> store.countBuyable(effective, now))
                .thenCompose(total -> {
                    int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
                    int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
                    int offset = page * PAGE_SIZE;
                    return store.listActive(effective, now, PAGE_SIZE, offset)
                            .thenApply(list -> new BrowsePage(page, totalPages, total, list, now));
                });
    }

    public CompletableFuture<List<AuctionListing>> myItems(Player seller) {
        Objects.requireNonNull(seller, "seller");
        long now = clock.getAsLong();
        return expireDue(now)
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> store.listBySellerActive(seller.getUniqueId(), now));
    }

    public CompletableFuture<ClaimsView> claimsView(Player player) {
        Objects.requireNonNull(player, "player");
        UUID owner = player.getUniqueId();
        long now = clock.getAsLong();
        return flushMemoryPayouts()
                .thenCompose(ignored -> expireDue(now))
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> store.claimsForOwner(owner).thenCombine(
                        store.payoutsForOwner(owner), (claims, payouts) -> new ClaimsView(claims, payouts, now)));
    }

    public CompletableFuture<List<AuctionStatsRow>> stats(Player player) {
        Objects.requireNonNull(player, "player");
        return store.statsForPlayer(player.getUniqueId());
    }

    public CompletableFuture<HistoryPage> history(Player player, int requestedPage) {
        Objects.requireNonNull(player, "player");
        return store.countSoldForPlayer(player.getUniqueId()).thenCompose(total -> {
            int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
            int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
            return store.listSoldForPlayer(player.getUniqueId(), PAGE_SIZE, page * PAGE_SIZE)
                    .thenApply(list -> new HistoryPage(page, totalPages, total, list));
        });
    }

    public CompletableFuture<LogPage> logs(Player viewer, boolean admin, int requestedPage) {
        Objects.requireNonNull(viewer, "viewer");
        UUID filter = admin ? null : viewer.getUniqueId();
        return store.countLogs(filter).thenCompose(total -> {
            int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
            int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
            return store.listLogs(filter, PAGE_SIZE, page * PAGE_SIZE)
                    .thenApply(list -> new LogPage(page, totalPages, total, list));
        });
    }

    public CompletableFuture<ArchivePage> archivePage(int requestedPage) {
        return store.countArchive().thenCompose(total -> {
            int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
            int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
            return store.listArchive(PAGE_SIZE, page * PAGE_SIZE)
                    .thenApply(list -> new ArchivePage(page, totalPages, total, list));
        });
    }

    // ---- listing --------------------------------------------------------

    public CompletableFuture<SellResult> sell(Player seller, double price) {
        return sell(seller, price, config.defaultCurrency());
    }

    /** Lists the item in the seller's main hand in {@code currencyId}. Call on the seller's entity thread. */
    public CompletableFuture<SellResult> sell(Player seller, double price, String currencyId) {
        Objects.requireNonNull(seller, "seller");
        String currencyKey = currencyId == null || currencyId.isBlank()
                ? config.defaultCurrency() : currencyId.trim().toLowerCase(Locale.ROOT);
        CurrencyWallet wallet = currencies.wallet(currencyKey);
        if (wallet == null) {
            return CompletableFuture.completedFuture(new SellResult(
                    SellOutcome.CURRENCY_UNAVAILABLE, null, 0,
                    "currency '" + currencyKey + "' is not enabled", currencyKey));
        }
        if (!wallet.available()) {
            return CompletableFuture.completedFuture(new SellResult(
                    SellOutcome.CURRENCY_UNAVAILABLE, null, 0, wallet.unavailableReason(), currencyKey));
        }
        CurrencySettings currency = wallet.settings();
        if (!currency.isValidPrice(price)) {
            return CompletableFuture.completedFuture(new SellResult(
                    SellOutcome.INVALID_PRICE, null, 0, "invalid price", currencyKey));
        }
        UUID sellerId = seller.getUniqueId();
        String sellerName = AuctionStore.truncateName(seller.getName(), sellerId);
        ItemStack hand = seller.getInventory().getItemInMainHand();
        if (hand == null || hand.isEmpty() || hand.getAmount() <= 0) {
            return CompletableFuture.completedFuture(new SellResult(
                    SellOutcome.NO_ITEM, null, 0, null, currencyKey));
        }
        String itemData;
        try {
            itemData = ItemCodec.encode(hand);
        } catch (RuntimeException ex) {
            logger.log(Level.WARNING, "auctionhouse: cannot serialize held item for " + sellerName, ex);
            return CompletableFuture.completedFuture(new SellResult(
                    SellOutcome.ERROR, null, 0, ex.getMessage(), currencyKey));
        }
        AuctionItemInfo info = AuctionItemInfo.inspect(hand, config);
        var violation = ItemRules.violation(
                new ItemRules.ItemStackInfo(hand, itemData, info), config.blacklist(), config);
        if (violation.isPresent()) {
            return CompletableFuture.completedFuture(new SellResult(
                    SellOutcome.BLACKLISTED, null, 0, violation.get(), currencyKey));
        }
        int amount = hand.getAmount();
        long now = clock.getAsLong();
        long expiresAt = now + currency.durationMillis();
        double fee = currency.feeFor(price);
        double tax = currency.taxFor(price);
        String id = UUID.randomUUID().toString();
        AuctionListing pending = new AuctionListing(
                id, sellerId, sellerName, itemData, price, fee, now, expiresAt, ListingStatus.PENDING,
                null, null, null, currency.id(), tax, info.category(), info.searchText(), info.previewData(),
                info.rarity(), now);

        CompletableFuture<SellResult> result = new CompletableFuture<>();
        store.countActiveListings(sellerId, now).whenComplete((count, countError) -> {
            if (countError != null) {
                log("sell count", countError);
                result.complete(new SellResult(SellOutcome.ERROR, null, fee, "count failed", currencyKey));
                return;
            }
            int limit = config.listingLimitFor(seller::hasPermission);
            if (count >= limit) {
                result.complete(new SellResult(SellOutcome.MAX_LISTINGS, null, fee, String.valueOf(limit), currencyKey));
                return;
            }
            store.countAllListings(now).whenComplete((globalCount, globalError) -> {
                if (globalError != null) {
                    log("sell global count", globalError);
                    result.complete(new SellResult(SellOutcome.ERROR, null, fee, "count failed", currencyKey));
                    return;
                }
                if (config.globalMaxListings() > 0 && globalCount >= config.globalMaxListings()) {
                    result.complete(new SellResult(SellOutcome.SERVER_FULL, null, fee, null, currencyKey));
                    return;
                }
                chargeListingFee(wallet, sellerId, sellerName, fee).whenComplete((charged, feeError) -> {
                    if (feeError != null) {
                        log("sell fee", feeError);
                        result.complete(new SellResult(SellOutcome.ERROR, null, fee, "fee failed", currencyKey));
                        return;
                    }
                    if (!Boolean.TRUE.equals(charged)) {
                        result.complete(new SellResult(
                                SellOutcome.INSUFFICIENT_FEE, null, fee, null, currencyKey));
                        return;
                    }
                    store.insertListing(pending).whenComplete((ignored, insertError) -> {
                        if (insertError != null) {
                            log("sell insert", insertError);
                            refundListingFee(sellerId, sellerName, fee, id, currency.id())
                                    .whenComplete((v, refundError) ->
                                            result.complete(new SellResult(
                                                    SellOutcome.ERROR, null, fee, "insert failed", currencyKey)));
                            return;
                        }
                        runOnEntity(seller,
                                () -> takeHandAndActivate(seller, pending, amount, itemData, wallet, result),
                                () -> abandonListing(pending, wallet, result));
                    });
                });
            });
        });
        return result;
    }

    private CompletableFuture<Boolean> chargeListingFee(CurrencyWallet wallet, UUID sellerId, String sellerName, double fee) {
        if (fee <= 0) {
            return CompletableFuture.completedFuture(true);
        }
        return safeWithdraw(wallet, sellerId, sellerName, fee);
    }

    private CompletableFuture<Void> refundListingFee(
            UUID sellerId, String sellerName, double fee, String listingId, String currencyId) {
        if (fee <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        CurrencyWallet wallet = currencies.wallet(currencyId);
        if (wallet == null || !wallet.available()) {
            return queuePayout("fee-" + listingId, sellerId, sellerName, fee, "LISTING_FEE", currencyId);
        }
        return safeDeposit(wallet, sellerId, sellerName, fee)
                .handle((ok, error) -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: fee refund deposit failed for " + sellerName, error);
                    }
                    return error == null && Boolean.TRUE.equals(ok);
                })
                .thenCompose(refunded -> Boolean.TRUE.equals(refunded)
                        ? CompletableFuture.completedFuture(null)
                        : queuePayout("fee-" + listingId, sellerId, sellerName, fee, "LISTING_FEE", currencyId));
    }

    private void takeHandAndActivate(
            Player seller, AuctionListing pending, int amount, String itemData,
            CurrencyWallet wallet, CompletableFuture<SellResult> result) {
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
            abandonListing(pending, wallet, result);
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
        long now = clock.getAsLong();
        store.activateListing(pending.id(), now).whenComplete((changed, error) -> {
            if (error != null || !Boolean.TRUE.equals(changed)) {
                if (error != null) {
                    log("sell activate", error);
                }
                ensureClaimForListing(pending, "LISTING_FAILED")
                        .thenCompose(ignored -> refundListingFee(pending.sellerId(), pending.sellerName(),
                                pending.fee(), pending.id(), pending.currencyId()))
                        .whenComplete((ignored, claimError) -> {
                            if (claimError != null) {
                                log("sell activation claim", claimError);
                            }
                            result.complete(new SellResult(SellOutcome.ERROR, null, pending.fee(),
                                    "activation failed", pending.currencyId()));
                        });
                return;
            }
            AuctionListing active = pending.withActivated(now);
            afterListed(active, wallet).whenComplete((ignored, afterError) -> {
                if (afterError != null) {
                    log("sell after", afterError);
                }
                result.complete(new SellResult(SellOutcome.LISTED, active, pending.fee(), null, pending.currencyId()));
            });
        });
    }

    private CompletableFuture<Void> afterListed(AuctionListing listing, CurrencyWallet wallet) {
        String formatted = wallet.format(listing.price());
        return addStats(listing.sellerId(), listing.sellerName(), listing.currencyId(),
                        new AuctionStore.StatsDelta(1, 0, 0, 0, 0, 0, 0))
                .thenCompose(ignored -> audit(listing.sellerId(), listing.sellerName(), "LISTING",
                        listing.id(), "price=" + formatted + ";currency=" + listing.currencyId()))
                .thenCompose(ignored -> {
                    if (webhook != null) {
                        webhook.notifyListing(listing, formatted).exceptionally(error -> null);
                    }
                    if (announcer != null) {
                        announcer.announce("announce.listed",
                                "seller", listing.sellerName(), "price", formatted);
                    }
                    return CompletableFuture.completedFuture(null);
                });
    }

    private void abandonListing(AuctionListing pending, CurrencyWallet wallet, CompletableFuture<SellResult> result) {
        store.deletePending(pending.id()).handle((deleted, error) -> {
            if (error != null) {
                log("sell abandon", error);
            }
            return null;
        }).thenCompose(ignored -> refundListingFee(
                        pending.sellerId(), pending.sellerName(), pending.fee(), pending.id(), pending.currencyId()))
                .whenComplete((ignored, refundError) -> {
                    if (refundError != null) {
                        log("sell abandon refund", refundError);
                    }
                    result.complete(new SellResult(
                            SellOutcome.ITEM_MISSING, null, pending.fee(), null, pending.currencyId()));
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
            CurrencyWallet wallet = currencies.wallet(listing.currencyId());
            if (wallet == null || !wallet.available()) {
                result.complete(new BuyResult(BuyOutcome.CURRENCY_UNAVAILABLE, listing, listing.price(),
                        wallet == null ? "currency '" + listing.currencyId() + "' is not configured"
                                : wallet.unavailableReason()));
                return;
            }
            runOnEntity(buyer,
                    () -> precheckAndPurchase(buyer, listing, wallet, buyerId, buyerName, result),
                    () -> result.complete(new BuyResult(BuyOutcome.UNAVAILABLE, listing, listing.price(), null)));
        });
        return result;
    }

    private void precheckAndPurchase(
            Player buyer, AuctionListing listing, CurrencyWallet wallet, UUID buyerId, String buyerName,
            CompletableFuture<BuyResult> result) {
        ItemStack item;
        try {
            item = ItemCodec.decode(listing.itemData());
        } catch (RuntimeException ex) {
            store.markBrokenActive(listing.id())
                    .thenCompose(changed -> Boolean.TRUE.equals(changed)
                            ? ensureClaimForListing(listing, "BROKEN")
                                    .thenCompose(ignored -> notifyOwner("notify-broken-" + listing.id(),
                                            listing.sellerId(), listing.sellerName(), "notify.broken",
                                            "item", listingName(listing)))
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
            safeWithdraw(wallet, buyerId, buyerName, listing.price()).whenComplete((withdrawn, withdrawError) -> {
                if (withdrawError != null || !Boolean.TRUE.equals(withdrawn)) {
                    store.revertReserved(listing.id(), buyerId, clock.getAsLong()).whenComplete((reverted, revertError) -> {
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
                        refundBuyer(listing, wallet, buyerId, buyerName, "refund-" + listing.id())
                                .thenCompose(ignored -> store.revertReserved(listing.id(), buyerId, clock.getAsLong()))
                                .whenComplete((ignored, error) ->
                                        result.complete(new BuyResult(
                                                BuyOutcome.ERROR, listing, listing.price(), "mark paid failed")));
                        return;
                    }
                    deliverPurchase(buyer, listing, wallet, buyerId, buyerName, result);
                });
            });
        });
    }

    private void deliverPurchase(
            Player buyer, AuctionListing listing, CurrencyWallet wallet, UUID buyerId, String buyerName,
            CompletableFuture<BuyResult> result) {
        runOnEntity(buyer, () -> {
            ItemStack item;
            try {
                item = ItemCodec.decode(listing.itemData());
            } catch (RuntimeException ex) {
                refundBuyer(listing, wallet, buyerId, buyerName, "refund-" + listing.id())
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
                deliveryFailed(listing, wallet, buyerId, buyerName, result, BuyOutcome.INVENTORY_FULL);
                return;
            }
            long now = clock.getAsLong();
            markSoldWithRetry(listing.id(), buyerId, now).thenCompose(sold -> {
                if (Boolean.TRUE.equals(sold)) {
                    completePurchase(listing, wallet, buyerId, buyerName, now, result);
                    return CompletableFuture.completedFuture(null);
                }
                // Distinguish "our update succeeded but the result was lost" from a
                // genuine failure: only a SOLD row owned by this buyer counts.
                return store.findListing(listing.id())
                        .handle((found, findError) -> findError == null && found.isPresent()
                                && found.get().status() == ListingStatus.SOLD
                                && buyerId.equals(found.get().buyerId()))
                        .thenCompose(alreadySold -> {
                            if (Boolean.TRUE.equals(alreadySold)) {
                                completePurchase(listing, wallet, buyerId, buyerName, clock.getAsLong(), result);
                                return CompletableFuture.completedFuture(null);
                            }
                            // The row could not be marked SOLD after the item was
                            // granted. Roll the item back before refunding so recovery
                            // can never return both the item and the money.
                            boolean removed = false;
                            try {
                                removed = InventoryUtil.remove(buyer.getInventory(), item);
                            } catch (RuntimeException rollbackError) {
                                log("buy markSold rollback", rollbackError);
                            }
                            if (removed) {
                                // Queue (not instant-deposit) the refund: the deterministic
                                // id collapses recovery's own refund to a single payout.
                                return queuePayout("refund-" + listing.id(), buyerId, buyerName,
                                        listing.price(), "REFUND", listing.currencyId())
                                        .thenCompose(ignored -> store.revertPaid(
                                                listing.id(), buyerId, clock.getAsLong()))
                                        .whenComplete((reverted, revertError) -> {
                                            if (revertError != null) {
                                                log("buy markSold revert", revertError);
                                            }
                                            result.complete(new BuyResult(BuyOutcome.ERROR, listing,
                                                    listing.price(), "sale settlement failed; refund queued"));
                                        });
                            }
                            logger.severe("auctionhouse: listing " + listing.id()
                                    + " was delivered but neither marked SOLD nor rolled back; "
                                    + "manual recovery required");
                            // Last chance to persist SOLD so the delivered item and the
                            // seller payout stay consistent; never pay on a PAID row.
                            return markSoldWithRetry(listing.id(), buyerId, clock.getAsLong())
                                    .thenApply(retried -> {
                                        if (Boolean.TRUE.equals(retried)) {
                                            completePurchase(listing, wallet, buyerId, buyerName,
                                                    clock.getAsLong(), result);
                                        } else {
                                            result.complete(new BuyResult(BuyOutcome.ERROR, listing,
                                                    listing.price(), "sale settlement failed"));
                                        }
                                        return null;
                                    });
                        });
            });
        }, () -> deliveryFailed(listing, wallet, buyerId, buyerName, result, BuyOutcome.DELIVERY_FAILED));
    }

    private CompletableFuture<Boolean> markSoldWithRetry(String listingId, UUID buyerId, long now) {
        return markSoldOnce(listingId, buyerId, now).thenCompose(ok -> Boolean.TRUE.equals(ok)
                ? CompletableFuture.completedFuture(true)
                : markSoldOnce(listingId, buyerId, clock.getAsLong()));
    }

    private CompletableFuture<Boolean> markSoldOnce(String listingId, UUID buyerId, long now) {
        try {
            return store.markSold(listingId, buyerId, now)
                    .handle((sold, error) -> {
                        if (error != null) {
                            log("buy mark sold", error);
                        }
                        return error == null && Boolean.TRUE.equals(sold);
                    });
        } catch (RuntimeException ex) {
            log("buy mark sold", ex);
            return CompletableFuture.completedFuture(false);
        }
    }

    private void completePurchase(
            AuctionListing listing, CurrencyWallet wallet, UUID buyerId, String buyerName, long now,
            CompletableFuture<BuyResult> result) {
        payoutSeller(listing, wallet).whenComplete((ignored, payoutError) -> {
            if (payoutError != null) {
                log("buy seller payout", payoutError);
            }
            AuctionListing soldListing = new AuctionListing(
                    listing.id(), listing.sellerId(), listing.sellerName(), listing.itemData(),
                    listing.price(), listing.fee(), listing.createdAt(), listing.expiresAt(),
                    ListingStatus.SOLD, buyerId, buyerName, now, listing.currencyId(), listing.tax(),
                    listing.category(), listing.searchText(), listing.previewData(), listing.rarity(), now);
            afterSold(soldListing, wallet).whenComplete((ignored2, afterError) -> {
                if (afterError != null) {
                    log("buy after sold", afterError);
                }
                result.complete(new BuyResult(BuyOutcome.BOUGHT, listing, listing.price(), null));
            });
        });
    }

    private CompletableFuture<Void> afterSold(AuctionListing listing, CurrencyWallet wallet) {
        double proceeds = sellerProceeds(listing);
        String formatted = wallet.format(listing.price());
        String itemName = listingName(listing);
        return store.insertArchiveIfAbsent(new AuctionArchive(
                        "sold-" + listing.id(), listing.id(),
                        listing.buyerId() == null ? listing.sellerId() : listing.buyerId(),
                        listing.buyerName() == null ? listing.sellerName() : listing.buyerName(),
                        listing.itemData(), listing.currencyId(), "SOLD", listing.soldAt() == null
                                ? clock.getAsLong() : listing.soldAt()))
                .thenCompose(ignored -> addStats(listing.buyerId(), listing.buyerName(), listing.currencyId(),
                        new AuctionStore.StatsDelta(0, 0, 1, 0, 0, 0, listing.price())))
                .thenCompose(ignored -> addStats(listing.sellerId(), listing.sellerName(), listing.currencyId(),
                        new AuctionStore.StatsDelta(0, 1, 0, 0, 0, proceeds, 0)))
                .thenCompose(ignored -> audit(listing.buyerId(), listing.buyerName(), "BUY", listing.id(),
                        "seller=" + listing.sellerName() + ";price=" + formatted + ";currency=" + listing.currencyId()))
                .thenCompose(ignored -> notifyOwner("notify-sale-" + listing.id(), listing.sellerId(),
                        listing.sellerName(), "notify.sold",
                        "price", formatted, "buyer", listing.buyerName() == null ? "?" : listing.buyerName(),
                        "item", itemName))
                .thenCompose(ignored -> {
                    if (webhook != null) {
                        webhook.notifyPurchase(listing, formatted).exceptionally(error -> null);
                    }
                    if (announcer != null) {
                        announcer.announce("announce.sold",
                                "buyer", listing.buyerName() == null ? "?" : listing.buyerName(),
                                "seller", listing.sellerName(), "price", formatted);
                    }
                    deliverOnline();
                    return CompletableFuture.completedFuture(null);
                });
    }

    private void deliveryFailed(
            AuctionListing listing, CurrencyWallet wallet, UUID buyerId, String buyerName,
            CompletableFuture<BuyResult> result, BuyOutcome outcome) {
        refundBuyer(listing, wallet, buyerId, buyerName, "refund-" + listing.id())
                .thenCompose(ignored -> store.revertPaid(listing.id(), buyerId, clock.getAsLong()))
                .whenComplete((ignored, error) -> {
                    if (error != null) {
                        log("buy delivery failure", error);
                    }
                    result.complete(new BuyResult(outcome, listing, listing.price(), null));
                });
    }

    private CompletableFuture<Void> refundBuyer(
            AuctionListing listing, CurrencyWallet wallet, UUID buyerId, String buyerName, String payoutId) {
        if (listing.price() <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        return safeDeposit(wallet, buyerId, buyerName, listing.price())
                .handle((ok, error) -> {
                    if (error != null) {
                        logger.log(Level.WARNING, "auctionhouse: buyer refund failed for " + buyerName, error);
                    }
                    return error == null && Boolean.TRUE.equals(ok);
                })
                .thenCompose(refunded -> Boolean.TRUE.equals(refunded)
                        ? CompletableFuture.completedFuture(null)
                        : queuePayout(payoutId, buyerId, buyerName, listing.price(), "REFUND", listing.currencyId()));
    }

    private double sellerProceeds(AuctionListing listing) {
        return CurrencySettings.roundMoney(Math.max(0.0, listing.price() - listing.tax()));
    }

    private CompletableFuture<Void> payoutSeller(AuctionListing listing, CurrencyWallet wallet) {
        double proceeds = sellerProceeds(listing);
        if (proceeds <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        return safeDeposit(wallet, listing.sellerId(), listing.sellerName(), proceeds)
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
                                listing.sellerId(), listing.sellerName(), proceeds, "SALE", listing.currencyId()));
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
            long now = clock.getAsLong();
            store.cancelListing(listing.id(), sellerId, now).whenComplete((changed, cancelError) -> {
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
                ensureClaimForListing(listing, "CANCELLED")
                        .thenCompose(ignored -> addStats(sellerId, listing.sellerName(), listing.currencyId(),
                                new AuctionStore.StatsDelta(0, 0, 0, 1, 0, 0, 0)))
                        .thenCompose(ignored -> audit(sellerId, listing.sellerName(), "CANCEL", listing.id(),
                                "currency=" + listing.currencyId()))
                        .whenComplete((ignored, claimError) -> {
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
        AuctionClaim claim = new AuctionClaim(
                listing.id(), listing.sellerId(), listing.sellerName(), listing.itemData(),
                "CANCELLED", clock.getAsLong());
        deliverClaim(seller, claim).whenComplete((delivered, error) -> {
            if (error != null) {
                log("cancel deliver claim", error);
            }
            result.complete(new CancelResult(
                    CancelOutcome.CANCELLED, listing, Boolean.TRUE.equals(delivered)));
        });
    }

    // ---- claims and queued payouts --------------------------------------

    public CompletableFuture<ClaimResult> claims(Player player) {
        Objects.requireNonNull(player, "player");
        long now = clock.getAsLong();
        return flushMemoryPayouts()
                .thenCompose(ignored -> expireDue(now))
                .thenCompose(ignored -> reconcileClaims())
                .thenCompose(ignored -> deliverForPlayer(player));
    }

    /** Delivers this player's stored claims, queued payouts and pending chat notifications. */
    public CompletableFuture<ClaimResult> deliverForPlayer(Player player) {
        Objects.requireNonNull(player, "player");
        UUID ownerId = player.getUniqueId();
        String ownerName = AuctionStore.truncateName(player.getName(), ownerId);
        return store.claimsForOwner(ownerId).thenCompose(claims -> {
            int total = claims.size();
            int[] delivered = {0};
            return forEachSequential(claims, claim -> deliverOneClaim(player, ownerId, claim, delivered))
                    .thenCompose(ignored -> deliverPayouts(player, ownerId, ownerName))
                    .thenCompose(batch -> deliverNotifications(player)
                            .thenApply(count -> new ClaimResult(delivered[0], Math.max(0, total - delivered[0]),
                                    batch.paidCount(), batch.total(), false, batch.byCurrency())))
                    .exceptionally(error -> {
                        log("claims query", error);
                        return new ClaimResult(0, total, 0, 0, true);
                    });
        });
    }

    private CompletableFuture<Void> deliverOneClaim(
            Player player, UUID ownerId, AuctionClaim claim, int[] delivered) {
        return deliverClaim(player, claim).thenApply(ok -> {
            if (Boolean.TRUE.equals(ok)) {
                delivered[0]++;
            }
            return null;
        });
    }

    /**
     * Grants and consumes one claim. A per-service in-flight guard serialises
     * concurrent delivery attempts on this server, and the durable settled
     * marker is written before the claim row is removed. If consuming the row
     * fails after the item was granted, the grant is rolled back before the
     * guard is released; otherwise the marker is quarantined so the claim can
     * never be granted twice.
     */
    private CompletableFuture<Boolean> deliverClaim(Player player, AuctionClaim claim) {
        String claimId = claim.id();
        if (!claimsInFlight.add(claimId)) {
            return CompletableFuture.completedFuture(false);
        }
        CompletableFuture<Boolean> step = new CompletableFuture<>();
        Runnable abandon = () -> {
            claimsInFlight.remove(claimId);
            step.complete(false);
        };
        runOnEntity(player, () -> {
            ItemStack item;
            try {
                item = ItemCodec.decode(claim.itemData());
            } catch (RuntimeException ex) {
                logger.warning("auctionhouse: claim " + claimId
                        + " item cannot be decoded; keeping it in storage");
                abandon.run();
                return;
            }
            if (!InventoryUtil.grant(player.getInventory(), item)) {
                abandon.run();
                return;
            }
            // Record settlement BEFORE removing the claim row: if the marker
            // cannot be persisted, roll the granted item back instead of
            // letting reconciliation recreate the claim.
            markClaimSettledWithRetry(claimId).thenCompose(marked -> {
                if (!Boolean.TRUE.equals(marked)) {
                    boolean rolledBack = rollbackGrant(player, item, "claim settle rollback");
                    if (rolledBack) {
                        abandon.run();
                        return CompletableFuture.completedFuture(null);
                    }
                    return store.quarantineClaim(claimId)
                            .handle((quarantined, error) -> {
                                if (error != null) {
                                    log("claim quarantine", error);
                                }
                                return error == null && Boolean.TRUE.equals(quarantined);
                            })
                            .thenApply(quarantined -> {
                                if (quarantined) {
                                    claimsInFlight.remove(claimId);
                                } else {
                                    // Keep the guard for the process lifetime: the
                                    // item was granted and neither rollback nor the
                                    // durable marker worked, so retrying is unsafe.
                                    logger.severe("auctionhouse: claim " + claimId
                                            + " was granted but could not be settled or quarantined; "
                                            + "blocking delivery for this process");
                                }
                                step.complete(false);
                                return null;
                            });
                }
                return store.deleteClaim(claimId)
                        .handle((deleted, error) -> {
                            if (error != null) {
                                log("claim delete", error);
                            }
                            return error == null && Boolean.TRUE.equals(deleted);
                        })
                        .thenCompose(deleted -> {
                            if (Boolean.TRUE.equals(deleted)) {
                                return finishClaimDelivery(claim).thenApply(ignored -> {
                                    claimsInFlight.remove(claimId);
                                    step.complete(true);
                                    return null;
                                });
                            }
                            boolean rolledBack = rollbackGrant(player, item, "claim delete rollback");
                            if (rolledBack) {
                                return store.unmarkClaimSettled(claimId)
                                        .handle((ignored, error) -> {
                                            if (error != null) {
                                                log("claim unmark settled", error);
                                            }
                                            return null;
                                        })
                                        .thenRun(abandon)
                                        .thenApply(ignored -> null);
                            }
                            // The item could not be taken back; try once more to
                            // consume the row while the settled marker keeps it
                            // hidden from reconciliation and owner queries.
                            return store.deleteClaim(claimId)
                                    .handle((retry, retryError) -> {
                                        if (retryError != null) {
                                            log("claim delete retry", retryError);
                                        }
                                        return retryError == null && Boolean.TRUE.equals(retry);
                                    })
                                    .thenCompose(retried -> {
                                        if (Boolean.TRUE.equals(retried)) {
                                            return finishClaimDelivery(claim).thenApply(ignored -> {
                                                claimsInFlight.remove(claimId);
                                                step.complete(true);
                                                return null;
                                            });
                                        }
                                        logger.severe("auctionhouse: claim " + claimId
                                                + " was granted but its row could not be removed; "
                                                + "the settled marker keeps it hidden");
                                        claimsInFlight.remove(claimId);
                                        step.complete(false);
                                        return CompletableFuture.completedFuture(null);
                                    });
                        });
            }).exceptionally(error -> {
                log("claim delivery", error);
                // Do not release the guard after an unexpected chain failure:
                // the item may already have been granted.
                step.complete(false);
                return null;
            });
        }, abandon);
        return step;
    }

    private CompletableFuture<Boolean> markClaimSettledWithRetry(String claimId) {
        return store.markClaimSettled(claimId)
                .handle((ok, error) -> {
                    if (error != null) {
                        log("claim mark settled", error);
                    }
                    return error == null && Boolean.TRUE.equals(ok);
                })
                .thenCompose(ok -> Boolean.TRUE.equals(ok)
                        ? CompletableFuture.completedFuture(true)
                        : store.markClaimSettled(claimId).handle((retry, error) -> {
                            if (error != null) {
                                log("claim mark settled", error);
                            }
                            return error == null && Boolean.TRUE.equals(retry);
                        }));
    }

    private boolean rollbackGrant(Player player, ItemStack item, String action) {
        try {
            boolean removed = InventoryUtil.remove(player.getInventory(), item);
            if (!removed) {
                logger.severe("auctionhouse: " + action + " could not remove granted item from "
                        + player.getName());
            }
            return removed;
        } catch (RuntimeException ex) {
            log(action, ex);
            return false;
        }
    }

    /** Removes recovery snapshots once a claim row is consumed so it can never be granted twice. */
    private CompletableFuture<Void> finishClaimDelivery(AuctionClaim claim) {
        return store.deleteArchivesForListing(claim.id())
                .handle((ignored, error) -> {
                    if (error != null) {
                        log("claim archive cleanup", error);
                    }
                    return null;
                });
    }

    private CompletableFuture<PayoutBatch> deliverPayouts(Player player, UUID ownerId, String ownerName) {
        return store.payoutsForOwner(ownerId).thenCompose(payouts -> {
            int[] paidCount = {0};
            double[] paidTotal = {0};
            java.util.Map<String, Double> byCurrency = new java.util.LinkedHashMap<>();
            return forEachSequential(payouts, payout -> {
                CurrencyWallet wallet = currencies.wallet(payout.currencyId());
                if (wallet == null || !wallet.available()) {
                    return CompletableFuture.completedFuture(null);
                }
                String payoutId = payout.id();
                if (blockedPayouts.contains(payoutId) || !payoutsInFlight.add(payoutId)) {
                    return CompletableFuture.completedFuture(null);
                }
                CompletableFuture<Boolean> deposited;
                try {
                    deposited = safeDeposit(wallet, ownerId, ownerName, payout.amount())
                            .handle((ok, error) -> {
                                if (error != null) {
                                    logger.log(Level.WARNING, "auctionhouse: queued payout failed for "
                                            + ownerName + " (" + payoutId + ")", error);
                                }
                                return error == null && Boolean.TRUE.equals(ok);
                            });
                } catch (Throwable error) {
                    log("payout deposit", error);
                    payoutsInFlight.remove(payoutId);
                    return CompletableFuture.completedFuture(null);
                }
                return deposited.thenCompose(paid -> {
                    if (!Boolean.TRUE.equals(paid)) {
                        return CompletableFuture.<Void>completedFuture(null);
                    }
                    return settlePayout(payout, ownerId, ownerName, wallet)
                            .whenComplete((settled, settleError) -> {
                                if (settleError != null) {
                                    log("payout settle", settleError);
                                }
                                if (Boolean.TRUE.equals(settled)) {
                                    paidCount[0]++;
                                    paidTotal[0] += payout.amount();
                                    byCurrency.merge(payout.currencyId(), payout.amount(), Double::sum);
                                }
                            })
                            .thenApply(settled -> (Void) null);
                }).whenComplete((ignored, error) -> {
                    payoutsInFlight.remove(payoutId);
                    if (error != null) {
                        log("payout delivery", error);
                    }
                });
            }).thenApply(ignored -> new PayoutBatch(paidCount[0], paidTotal[0], byCurrency));
        });
    }

    /**
     * Records a payout as settled before removing the row. If that update
     * fails after the deposit already succeeded, the deposit is withdrawn back
     * when possible so the queued payout can be retried; if the withdraw also
     * fails, the row is quarantined (state 2) and hidden from owners so the
     * money can never be paid a second time.
     */
    private CompletableFuture<Boolean> settlePayout(
            AuctionPayout payout, UUID ownerId, String ownerName, CurrencyWallet wallet) {
        return markPayoutSettledWithRetry(payout.id())
                .thenCompose(settled -> {
                    if (Boolean.TRUE.equals(settled)) {
                        return store.deleteSettledPayout(payout.id())
                                .handle((deleted, error) -> {
                                    if (error != null) {
                                        log("payout delete", error);
                                    } else if (!Boolean.TRUE.equals(deleted)) {
                                        // A concurrent sweep may already have removed the
                                        // settled row; it is still excluded from payment.
                                        logger.fine("auctionhouse: paid payout " + payout.id()
                                                + " was already removed");
                                    }
                                    // Settled rows are filtered out of every owner query
                                    // and swept by deleteSettledPayouts, so the deposit is
                                    // recorded exactly once.
                                    return true;
                                });
                    }
                    return safeWithdraw(wallet, ownerId, ownerName, payout.amount())
                            .handle((ok, error) -> {
                                if (error != null) {
                                    logger.log(Level.WARNING, "auctionhouse: payout compensation failed for "
                                            + ownerName + " (" + payout.id() + ")", error);
                                }
                                return error == null && Boolean.TRUE.equals(ok);
                            })
                            .thenCompose(withdrawn -> {
                                if (Boolean.TRUE.equals(withdrawn)) {
                                    // The deposit was reversed, so the payout row stays queued
                                    // and can be paid again on the next sweep/claim.
                                    return CompletableFuture.completedFuture(false);
                                }
                                logger.severe("auctionhouse: payout " + payout.id()
                                        + " was deposited but neither marked settled nor withdrawn; "
                                        + "quarantining the row so it cannot be paid twice");
                                return store.quarantinePayout(payout.id())
                                        .handle((quarantined, error) -> {
                                            if (error != null) {
                                                log("payout quarantine", error);
                                            }
                                            return error == null && Boolean.TRUE.equals(quarantined);
                                        })
                                        .thenApply(quarantined -> {
                                            if (!quarantined) {
                                                // Keep the process-local block so this
                                                // payout is never attempted again while
                                                // this service is alive.
                                                blockedPayouts.add(payout.id());
                                                logger.severe("auctionhouse: payout " + payout.id()
                                                        + " could not be quarantined; blocking delivery "
                                                        + "for this process");
                                            }
                                            return true;
                                        });
                            });
                });
    }

    private CompletableFuture<Boolean> markPayoutSettledWithRetry(String payoutId) {
        return markPayoutSettledOnce(payoutId).thenCompose(ok -> Boolean.TRUE.equals(ok)
                ? CompletableFuture.completedFuture(true)
                : markPayoutSettledOnce(payoutId));
    }

    private CompletableFuture<Boolean> markPayoutSettledOnce(String payoutId) {
        try {
            return store.markPayoutSettled(payoutId)
                    .handle((settled, error) -> {
                        if (error != null) {
                            log("payout mark settled", error);
                        }
                        return error == null && Boolean.TRUE.equals(settled);
                    });
        } catch (RuntimeException ex) {
            log("payout mark settled", ex);
            return CompletableFuture.completedFuture(false);
        }
    }

    /** Sends and removes queued notifications for this player, returning how many were delivered. */
    public CompletableFuture<Integer> deliverNotifications(Player player) {
        if (messages == null) {
            return CompletableFuture.completedFuture(0);
        }
        UUID ownerId = player.getUniqueId();
        return store.notificationsForOwner(ownerId).thenCompose(list -> {
            int[] sent = {0};
            return forEachSequential(list, notification -> {
                CompletableFuture<Void> step = new CompletableFuture<>();
                runOnEntity(player, () -> {
                    try {
                        messages.send(player, notification.messageKey(), decodePlaceholders(notification.placeholders()));
                    } catch (RuntimeException ex) {
                        logger.log(Level.WARNING, "auctionhouse: notification " + notification.id()
                                + " could not be rendered", ex);
                    }
                    store.deleteNotification(notification.id()).whenComplete((deleted, error) -> {
                        if (error != null) {
                            log("notification delete", error);
                        }
                        sent[0]++;
                        step.complete(null);
                    });
                }, () -> step.complete(null));
                return step;
            }).thenApply(ignored -> sent[0]);
        });
    }

    private CompletableFuture<Void> queuePayout(
            String payoutId, UUID ownerId, String ownerName, double amount, String reason, String currencyId) {
        if (amount <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        AuctionPayout payout = new AuctionPayout(
                payoutId, ownerId, AuctionStore.truncateName(ownerName, ownerId), amount, reason,
                clock.getAsLong(), currencyId == null ? config.defaultCurrency() : currencyId);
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
        return forEachSequential(pending, payout -> store.insertPayoutIfAbsent(payout)
                .handle((v, error) -> {
                    if (error == null) {
                        unqueuedPayouts.remove(payout);
                    }
                    return null;
                }));
    }

    // ---- notifications, stats, audit ------------------------------------

    private CompletableFuture<Void> notifyOwner(
            String id, UUID ownerId, String ownerName, String key, String... placeholders) {
        AuctionNotification notification = new AuctionNotification(
                id, ownerId, AuctionStore.truncateName(ownerName, ownerId), key,
                encodePlaceholders(placeholders), clock.getAsLong());
        return store.insertNotificationIfAbsent(notification).handle((ignored, error) -> {
            if (error != null) {
                log("notification insert", error);
            }
            return null;
        });
    }

    private CompletableFuture<Void> addStats(
            UUID playerId, String playerName, String currencyId, AuctionStore.StatsDelta delta) {
        if (playerId == null) {
            return CompletableFuture.completedFuture(null);
        }
        return store.addStats(playerId, AuctionStore.truncateName(playerName, playerId), currencyId, delta)
                .handle((ignored, error) -> {
                    if (error != null) {
                        log("stats update", error);
                    }
                    return null;
                });
    }

    private CompletableFuture<Void> audit(
            UUID actorId, String actorName, String action, String targetId, String details) {
        UUID id = actorId == null ? SYSTEM_ID : actorId;
        String name = AuctionStore.truncateName(actorName == null ? "System" : actorName, id);
        String safeDetails = details == null ? "" : (details.length() > 512 ? details.substring(0, 512) : details);
        return store.insertLog(new AuctionLogEntry(
                        UUID.randomUUID().toString(), id, name, action, targetId, safeDetails, clock.getAsLong()))
                .handle((ignored, error) -> {
                    if (error != null) {
                        log("audit log", error);
                    }
                    return null;
                });
    }

    private static String encodePlaceholders(String... pairs) {
        StringBuilder out = new StringBuilder();
        if (pairs != null) {
            for (int i = 0; i + 1 < pairs.length; i += 2) {
                if (out.length() > 0) {
                    out.append('|');
                }
                out.append(URLEncoder.encode(pairs[i], StandardCharsets.UTF_8)).append('=')
                        .append(URLEncoder.encode(pairs[i + 1], StandardCharsets.UTF_8));
            }
        }
        return out.toString();
    }

    private static String[] decodePlaceholders(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return new String[0];
        }
        String[] parts = encoded.split("\\|");
        List<String> out = new ArrayList<>();
        for (String part : parts) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            out.add(URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8));
            out.add(URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out.toArray(String[]::new);
    }

    private static String listingName(AuctionListing listing) {
        try {
            ItemStack item = ItemCodec.decode(listing.itemData());
            String material = item.getType() == null ? "item"
                    : item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
            return item.getAmount() + "x " + material;
        } catch (RuntimeException ex) {
            return "item";
        }
    }

    // ---- admin utilities -------------------------------------------------

    public CompletableFuture<AdminResult> adminCancel(Player actor, String listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        if (!actor.hasPermission(ADMIN_PERMISSION)) {
            return CompletableFuture.completedFuture(new AdminResult(AdminOutcome.NOT_ALLOWED, null, null, null));
        }
        return store.findListing(listingId).thenCompose(found -> {
            if (found.isEmpty()) {
                return CompletableFuture.completedFuture(new AdminResult(AdminOutcome.NOT_FOUND, null, null, null));
            }
            AuctionListing listing = found.get();
            long now = clock.getAsLong();
            return store.adminCancelListing(listing.id(), now).thenCompose(changed -> {
                if (!Boolean.TRUE.equals(changed)) {
                    return CompletableFuture.completedFuture(
                            new AdminResult(AdminOutcome.NOT_ACTIVE, listing, null, null));
                }
                return ensureClaimForListing(listing, "CANCELLED")
                        .thenCompose(ignored -> refundListingFee(listing.sellerId(), listing.sellerName(),
                                listing.fee(), listing.id(), listing.currencyId()))
                        .thenCompose(ignored -> addStats(listing.sellerId(), listing.sellerName(),
                                listing.currencyId(), new AuctionStore.StatsDelta(0, 0, 0, 1, 0, 0, 0)))
                        .thenCompose(ignored -> audit(actor.getUniqueId(), actor.getName(), "ADMIN_CANCEL",
                                listing.id(), "seller=" + listing.sellerName()))
                        .thenCompose(ignored -> notifyOwner("notify-admin-cancel-" + listing.id(),
                                listing.sellerId(), listing.sellerName(), "notify.deleted", "item", listingName(listing)))
                        .thenApply(ignored -> new AdminResult(
                                AdminOutcome.CANCELLED, listing.withStatus(ListingStatus.CANCELLED, now), null, null));
            });
        }).exceptionally(error -> {
            log("admin cancel", error);
            return new AdminResult(AdminOutcome.ERROR, null, null, "admin cancel failed");
        });
    }

    public CompletableFuture<AdminResult> adminDelete(Player actor, String listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        if (!actor.hasPermission(ADMIN_PERMISSION)) {
            return CompletableFuture.completedFuture(new AdminResult(AdminOutcome.NOT_ALLOWED, null, null, null));
        }
        return store.findListing(listingId).thenCompose(found -> {
            if (found.isEmpty()) {
                return CompletableFuture.completedFuture(new AdminResult(AdminOutcome.NOT_FOUND, null, null, null));
            }
            AuctionListing listing = found.get();
            if (listing.status() == ListingStatus.PENDING || listing.status() == ListingStatus.RESERVED
                    || listing.status() == ListingStatus.PAID) {
                return CompletableFuture.completedFuture(
                        new AdminResult(AdminOutcome.NOT_ACTIVE, listing, null, null));
            }
            long now = clock.getAsLong();
            boolean sold = listing.status() == ListingStatus.SOLD && listing.buyerId() != null;
            UUID ownerId = sold ? listing.buyerId() : listing.sellerId();
            String ownerName = sold ? listing.buyerName() : listing.sellerName();
            AuctionArchive archive = new AuctionArchive(
                    "deleted-" + listing.id(), listing.id(), ownerId, ownerName, listing.itemData(),
                    listing.currencyId(), sold ? "SOLD" : "DELETED", now);
            return store.findArchive(archive.id()).thenCompose(existingArchive ->
                    store.insertArchiveIfAbsent(archive).thenCompose(ignored ->
                            store.deleteListingIfSettled(listing.id()).thenCompose(deleted -> {
                                if (!Boolean.TRUE.equals(deleted)) {
                                    if (existingArchive.isEmpty()) {
                                        return store.deleteArchive(archive.id()).handle((v, e) -> null)
                                                .thenApply(v -> new AdminResult(
                                                        AdminOutcome.NOT_ACTIVE, listing, null, null));
                                    }
                                    return CompletableFuture.completedFuture(
                                            new AdminResult(AdminOutcome.NOT_ACTIVE, listing, null, null));
                                }
                                return store.deleteClaim(listing.id()).handle((v, e) -> null)
                                        .thenCompose(claimDeleted -> audit(actor.getUniqueId(), actor.getName(),
                                                "ADMIN_DELETE", listing.id(),
                                                "owner=" + ownerName + ";status=" + listing.status()))
                                        .thenCompose(done -> notifyOwner("notify-deleted-" + listing.id(), ownerId,
                                                ownerName, "notify.deleted", "item", listingName(listing)))
                                        .thenApply(done -> new AdminResult(
                                                AdminOutcome.DELETED, listing, archive, null));
                            })));
        }).exceptionally(error -> {
            log("admin delete", error);
            return new AdminResult(AdminOutcome.ERROR, null, null, "admin delete failed");
        });
    }

    public CompletableFuture<AdminResult> adminRecover(Player actor, String id) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(id, "id");
        if (!actor.hasPermission(ADMIN_PERMISSION)) {
            return CompletableFuture.completedFuture(new AdminResult(AdminOutcome.NOT_ALLOWED, null, null, null));
        }
        return findRecoveryArchive(id).thenCompose(foundArchive -> {
            if (foundArchive.isEmpty()) {
                return CompletableFuture.completedFuture(new AdminResult(AdminOutcome.NOT_FOUND, null, null, null));
            }
            AuctionArchive archive = foundArchive.get();
            return store.findClaim(archive.listingId()).thenCompose(existingClaim -> {
                if (existingClaim.isPresent()) {
                    // The item is already waiting in the owner's claims; a second
                    // claim for the same snapshot would duplicate it.
                    return CompletableFuture.completedFuture(
                            new AdminResult(AdminOutcome.ALREADY_CLAIMABLE, null, archive, null));
                }
                if (archive.id().startsWith("claim-")) {
                    return store.isClaimSettled(archive.listingId()).thenCompose(settled ->
                            Boolean.TRUE.equals(settled)
                                    ? CompletableFuture.completedFuture(
                                            new AdminResult(AdminOutcome.NOT_FOUND, null, archive, null))
                                    : createRecoveredClaim(actor, archive));
                }
                return createRecoveredClaim(actor, archive);
            });
        }).exceptionally(error -> {
            log("admin recover", error);
            return new AdminResult(AdminOutcome.ERROR, null, null, "admin recover failed");
        });
    }

    private CompletableFuture<AdminResult> createRecoveredClaim(Player actor, AuctionArchive archive) {
        long now = clock.getAsLong();
        String listingId = archive.listingId();
        String claimId = listingId != null && !listingId.isBlank() && listingId.length() <= 36
                ? listingId
                : UUID.nameUUIDFromBytes(("recover:" + archive.id()).getBytes(StandardCharsets.UTF_8)).toString();
        AuctionClaim claim = new AuctionClaim(
                claimId, archive.ownerId(), archive.ownerName(), archive.itemData(), "RECOVER", now);
        return store.insertClaimIfAbsent(claim)
                .thenCompose(ignored -> store.deleteArchive(archive.id()))
                .thenCompose(ignored -> audit(actor.getUniqueId(), actor.getName(), "ADMIN_RECOVER",
                        archive.listingId(), "archive=" + archive.id() + ";owner=" + archive.ownerName()))
                .thenCompose(ignored -> notifyOwner("notify-recover-" + claimId, archive.ownerId(),
                        archive.ownerName(), "notify.recovered", "item", "restored item"))
                .thenApply(ignored -> new AdminResult(AdminOutcome.RECOVERED, null, archive, null));
    }

    private CompletableFuture<Optional<AuctionArchive>> findRecoveryArchive(String id) {
        return store.findArchive(id).thenCompose(found -> {
            if (found.isPresent()) {
                return CompletableFuture.completedFuture(found);
            }
            return store.findArchive("sold-" + id).thenCompose(sold -> {
                if (sold.isPresent()) {
                    return CompletableFuture.completedFuture(sold);
                }
                return store.findArchive("deleted-" + id).thenCompose(deleted -> {
                    if (deleted.isPresent()) {
                        return CompletableFuture.completedFuture(deleted);
                    }
                    return store.findArchive("claim-" + id);
                });
            });
        });
    }

    // ---- shared helpers -------------------------------------------------

    private <T> CompletableFuture<Void> forEachSequential(List<T> items, Function<T, CompletableFuture<Void>> action) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (T item : items) {
            chain = chain.thenCompose(ignored -> action.apply(item));
        }
        return chain;
    }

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

    private CompletableFuture<Boolean> safeWithdraw(CurrencyWallet wallet, UUID account, String name, double amount) {
        if (wallet == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("unknown currency"));
        }
        try {
            CompletableFuture<Boolean> future = wallet.withdraw(account, name, amount);
            return future == null
                    ? CompletableFuture.failedFuture(new IllegalStateException("economy returned no result"))
                    : future;
        } catch (Throwable ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }

    private CompletableFuture<Boolean> safeDeposit(CurrencyWallet wallet, UUID account, String name, double amount) {
        if (wallet == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("unknown currency"));
        }
        try {
            CompletableFuture<Boolean> future = wallet.deposit(account, name, amount);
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
