package dev.sparklee.core.module.modules.spawn;

import dev.sparklee.core.database.DatabaseService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Database access for the spawn module. There is one spawn point, stored as
 * row {@code id = 1}. Every method is async and waits for the table to exist
 * first, so a command right after startup cannot run before the schema is ready.
 */
public final class SpawnStore {

    private static final int SINGLETON_ID = 1;

    private final DatabaseService database;
    private final String table;
    private final CompletableFuture<Void> schema;

    public SpawnStore(DatabaseService database) {
        this.database = Objects.requireNonNull(database, "database");
        this.table = database.table("spawn");
        this.schema = database.migrate("spawn", List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "id INTEGER NOT NULL PRIMARY KEY, "
                        + "world VARCHAR(64) NOT NULL, "
                        + "x DOUBLE NOT NULL, "
                        + "y DOUBLE NOT NULL, "
                        + "z DOUBLE NOT NULL, "
                        + "yaw REAL NOT NULL, "
                        + "pitch REAL NOT NULL)"));
    }

    /** Table name used for the spawn point, for example {@code sparklee_spawn}. */
    public String table() {
        return table;
    }

    /** Completes when the spawn table is ready; fails when it could not be created. */
    public CompletableFuture<Void> ready() {
        return schema;
    }

    /** The saved spawn point, or empty when no spawn has been set yet. */
    public CompletableFuture<Optional<SpawnPoint>> get() {
        return afterSchema(() -> database.queryOne(
                "SELECT world, x, y, z, yaw, pitch FROM " + table + " WHERE id = ?",
                SpawnStore::read, SINGLETON_ID));
    }

    /**
     * Saves the spawn point, replacing any previous one.
     *
     * @return future with the affected row count (1)
     */
    public CompletableFuture<Integer> save(SpawnPoint spawn) {
        Objects.requireNonNull(spawn, "spawn");
        return afterSchema(() -> database.update(
                "REPLACE INTO " + table + " (id, world, x, y, z, yaw, pitch)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                SINGLETON_ID, spawn.world(), spawn.x(), spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch()));
    }

    private <T> CompletableFuture<T> afterSchema(Supplier<CompletableFuture<T>> work) {
        return schema.thenCompose(ignored -> work.get());
    }

    private static SpawnPoint read(ResultSet row) throws SQLException {
        return new SpawnPoint(
                row.getString("world"),
                row.getDouble("x"),
                row.getDouble("y"),
                row.getDouble("z"),
                row.getFloat("yaw"),
                row.getFloat("pitch"));
    }
}
