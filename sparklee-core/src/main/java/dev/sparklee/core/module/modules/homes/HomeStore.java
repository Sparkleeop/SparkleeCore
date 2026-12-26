package dev.sparklee.core.module.modules.homes;

import dev.sparklee.core.database.DatabaseService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Database access for the homes module. Every method is async and waits for
 * the module's table to exist first, so a command that arrives right after
 * startup cannot run before the schema is ready.
 */
public final class HomeStore {

    private final DatabaseService database;
    private final String table;
    private final CompletableFuture<Void> schema;

    public HomeStore(DatabaseService database) {
        this.database = Objects.requireNonNull(database, "database");
        this.table = database.table("homes");
        this.schema = database.migrate("homes", List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "player VARCHAR(36) NOT NULL, "
                        + "name VARCHAR(32) NOT NULL, "
                        + "world VARCHAR(64) NOT NULL, "
                        + "x DOUBLE NOT NULL, "
                        + "y DOUBLE NOT NULL, "
                        + "z DOUBLE NOT NULL, "
                        + "yaw REAL NOT NULL, "
                        + "pitch REAL NOT NULL, "
                        + "PRIMARY KEY (player, name))"));
    }

    /** Table name used for homes, for example {@code sparklee_homes}. */
    public String table() {
        return table;
    }

    /** Completes when the homes table is ready; fails when it could not be created. */
    public CompletableFuture<Void> ready() {
        return schema;
    }

    /** All homes of {@code owner}, sorted by name. */
    public CompletableFuture<List<Home>> list(UUID owner) {
        Objects.requireNonNull(owner, "owner");
        return afterSchema(() -> database.query(
                "SELECT player, name, world, x, y, z, yaw, pitch FROM " + table
                        + " WHERE player = ? ORDER BY name",
                HomeStore::read, owner.toString()));
    }

    /** Looks up one home; {@code name} is normalised first. */
    public CompletableFuture<Optional<Home>> find(UUID owner, String name) {
        Objects.requireNonNull(owner, "owner");
        String normalized = Home.normalizeName(name);
        if (normalized == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return afterSchema(() -> database.queryOne(
                "SELECT player, name, world, x, y, z, yaw, pitch FROM " + table
                        + " WHERE player = ? AND name = ?",
                HomeStore::read, owner.toString(), normalized));
    }

    /** Number of homes {@code owner} has saved. */
    public CompletableFuture<Integer> count(UUID owner) {
        Objects.requireNonNull(owner, "owner");
        return afterSchema(() -> database.queryOne(
                "SELECT COUNT(*) FROM " + table + " WHERE player = ?",
                row -> row.getInt(1), owner.toString()).thenApply(total -> total.orElse(0)));
    }

    /**
     * Inserts the home, or replaces the existing home with the same owner and
     * name. REPLACE works unchanged on SQLite, MySQL and MariaDB.
     *
     * @return future with the affected row count (1)
     */
    public CompletableFuture<Integer> save(Home home) {
        Objects.requireNonNull(home, "home");
        return afterSchema(() -> database.update(
                "REPLACE INTO " + table + " (player, name, world, x, y, z, yaw, pitch)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                home.owner().toString(), home.name(), home.world(),
                home.x(), home.y(), home.z(), home.yaw(), home.pitch()));
    }

    /**
     * Deletes one home.
     *
     * @return future with 1 when it existed, 0 otherwise
     */
    public CompletableFuture<Integer> delete(UUID owner, String name) {
        Objects.requireNonNull(owner, "owner");
        String normalized = Home.normalizeName(name);
        if (normalized == null) {
            return CompletableFuture.completedFuture(0);
        }
        return afterSchema(() -> database.update(
                "DELETE FROM " + table + " WHERE player = ? AND name = ?",
                owner.toString(), normalized));
    }

    private <T> CompletableFuture<T> afterSchema(java.util.function.Supplier<CompletableFuture<T>> work) {
        return schema.thenCompose(ignored -> work.get());
    }

    private static Home read(ResultSet row) throws SQLException {
        return new Home(
                UUID.fromString(row.getString("player")),
                row.getString("name"),
                row.getString("world"),
                row.getDouble("x"),
                row.getDouble("y"),
                row.getDouble("z"),
                row.getFloat("yaw"),
                row.getFloat("pitch"));
    }
}
