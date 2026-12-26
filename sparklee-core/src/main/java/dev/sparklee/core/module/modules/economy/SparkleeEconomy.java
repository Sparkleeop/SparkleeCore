package dev.sparklee.core.module.modules.economy;

import dev.sparklee.core.database.DatabaseService;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Built-in SparkleeEconomy: balances stored in the shared database table
 * {@code sparklee_economy_accounts} (one row per player UUID).
 *
 * <p>All database work is async through {@link DatabaseService}; every
 * operation waits for the table schema first so a command right after startup
 * cannot run before the table exists. An account is created on first use with
 * the configured starting balance. Withdrawal is one conditional UPDATE, so a
 * player can never go below zero through it.
 */
public final class SparkleeEconomy implements MoneyProvider {

    public static final String ID = "sparklee";
    public static final String DISPLAY_NAME = "SparkleeEconomy";
    private static final int MAX_NAME_LENGTH = 64;

    private final DatabaseService database;
    private final String table;
    private final double startingBalance;
    private final String currencySymbol;
    private final CompletableFuture<Void> schema;

    public SparkleeEconomy(DatabaseService database, double startingBalance, String currencySymbol) {
        this.database = Objects.requireNonNull(database, "database");
        if (!Amounts.isNonNegative(startingBalance)) {
            throw new IllegalArgumentException(
                    "starting-balance must be a number between 0 and " + Amounts.MAX);
        }
        if (currencySymbol == null || currencySymbol.isBlank()) {
            throw new IllegalArgumentException("currency-symbol must not be blank");
        }
        this.startingBalance = startingBalance;
        this.currencySymbol = currencySymbol.trim();
        this.table = database.table("economy", "accounts");
        this.schema = database.migrate("economy", List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "uuid VARCHAR(36) NOT NULL PRIMARY KEY, "
                        + "name VARCHAR(64) NOT NULL, "
                        + "balance DOUBLE NOT NULL)"));
    }

    /** Table name, for example {@code sparklee_economy_accounts}. */
    public String table() {
        return table;
    }

    /** Completes when the accounts table is ready; fails when it could not be created. */
    public CompletableFuture<Void> ready() {
        return schema;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return DISPLAY_NAME;
    }

    @Override
    public String format(double amount) {
        return String.format(Locale.ROOT, "%s%.2f", currencySymbol, amount);
    }

    @Override
    public CompletableFuture<Double> balance(UUID account, String name) {
        Objects.requireNonNull(account, "account");
        String id = account.toString();
        return ensureAccount(account, name).thenCompose(ignored -> database.queryOne(
                        "SELECT balance FROM " + table + " WHERE uuid = ?",
                        row -> row.getDouble("balance"), id)
                .thenApply(found -> found.orElse(startingBalance)));
    }

    @Override
    public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requirePositive(amount);
        String id = account.toString();
        String storedName = storedName(name, account);
        return ensureAccount(account, name).thenCompose(ignored -> database.update(
                        "UPDATE " + table + " SET balance = balance + ?, name = ? WHERE uuid = ?",
                        amount, storedName, id)
                .thenApply(changed -> changed == 1));
    }

    @Override
    public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requirePositive(amount);
        String id = account.toString();
        String storedName = storedName(name, account);
        return ensureAccount(account, name).thenCompose(ignored -> database.update(
                        "UPDATE " + table + " SET balance = balance - ?, name = ? WHERE uuid = ? AND balance >= ?",
                        amount, storedName, id, amount)
                .thenApply(changed -> changed == 1));
    }

    @Override
    public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requireNonNegative(amount);
        String id = account.toString();
        String storedName = storedName(name, account);
        return ensureAccount(account, name).thenCompose(ignored -> database.update(
                        "UPDATE " + table + " SET balance = ?, name = ? WHERE uuid = ?",
                        amount, storedName, id)
                .thenApply(changed -> changed == 1));
    }

    private CompletableFuture<Void> ensureAccount(UUID account, String name) {
        String id = account.toString();
        String storedName = storedName(name, account);
        return schema.thenCompose(ignored -> database.queryOne(
                        "SELECT uuid FROM " + table + " WHERE uuid = ?",
                        row -> row.getString("uuid"), id)
                .thenCompose(found -> {
                    if (found.isPresent()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return database.update(
                                    "INSERT INTO " + table + " (uuid, name, balance) VALUES (?, ?, ?)",
                                    id, storedName, startingBalance)
                            .handle((changed, error) -> error)
                            .thenCompose(error -> {
                                if (error == null) {
                                    return CompletableFuture.completedFuture(null);
                                }
                                // A concurrent first use may have created the row; fail only if it still is missing.
                                return database.queryOne(
                                                "SELECT uuid FROM " + table + " WHERE uuid = ?",
                                                row -> row.getString("uuid"), id)
                                        .thenCompose(existing -> existing.isPresent()
                                                ? CompletableFuture.completedFuture(null)
                                                : CompletableFuture.failedFuture(unwrap(error)));
                            });
                }));
    }

    private static String storedName(String name, UUID account) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            value = account.toString();
        }
        return value.length() <= MAX_NAME_LENGTH ? value : value.substring(0, MAX_NAME_LENGTH);
    }

    private static Throwable unwrap(Throwable error) {
        if (error instanceof CompletionException completion && completion.getCause() != null) {
            return completion.getCause();
        }
        return error;
    }
}
