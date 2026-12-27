package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.core.database.DatabaseService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Async database access for RTP cooldowns in the prefixed table
 * {@code sparklee_rtp_cooldowns} ({@code database.table("rtp", "cooldowns")}).
 * Every method waits for the schema first. Plain single-server storage: rows
 * live in the shared SQLite file by default, or MySQL/MariaDB when configured.
 *
 * <p>{@link #set} updates an existing row first and inserts only when none
 * exists, which works on both SQLite and MySQL/MariaDB without dialect
 * specific upsert syntax. A concurrent insert losing the unique key falls back
 * to an update.
 */
public final class RtpStore implements RtpCooldowns {

    private final DatabaseService database;
    private final String table;
    private final CompletableFuture<Void> schema;

    public RtpStore(DatabaseService database) {
        this.database = Objects.requireNonNull(database, "database");
        this.table = database.table("rtp", "cooldowns");
        this.schema = database.migrate("rtp", List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "player VARCHAR(36) NOT NULL, "
                        + "destination VARCHAR(64) NOT NULL, "
                        + "player_name VARCHAR(64) NOT NULL, "
                        + "expires_at BIGINT NOT NULL, "
                        + "PRIMARY KEY (player, destination))"));
    }

    @Override
    public String table() {
        return table;
    }

    @Override
    public CompletableFuture<Void> ready() {
        return schema;
    }

    @Override
    public CompletableFuture<Optional<Cooldown>> find(UUID playerId, String destination) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(destination, "destination");
        return afterSchema(() -> database.queryOne(
                "SELECT player, destination, player_name, expires_at FROM " + table
                        + " WHERE player = ? AND destination = ?",
                RtpStore::mapCooldown, playerId.toString(), destination));
    }

    @Override
    public CompletableFuture<Map<String, Long>> findForPlayer(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return afterSchema(() -> database.query(
                "SELECT destination, expires_at FROM " + table + " WHERE player = ? ORDER BY destination ASC",
                row -> Map.entry(row.getString("destination"), row.getLong("expires_at")),
                playerId.toString()))
                .thenApply(rows -> {
                    Map<String, Long> out = new LinkedHashMap<>();
                    for (Map.Entry<String, Long> row : rows) {
                        out.put(row.getKey(), row.getValue());
                    }
                    return out;
                });
    }

    @Override
    public CompletableFuture<Void> set(UUID playerId, String playerName, String destination, long expiresAt) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(destination, "destination");
        String player = playerId.toString();
        return afterSchema(() -> database.update(
                        "UPDATE " + table + " SET player_name = ?, expires_at = ? "
                                + "WHERE player = ? AND destination = ?",
                        playerName, expiresAt, player, destination)
                .thenCompose(changed -> {
                    if (changed > 0) {
                        return CompletableFuture.completedFuture(null);
                    }
                    CompletableFuture<Void> insert = database.update(
                                    "INSERT INTO " + table + " (player, destination, player_name, expires_at) "
                                            + "VALUES (?, ?, ?, ?)",
                                    player, destination, playerName, expiresAt)
                            .thenApply(ignored -> (Void) null);
                    return insert.handle((ignored, error) -> {
                                if (error == null) {
                                    return CompletableFuture.<Void>completedFuture(null);
                                }
                                if (!isUniqueViolation(error)) {
                                    return CompletableFuture.<Void>failedFuture(unwrap(error));
                                }
                                // Another writer inserted the row first: update it instead,
                                // chaining asynchronously so the async pool never blocks on itself.
                                return database.update(
                                                "UPDATE " + table + " SET player_name = ?, expires_at = ? "
                                                        + "WHERE player = ? AND destination = ?",
                                                playerName, expiresAt, player, destination)
                                        .thenApply(updated -> (Void) null);
                            })
                            .thenCompose(retry -> retry);
                }));
    }

    private <T> CompletableFuture<T> afterSchema(Supplier<CompletableFuture<T>> work) {
        return schema.thenCompose(ignored -> work.get());
    }

    private static Cooldown mapCooldown(ResultSet row) throws SQLException {
        return new Cooldown(
                UUID.fromString(row.getString("player")),
                row.getString("destination"),
                row.getString("player_name"),
                row.getLong("expires_at"));
    }

    private static boolean isUniqueViolation(Throwable error) {
        Throwable current = unwrap(error);
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof SQLException sql) {
                String state = sql.getSQLState();
                String message = sql.getMessage() == null ? "" : sql.getMessage().toLowerCase();
                if ((state != null && state.startsWith("23"))
                        || sql.getErrorCode() == 19
                        || message.contains("unique")
                        || message.contains("duplicate")
                        || message.contains("constraint failed")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException
                        || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
