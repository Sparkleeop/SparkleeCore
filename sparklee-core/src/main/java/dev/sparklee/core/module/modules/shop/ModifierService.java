package dev.sparklee.core.module.modules.shop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * In-memory cache in front of {@link PriceModifiers.Store}. Reads (price
 * calculation) are lock-free and safe on entity threads; writes run through
 * the async database store and then refresh the cache.
 */
public final class ModifierService {

    private final PriceModifiers.Store store;
    private final AtomicReference<PriceModifiers> cache = new AtomicReference<>(PriceModifiers.empty());

    public ModifierService(PriceModifiers.Store store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public PriceModifiers.Store store() {
        return store;
    }

    /** Waits for the table and loads all rows into the cache. */
    public CompletableFuture<Void> load() {
        return store.ready().thenCompose(ignored -> store.all()).thenApply(rows -> {
            cache.set(PriceModifiers.of(rows));
            return null;
        });
    }

    public double multiplier(UUID player, String shopId, String itemId, PriceModifiers.Mode direction) {
        return cache.get().multiplier(player, shopId, itemId, direction);
    }

    public PriceModifiers snapshot() {
        return cache.get();
    }

    public List<PriceModifiers.Modifier> forPlayer(UUID player) {
        return cache.get().all().stream()
                .filter(m -> m.player().equals(player))
                .sorted(Comparator.comparing((PriceModifiers.Modifier m) -> m.scope().ordinal())
                        .thenComparing(PriceModifiers.Modifier::targetId)
                        .thenComparing(m -> m.mode().ordinal()))
                .toList();
    }

    /** Inserts or replaces one modifier row. */
    public synchronized CompletableFuture<ModifierService> add(PriceModifiers.Modifier modifier) {
        Objects.requireNonNull(modifier, "modifier");
        return store.put(modifier).thenCompose(ignored -> store.all()).thenApply(rows -> {
            cache.set(PriceModifiers.of(rows));
            return this;
        });
    }

    /** Removes modifier rows for a target; returns how many rows were removed. */
    public synchronized CompletableFuture<Integer> remove(UUID player, PriceModifiers.Scope scope,
            String targetId, PriceModifiers.Mode mode) {
        return store.remove(player, scope, targetId, mode).thenCompose(removed ->
                store.all().thenApply(rows -> {
                    cache.set(PriceModifiers.of(rows));
                    return removed;
                }));
    }

    /** Applies a multiplier to a unit price, rounded to cents. */
    public double apply(double unitPrice, double multiplier) {
        return ShopNumbers.round(unitPrice * multiplier);
    }

    /** All modifier rows in the current snapshot, for diagnostics/tests. */
    public List<PriceModifiers.Modifier> rows() {
        List<PriceModifiers.Modifier> list = new ArrayList<>(cache.get().all());
        return List.copyOf(list);
    }
}
