package dev.sparklee.core.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseServiceSqliteTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.database");

    @TempDir
    Path dataFolder;

    private ExecutorService executor;
    private DatabaseService database;
    private String homesTable;

    @BeforeEach
    void setUp() throws Exception {
        executor = Executors.newFixedThreadPool(4);
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(),
                new DatabaseConfigTest.InlineScheduler(executor));
        database.start();
        homesTable = database.table("homes");
    }

    @AfterEach
    void tearDown() {
        database.close();
        executor.shutdownNow();
    }

    private void createHomesTable() throws Exception {
        database.migrate("homes", List.of(
                "CREATE TABLE IF NOT EXISTS " + homesTable + " ("
                        + "player VARCHAR(36) NOT NULL, "
                        + "name VARCHAR(32) NOT NULL, "
                        + "world VARCHAR(64), "
                        + "value BIGINT, "
                        + "PRIMARY KEY (player, name))"))
                .get(5, TimeUnit.SECONDS);
    }

    @Test
    void usesSqliteDefaultFileInDataFolder() throws Exception {
        assertEquals(DatabaseType.SQLITE, database.type());
        assertEquals("sparklee_homes", homesTable);
        assertEquals("sparklee_homes_players", database.table("homes", "players"));
        createHomesTable();
        assertTrue(Files.exists(dataFolder.resolve("sparklee.db")));
    }

    @Test
    void migrateUpdateQueryAndQueryOneWorkTogether() throws Exception {
        createHomesTable();

        assertEquals(1, database.update(
                "INSERT INTO " + homesTable + " (player, name, world, value) VALUES (?, ?, ?, ?)",
                "uuid-1", "base", "world", 12_345_678_901L).get(5, TimeUnit.SECONDS));
        assertEquals(1, database.update(
                "INSERT INTO " + homesTable + " (player, name, world, value) VALUES (?, ?, ?, ?)",
                "uuid-2", "farm", null, 7L).get(5, TimeUnit.SECONDS));

        List<String> rows = database.query(
                "SELECT player, name, COALESCE(world, '<null>'), value FROM " + homesTable + " ORDER BY name",
                row -> row.getString(1) + ":" + row.getString(2) + ":" + row.getString(3) + ":" + row.getLong(4))
                .get(5, TimeUnit.SECONDS);
        assertEquals(List.of("uuid-1:base:world:12345678901", "uuid-2:farm:<null>:7"), rows);

        Optional<Long> existing = database.queryOne(
                "SELECT value FROM " + homesTable + " WHERE player = ? AND name = ?",
                row -> row.getLong(1), "uuid-1", "base").get(5, TimeUnit.SECONDS);
        assertEquals(Optional.of(12_345_678_901L), existing);

        Optional<Long> missing = database.queryOne(
                "SELECT value FROM " + homesTable + " WHERE player = ? AND name = ?",
                row -> row.getLong(1), "uuid-1", "nope").get(5, TimeUnit.SECONDS);
        assertEquals(Optional.empty(), missing);

        assertEquals(1, database.update("DELETE FROM " + homesTable + " WHERE player = ?", "uuid-2")
                .get(5, TimeUnit.SECONDS));
        assertEquals(0, database.update("DELETE FROM " + homesTable + " WHERE player = ?", "uuid-2")
                .get(5, TimeUnit.SECONDS));

        Optional<Long> nullCheck = database.queryOne(
                "SELECT COUNT(*) FROM " + homesTable + " WHERE world IS NULL",
                row -> row.getLong(1)).get(5, TimeUnit.SECONDS);
        assertEquals(Optional.of(0L), nullCheck, "the deleted row was the only NULL one");
    }

    @Test
    void nullParameterBindsAsSqlNull() throws Exception {
        createHomesTable();
        database.update("INSERT INTO " + homesTable + " (player, name, world, value) VALUES (?, ?, ?, ?)",
                "uuid-1", "base", null, 1L).get(5, TimeUnit.SECONDS);

        Optional<Long> nulls = database.queryOne(
                "SELECT COUNT(*) FROM " + homesTable + " WHERE world IS NULL",
                row -> row.getLong(1)).get(5, TimeUnit.SECONDS);
        assertEquals(Optional.of(1L), nulls);
    }

    @Test
    void workRunsOnTheAsyncPoolNotTheCallingThread() throws Exception {
        createHomesTable();
        String caller = Thread.currentThread().getName();
        AtomicReference<String> worker = new AtomicReference<>();

        String result = database.queryOne("SELECT 1", row -> {
            worker.set(Thread.currentThread().getName());
            return "ok";
        }).get(5, TimeUnit.SECONDS).orElseThrow();

        assertEquals("ok", result);
        assertNotNull(worker.get());
        assertNotEquals(caller, worker.get());
    }

    @Test
    void sqlErrorsCompleteTheFutureExceptionally() throws Exception {
        createHomesTable();

        ExecutionException duplicate = assertThrows(ExecutionException.class, () -> {
            database.update("INSERT INTO " + homesTable + " (player, name, value) VALUES (?, ?, ?)",
                    "uuid-1", "base", 1L).get(5, TimeUnit.SECONDS);
            database.update("INSERT INTO " + homesTable + " (player, name, value) VALUES (?, ?, ?)",
                    "uuid-1", "base", 2L).get(5, TimeUnit.SECONDS);
        });
        assertTrue(duplicate.getCause() instanceof SQLException);

        ExecutionException noTable = assertThrows(ExecutionException.class, () -> database
                .query("SELECT * FROM " + database.table("homes", "missing"), row -> row.getLong(1))
                .get(5, TimeUnit.SECONDS));
        assertTrue(noTable.getCause() instanceof SQLException);
    }

    @Test
    void dataSurvivesCloseAndReopen() throws Exception {
        createHomesTable();
        database.update("INSERT INTO " + homesTable + " (player, name, world, value) VALUES (?, ?, ?, ?)",
                "uuid-1", "base", "world", 5L).get(5, TimeUnit.SECONDS);
        database.close();

        DatabaseService reopened = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(),
                new DatabaseConfigTest.InlineScheduler(executor));
        try {
            Optional<Long> value = reopened.queryOne(
                    "SELECT value FROM " + homesTable + " WHERE player = ? AND name = ?",
                    row -> row.getLong(1), "uuid-1", "base").get(5, TimeUnit.SECONDS);
            assertEquals(Optional.of(5L), value);
        } finally {
            reopened.close();
        }
    }

    @Test
    void closedServiceRejectsNewWorkAndCloseIsIdempotent() throws Exception {
        createHomesTable();
        database.close();
        database.close();

        var future = database.update("DELETE FROM " + homesTable);
        assertTrue(future.isCompletedExceptionally());
        ExecutionException failure = assertThrows(ExecutionException.class, future::get);
        assertTrue(failure.getCause() instanceof IllegalStateException);
        assertThrows(IllegalStateException.class, () -> database.start());
    }

    @Test
    void tableNamesAreValidatedAndPrefixed() {
        DatabaseConfig custom = new DatabaseConfig(
                DatabaseType.SQLITE, "other.db", "127.0.0.1", 3306, "sparklee", "sparklee", "", "game_");
        DatabaseService prefixed = new DatabaseService(dataFolder, LOGGER, custom,
                new DatabaseConfigTest.InlineScheduler(executor));
        assertEquals("game_homes", prefixed.table("homes"));
        assertEquals("game_homes_players_visits", prefixed.table("homes", "players", "visits"));

        DatabaseConfig noPrefix = new DatabaseConfig(
                DatabaseType.SQLITE, "other.db", "127.0.0.1", 3306, "sparklee", "sparklee", "", "");
        DatabaseService bare = new DatabaseService(dataFolder, LOGGER, noPrefix,
                new DatabaseConfigTest.InlineScheduler(executor));
        assertEquals("homes", bare.table("homes"));

        assertThrows(IllegalArgumentException.class, () -> database.table("Homes"));
        assertThrows(IllegalArgumentException.class, () -> database.table("homes-table"));
        assertThrows(IllegalArgumentException.class, () -> database.table("homes", "bad name"));
        assertThrows(IllegalArgumentException.class, () -> database.table("homes", ""));
        assertThrows(IllegalArgumentException.class, () -> database.table("homes", "a".repeat(60)));
        assertThrows(IllegalArgumentException.class, () -> database.migrate("Bad/Id", List.of("SELECT 1")));
        assertThrows(NullPointerException.class, () -> database.migrate("homes", null));
    }

    @Test
    void remoteSettingsBuildMariaDbUrlAndDriverAcceptsIt() throws Exception {
        DatabaseConfig remote = new DatabaseConfig(
                DatabaseType.MYSQL, "unused.db", "db.example", 3307, "sparklee", "user", "pass", "sc_");
        DatabaseService service = new DatabaseService(dataFolder, LOGGER, remote,
                new DatabaseConfigTest.InlineScheduler(executor));
        service.start();
        assertEquals("jdbc:mariadb://db.example:3307/sparklee?connectTimeout=10000&socketTimeout=30000", service.jdbcUrl());
        assertEquals("sc_homes", service.table("homes"));

        Class.forName("org.mariadb.jdbc.Driver");
        assertNotNull(DriverManager.getDriver(service.jdbcUrl()), "MariaDB driver accepts the generated URL");
        assertTrue(DatabaseType.MYSQL.remote());
        assertTrue(DatabaseType.MARIADB.remote());
        assertFalse(DatabaseType.SQLITE.remote());
        assertFalse(Files.exists(dataFolder.resolve("unused.db")));
    }
}
