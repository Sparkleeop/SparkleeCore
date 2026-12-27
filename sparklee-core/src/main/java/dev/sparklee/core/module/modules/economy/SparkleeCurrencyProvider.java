package dev.sparklee.core.module.modules.economy;

import dev.sparklee.core.database.DatabaseService;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Database-backed wallet for one extra named currency of the built-in
 * Sparklee economy. Balances live in {@code sparklee_economy_currencies}
 * keyed by (uuid, currency_id); withdrawals are conditional UPDATEs, so a
 * balance can never go negative and two servers cannot overspend it.
 */
public final class SparkleeCurrencyProvider implements MoneyProvider {

    private static final int MAX_NAME_LENGTH = 64;

    private final DatabaseService database;
    private final String currencyId;
    private final String table;
    private final double startingBalance;
    private final String symbol;
    private final CompletableFuture<Void> schema;

    public SparkleeCurrencyProvider(
            DatabaseService database, String currencyId, double startingBalance, String symbol) {
        this.database = Objects.requireNonNull(database, "database");
        if (currencyId == null || !currencyId.trim().toLowerCase(Locale.ROOT).matches("[a-z][a-z0-9_-]{0,31}")) {
            throw new IllegalArgumentException("currencyId must be a lowercase id");
        }
        if (!Amounts.isNonNegative(startingBalance)) {
            throw new IllegalArgumentException("starting-balance must be a number between 0 and " + Amounts.MAX);
        }
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("currency symbol must not be blank");
        }
        this.currencyId = currencyId.trim().toLowerCase(Locale.ROOT);
        this.startingBalance = startingBalance;
        this.symbol = symbol.trim();
        this.table = database.table("economy", "currencies");
        this.schema = database.migrate("economy", List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "uuid VARCHAR(36) NOT NULL, "
                        + "currency_id VARCHAR(32) NOT NULL, "
                        + "name VARCHAR(64) NOT NULL, "
                        + "balance DOUBLE NOT NULL, "
                        + "PRIMARY KEY (uuid, currency_id))"));
    }

    public String table() {
        return table;
    }

    public CompletableFuture<Void> ready() {
        return schema;
    }

    @Override
    public String id() {
        return "sparklee:" + currencyId;
    }

    @Override
    public String displayName() {
        return "SparkleeCurrency(" + currencyId + ")";
    }

    @Override
    public String format(double amount) {
        return String.format(Locale.ROOT, "%s%.2f", symbol, amount);
    }

    @Override
    public CompletableFuture<Double> balance(UUID account, String name) {
        Objects.requireNonNull(account, "account");
        return ensure(account, name).thenCompose(ignored -> database.queryOne(
                        "SELECT balance FROM " + table + " WHERE uuid = ? AND currency_id = ?",
                        row -> row.getDouble("balance"), account.toString(), currencyId)
                .thenApply(found -> found.orElse(startingBalance)));
    }

    @Override
    public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requirePositive(amount);
        return ensure(account, name).thenCompose(ignored -> database.update(
                        "UPDATE " + table + " SET balance = balance + ?, name = ? WHERE uuid = ? AND currency_id = ?",
                        amount, storedName(name, account), account.toString(), currencyId)
                .thenApply(changed -> changed == 1));
    }

    @Override
    public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requirePositive(amount);
        return ensure(account, name).thenCompose(ignored -> database.update(
                        "UPDATE " + table + " SET balance = balance - ?, name = ? "
                                + "WHERE uuid = ? AND currency_id = ? AND balance >= ?",
                        amount, storedName(name, account), account.toString(), currencyId, amount)
                .thenApply(changed -> changed == 1));
    }

    @Override
    public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requireNonNegative(amount);
        return ensure(account, name).thenCompose(ignored -> database.update(
                        "UPDATE " + table + " SET balance = ?, name = ? WHERE uuid = ? AND currency_id = ?",
                        amount, storedName(name, account), account.toString(), currencyId)
                .thenApply(changed -> changed == 1));
    }

    private CompletableFuture<Void> ensure(UUID account, String name) {
        String storedName = storedName(name, account);
        String id = account.toString();
        return schema.thenCompose(ignored -> database.queryOne(
                        "SELECT uuid FROM " + table + " WHERE uuid = ? AND currency_id = ?",
                        row -> row.getString("uuid"), id, currencyId)
                .thenCompose(found -> {
                    if (found.isPresent()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return database.update(
                                    "INSERT INTO " + table + " (uuid, currency_id, name, balance) VALUES (?, ?, ?, ?)",
                                    id, currencyId, storedName, startingBalance)
                            .handle((changed, error) -> error)
                            .thenCompose(error -> {
                                if (error == null) {
                                    return CompletableFuture.completedFuture(null);
                                }
                                return database.queryOne("SELECT uuid FROM " + table
                                                + " WHERE uuid = ? AND currency_id = ?",
                                                row -> row.getString("uuid"), id, currencyId)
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
