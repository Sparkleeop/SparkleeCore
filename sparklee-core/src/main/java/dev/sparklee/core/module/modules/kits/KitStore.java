package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.database.DatabaseService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Async database access for kit claims and cooldowns in the prefixed table
 * {@code sparklee_kits} ({@code database.table("kits")}). Every method waits
 * for the schema first.
 *
 * <p>{@link #claim} only writes when the row is still absent or its old
 * timestamp is at or before the caller's threshold, so a concurrent claim can
 * never be overwritten. A unique-key collision is reported as {@code false}
 * (someone else claimed first), while a real database failure propagates.
 */
public class KitStore {

    private final DatabaseService database;
    private final String table;
    private final String firstJoinTable;
    private final CompletableFuture<Void> schema;

    public KitStore(DatabaseService database) {
        this.database = Objects.requireNonNull(database, "database");
        this.table = database.table("kits");
        this.firstJoinTable = database.table("kits", "first_join");
        this.schema = database.migrate("kits", List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "player VARCHAR(36) NOT NULL, "
                        + "player_name VARCHAR(64) NOT NULL, "
                        + "kit VARCHAR(64) NOT NULL, "
                        + "claimed_at BIGINT NOT NULL, "
                        + "PRIMARY KEY (player, kit))",
                "CREATE TABLE IF NOT EXISTS " + firstJoinTable + " ("
                        + "player VARCHAR(36) NOT NULL PRIMARY KEY, "
                        + "player_name VARCHAR(64) NOT NULL, "
                        + "kit VARCHAR(64) NOT NULL, "
                        + "claimed_at BIGINT NOT NULL)"));
    }

    /** Prefixed table name, {@code sparklee_kits} with the default prefix. */
    public String table() {
        return table;
    }

    /** Prefixed first-join marker table, {@code sparklee_kits_first_join} with the default prefix. */
    public String firstJoinTable() {
        return firstJoinTable;
    }

    public CompletableFuture<Void> ready() {
        return schema;
    }

    public CompletableFuture<Optional<KitClaim>> find(UUID playerId, String kitId) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(kitId, "kitId");
        return afterSchema(() -> database.queryOne(
                "SELECT player, player_name, kit, claimed_at FROM " + table
                        + " WHERE player = ? AND kit = ?",
                KitStore::mapClaim, playerId.toString(), kitId));
    }

    public CompletableFuture<List<KitClaim>> listForPlayer(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return afterSchema(() -> database.query(
                "SELECT player, player_name, kit, claimed_at FROM " + table
                        + " WHERE player = ? ORDER BY kit ASC",
                KitStore::mapClaim, playerId.toString()));
    }

    /**
     * Records a claim only if the row is absent or its timestamp is at or
     * before {@code threshold}. For one-time kits pass {@code Long.MIN_VALUE}
     * so an existing row can never be updated.
     *
     * @return {@code true} when this call won and wrote the row, {@code false}
     *         when a concurrent claim already changed the state
     */
    public CompletableFuture<Boolean> claim(
            UUID playerId, String playerName, String kitId, long claimedAt, long threshold) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(kitId, "kitId");
        String player = playerId.toString();
        return afterSchema(() -> database.update(
                        "UPDATE " + table + " SET claimed_at = ?, player_name = ? "
                                + "WHERE player = ? AND kit = ? AND claimed_at <= ?",
                        claimedAt, playerName, player, kitId, threshold)
                .thenCompose(changed -> {
                    if (changed == 1) {
                        return CompletableFuture.completedFuture(true);
                    }
                    return database.update(
                                    "INSERT INTO " + table + " (player, player_name, kit, claimed_at) "
                                            + "VALUES (?, ?, ?, ?)",
                                    player, playerName, kitId, claimedAt)
                            .handle((inserted, error) -> {
                                if (error == null) {
                                    if (inserted == 1) {
                                        return true;
                                    }
                                    throw new CompletionException(new IllegalStateException(
                                            "kits claim insert affected " + inserted + " rows"));
                                }
                                if (isUniqueViolation(error)) {
                                    return false;
                                }
                                throw new CompletionException(unwrap(error));
                            });
                }));
    }

    /**
     * Undoes {@link #claim} after a post-write delivery failure. Restores the
     * previous timestamp/name for an existing row, or deletes the row when
     * there was none before.
     *
     * @return {@code true} when the claim state was restored
     */
    public CompletableFuture<Boolean> revert(
            UUID playerId, String playerName, String kitId, long writtenClaimedAt, KitClaim previous) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(kitId, "kitId");
        if (previous != null
                && previous.claimedAt() == writtenClaimedAt
                && previous.playerName().equals(playerName)) {
            return CompletableFuture.completedFuture(true);
        }
        String player = playerId.toString();
        return afterSchema(() -> {
            if (previous == null) {
                return database.update(
                                "DELETE FROM " + table + " WHERE player = ? AND kit = ? AND claimed_at = ?",
                                player, kitId, writtenClaimedAt)
                        .thenApply(changed -> changed == 1);
            }
            return database.update(
                            "UPDATE " + table + " SET claimed_at = ?, player_name = ? "
                                    + "WHERE player = ? AND kit = ? AND claimed_at = ?",
                            previous.claimedAt(), previous.playerName(), player, kitId, writtenClaimedAt)
                    .thenApply(changed -> changed == 1);
        });
    }

    /**
     * Deletes claim/cooldown rows for a kit, matching a player name
     * case-insensitively or a UUID given as text.
     *
     * @return number of deleted rows
     */
    public CompletableFuture<Integer> reset(String playerNameOrId, String kitId) {
        Objects.requireNonNull(playerNameOrId, "playerNameOrId");
        Objects.requireNonNull(kitId, "kitId");
        String name = playerNameOrId.trim();
        String uuid = "";
        try {
            uuid = UUID.fromString(name).toString();
        } catch (IllegalArgumentException ignored) {
            // Not a UUID; match by stored player name only.
        }
        String uuidParam = uuid;
        return afterSchema(() -> database.update(
                "DELETE FROM " + table + " WHERE kit = ? AND (player = ? OR LOWER(player_name) = LOWER(?))",
                kitId, uuidParam, name));
    }

    /**
     * Records that the player received the first-join kit. The first insert for
     * a player wins ({@code true}); later calls for the same player return
     * {@code false}, so the kit can never be given twice even across restarts
     * or concurrent joins.
     */
    public CompletableFuture<Boolean> markFirstJoin(UUID playerId, String playerName, String kitId, long joinedAt) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(kitId, "kitId");
        return afterSchema(() -> database.update(
                        "INSERT INTO " + firstJoinTable
                                + " (player, player_name, kit, claimed_at) VALUES (?, ?, ?, ?)",
                        playerId.toString(), playerName, kitId, joinedAt)
                .handle((inserted, error) -> {
                    if (error == null) {
                        if (inserted == 1) {
                            return true;
                        }
                        throw new CompletionException(new IllegalStateException(
                                "kits first-join insert affected " + inserted + " rows"));
                    }
                    if (isUniqueViolation(error)) {
                        return false;
                    }
                    throw new CompletionException(unwrap(error));
                }));
    }

    /** Whether the player already received the first-join kit. */
    public CompletableFuture<Boolean> hasFirstJoin(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return afterSchema(() -> database.queryOne(
                        "SELECT player FROM " + firstJoinTable + " WHERE player = ?",
                        row -> row.getString("player"), playerId.toString())
                .thenApply(Optional::isPresent));
    }

    /**
     * Removes the first-join marker written at {@code joinedAt} when the kit
     * could not be delivered, so the player can receive it on a later join.
     */
    public CompletableFuture<Boolean> revertFirstJoin(UUID playerId, String kitId, long joinedAt) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(kitId, "kitId");
        return afterSchema(() -> database.update(
                        "DELETE FROM " + firstJoinTable
                                + " WHERE player = ? AND kit = ? AND claimed_at = ?",
                        playerId.toString(), kitId, joinedAt)
                .thenApply(changed -> changed == 1));
    }

    private <T> CompletableFuture<T> afterSchema(Supplier<CompletableFuture<T>> work) {
        return schema.thenCompose(ignored -> work.get());
    }

    private static KitClaim mapClaim(ResultSet row) throws SQLException {
        return new KitClaim(
                UUID.fromString(row.getString("player")),
                row.getString("player_name"),
                row.getString("kit"),
                row.getLong("claimed_at"));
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
