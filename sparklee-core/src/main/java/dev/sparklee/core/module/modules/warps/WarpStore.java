package dev.sparklee.core.module.modules.warps;

import dev.sparklee.core.database.DatabaseService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Database access for the warps module. Every method is async and waits for
 * the table to exist first, so a command right after startup cannot run
 * before the schema is ready.
 */
public final class WarpStore {

    private final DatabaseService database;
    private final String table;
    private final CompletableFuture<Void> schema;

    public WarpStore(DatabaseService database) {
        this.database = Objects.requireNonNull(database, "database");
        this.table = database.table("warps");
        this.schema = database.migrate("warps", List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "name VARCHAR(32) NOT NULL PRIMARY KEY, "
                        + "world VARCHAR(64) NOT NULL, "
                        + "x DOUBLE NOT NULL, "
                        + "y DOUBLE NOT NULL, "
                        + "z DOUBLE NOT NULL, "
                        + "yaw REAL NOT NULL, "
                        + "pitch REAL NOT NULL)"));
    }

    /** Table name used for warps, for example {@code sparklee_warps}. */
    public String table() {
        return table;
    }

    /** Completes when the warps table is ready; fails when it could not be created. */
    public CompletableFuture<Void> ready() {
        return schema;
    }

    /** All warps, sorted by name. */
    public CompletableFuture<List<Warp>> list() {
        return afterSchema(() -> database.query(
                "SELECT name, world, x, y, z, yaw, pitch FROM " + table + " ORDER BY name",
                WarpStore::read));
    }

    /** Looks up one warp; {@code name} is normalised first. */
    public CompletableFuture<Optional<Warp>> find(String name) {
        String normalized = Warp.normalizeName(name);
        if (normalized == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return afterSchema(() -> database.queryOne(
                "SELECT name, world, x, y, z, yaw, pitch FROM " + table + " WHERE name = ?",
                WarpStore::read, normalized));
    }

    /**
     * Inserts the warp, or replaces the existing warp with the same name.
     *
     * @return future with the affected row count (1)
     */
    public CompletableFuture<Integer> save(Warp warp) {
        Objects.requireNonNull(warp, "warp");
        return afterSchema(() -> database.update(
                "REPLACE INTO " + table + " (name, world, x, y, z, yaw, pitch)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                warp.name(), warp.world(), warp.x(), warp.y(), warp.z(), warp.yaw(), warp.pitch()));
    }

    /**
     * Deletes one warp.
     *
     * @return future with 1 when it existed, 0 otherwise
     */
    public CompletableFuture<Integer> delete(String name) {
        String normalized = Warp.normalizeName(name);
        if (normalized == null) {
            return CompletableFuture.completedFuture(0);
        }
        return afterSchema(() -> database.update(
                "DELETE FROM " + table + " WHERE name = ?", normalized));
    }

    private <T> CompletableFuture<T> afterSchema(Supplier<CompletableFuture<T>> work) {
        return schema.thenCompose(ignored -> work.get());
    }

    private static Warp read(ResultSet row) throws SQLException {
        return new Warp(
                row.getString("name"),
                row.getString("world"),
                row.getDouble("x"),
                row.getDouble("y"),
                row.getDouble("z"),
                row.getFloat("yaw"),
                row.getFloat("pitch"));
    }
}
