package dev.sparklee.core.module.modules.economy;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Shared economy socket for other built-in modules.
 *
 * <p>The service object is registered once by the core before modules enable;
 * the economy module publishes its active {@link MoneyProvider} into it while
 * enabling and clears it on disable. Because economy enables before modules
 * that need money, they can fetch this service through
 * {@code context.service(EconomyService.class)} and check
 * {@link #available()}. When economy did not start, the service is still
 * present but has no provider, and every money call fails with a clear
 * message instead of touching a missing backend.
 */
public final class EconomyService implements MoneyProvider {

    private static final String NO_PROVIDER =
            "no active economy provider is available (the economy feature did not start)";

    private final AtomicReference<MoneyProvider> active = new AtomicReference<>();

    /** Publishes the provider selected by the economy module. */
    public void publish(MoneyProvider provider) {
        active.set(Objects.requireNonNull(provider, "provider"));
    }

    /** Clears {@code provider} when it is still the active one; returns whether it was cleared. */
    public boolean clear(MoneyProvider provider) {
        return provider != null && active.compareAndSet(provider, null);
    }

    /** Whether an economy provider is currently published. */
    public boolean available() {
        return active.get() != null;
    }

    /**
     * Active provider, or {@code null} before economy enables or after it
     * disables. Exposed so multi-currency features can bind a currency to the
     * same selected backend without duplicating provider selection logic.
     */
    public MoneyProvider provider() {
        return active.get();
    }

    @Override
    public String id() {
        MoneyProvider provider = active.get();
        return provider == null ? "none" : provider.id();
    }

    @Override
    public String displayName() {
        MoneyProvider provider = active.get();
        return provider == null ? "No economy provider" : provider.displayName();
    }

    @Override
    public String format(double amount) {
        MoneyProvider provider = active.get();
        return provider == null ? String.format(Locale.ROOT, "$%.2f", amount) : provider.format(amount);
    }

    @Override
    public CompletableFuture<Double> balance(UUID account, String name) {
        MoneyProvider provider = active.get();
        if (provider == null) {
            return missing();
        }
        return provider.balance(account, name);
    }

    @Override
    public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
        MoneyProvider provider = active.get();
        if (provider == null) {
            return missing();
        }
        return provider.deposit(account, name, amount);
    }

    @Override
    public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
        MoneyProvider provider = active.get();
        if (provider == null) {
            return missing();
        }
        return provider.withdraw(account, name, amount);
    }

    @Override
    public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
        MoneyProvider provider = active.get();
        if (provider == null) {
            return missing();
        }
        return provider.set(account, name, amount);
    }

    private static <T> CompletableFuture<T> missing() {
        return CompletableFuture.failedFuture(new IllegalStateException(NO_PROVIDER));
    }
}
