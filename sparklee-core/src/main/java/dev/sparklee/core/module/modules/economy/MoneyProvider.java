package dev.sparklee.core.module.modules.economy;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Thin money interface used by the economy module. Implementations wrap one
 * active backend: the built-in SparkleeEconomy, a Vault economy provider on
 * Paper, or a VaultUnlocked economy provider on Folia.
 *
 * <p>Every operation returns a future so the database-backed SparkleeEconomy
 * can stay async. The Vault adapters complete their futures right away on the
 * calling thread. Callers send replies on the right thread through the
 * scheduler facade, never assuming where a future completes.
 */
public interface MoneyProvider {

    /** Short provider id: {@code sparklee}, {@code vault} or {@code vaultunlocked}. */
    String id();

    /** Human-readable provider name, for example the Vault economy plugin's name. */
    String displayName();

    /** Formats {@code amount} in the provider's currency, for example {@code $12.50}. */
    String format(double amount);

    /** Current balance for {@code account}, creating the account if needed. */
    CompletableFuture<Double> balance(java.util.UUID account, String name);

    /** Adds a positive {@code amount}; the future holds whether it succeeded. */
    CompletableFuture<Boolean> deposit(java.util.UUID account, String name, double amount);

    /** Removes a positive {@code amount} when the balance covers it; false otherwise. */
    CompletableFuture<Boolean> withdraw(java.util.UUID account, String name, double amount);

    /** Sets the balance to a non-negative {@code amount}; the future holds whether it succeeded. */
    CompletableFuture<Boolean> set(java.util.UUID account, String name, double amount);

    /** Runs synchronous provider work, turning thrown exceptions into failed futures. */
    static <T> CompletableFuture<T> sync(Supplier<T> work) {
        try {
            return CompletableFuture.completedFuture(work.get());
        } catch (Throwable ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }
}
