package dev.sparklee.core.module.modules.rtp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.database.DatabaseType;
import dev.sparklee.core.module.modules.rtp.RtpCooldowns.Cooldown;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RtpStoreTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.rtp.store");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dir;

    private DatabaseService database;
    private RtpStore store;

    @BeforeEach
    void setUp() {
        database = new DatabaseService(dir.resolve("db"), LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new RtpStore(database);
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    @Test
    void createsPrefixedTableWithExpectedColumns() throws Exception {
        assertEquals(DatabaseType.SQLITE, database.type());
        assertEquals("sparklee_rtp_cooldowns", store.table());
        store.ready().get(10, TimeUnit.SECONDS);

        String table = database.queryOne(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'sparklee_rtp_cooldowns'",
                row -> row.getString(1)).get(10, TimeUnit.SECONDS).orElse(null);
        assertEquals("sparklee_rtp_cooldowns", table);

        List<String> columns = database.query("PRAGMA table_info(sparklee_rtp_cooldowns)",
                row -> row.getString("name")).get(10, TimeUnit.SECONDS);
        assertEquals(List.of("player", "destination", "player_name", "expires_at"), columns);
    }

    @Test
    void insertFindAndUpdateSameRow() throws Exception {
        UUID player = UUID.randomUUID();
        assertTrue(store.find(player, "overworld").get(10, TimeUnit.SECONDS).isEmpty());

        store.set(player, "Alex", "overworld", 10_000L).get(10, TimeUnit.SECONDS);
        Optional<Cooldown> found = store.find(player, "overworld").get(10, TimeUnit.SECONDS);
        assertTrue(found.isPresent());
        assertEquals(player, found.get().playerId());
        assertEquals("overworld", found.get().destination());
        assertEquals("Alex", found.get().playerName());
        assertEquals(10_000L, found.get().expiresAt());

        // Second write for the same key updates instead of duplicating.
        store.set(player, "AlexRenamed", "overworld", 20_000L).get(10, TimeUnit.SECONDS);
        Optional<Cooldown> updated = store.find(player, "overworld").get(10, TimeUnit.SECONDS);
        assertTrue(updated.isPresent());
        assertEquals("AlexRenamed", updated.get().playerName());
        assertEquals(20_000L, updated.get().expiresAt());

        Integer rows = database.queryOne("SELECT COUNT(*) FROM sparklee_rtp_cooldowns",
                row -> row.getInt(1)).get(10, TimeUnit.SECONDS).orElse(-1);
        assertEquals(1, rows, "update must not leave a duplicate row");

        Long persisted = database.queryOne(
                "SELECT expires_at FROM sparklee_rtp_cooldowns WHERE player = ? AND destination = ?",
                row -> row.getLong(1), player.toString(), "overworld").get(10, TimeUnit.SECONDS).orElse(null);
        assertEquals(20_000L, persisted);
    }

    @Test
    void cooldownsAreIsolatedPerPlayerAndDestination() throws Exception {
        UUID alex = UUID.randomUUID();
        UUID sam = UUID.randomUUID();
        store.set(alex, "Alex", "overworld", 1_000L).get(10, TimeUnit.SECONDS);
        store.set(alex, "Alex", "nether", 2_000L).get(10, TimeUnit.SECONDS);
        store.set(sam, "Sam", "overworld", 3_000L).get(10, TimeUnit.SECONDS);

        assertEquals(1_000L, store.find(alex, "overworld").get(10, TimeUnit.SECONDS).orElseThrow().expiresAt());
        assertEquals(2_000L, store.find(alex, "nether").get(10, TimeUnit.SECONDS).orElseThrow().expiresAt());
        assertEquals(3_000L, store.find(sam, "overworld").get(10, TimeUnit.SECONDS).orElseThrow().expiresAt());
        assertTrue(store.find(alex, "end").get(10, TimeUnit.SECONDS).isEmpty());

        Map<String, Long> alexRows = store.findForPlayer(alex).get(10, TimeUnit.SECONDS);
        assertEquals(Map.of("overworld", 1_000L, "nether", 2_000L), alexRows);
        assertEquals(List.of("nether", "overworld"), List.copyOf(alexRows.keySet()),
                "rows ordered by destination");
        assertEquals(Map.of("overworld", 3_000L), store.findForPlayer(sam).get(10, TimeUnit.SECONDS));
        assertTrue(store.findForPlayer(UUID.randomUUID()).get(10, TimeUnit.SECONDS).isEmpty());

        store.set(alex, "Alex", "overworld", 4_000L).get(10, TimeUnit.SECONDS);
        assertEquals(Map.of("overworld", 4_000L, "nether", 2_000L),
                store.findForPlayer(alex).get(10, TimeUnit.SECONDS));
    }

    @Test
    void concurrentFirstWritesAllSucceedWithOneRow() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        DatabaseService concurrentDb = new DatabaseService(dir.resolve("concurrent-db"), LOGGER,
                DatabaseConfig.defaults(), new TestScheduler(pool::execute));
        concurrentDb.start();
        try {
            RtpStore concurrent = new RtpStore(concurrentDb);
            UUID player = UUID.randomUUID();
            CompletableFuture<?>[] writes = new CompletableFuture<?>[8];
            for (int i = 0; i < writes.length; i++) {
                writes[i] = concurrent.set(player, "Racer" + i, "overworld", 50_000L + i);
            }
            CompletableFuture.allOf(writes).get(20, TimeUnit.SECONDS);

            Optional<Cooldown> row = concurrent.find(player, "overworld").get(10, TimeUnit.SECONDS);
            assertTrue(row.isPresent());
            assertTrue(row.get().expiresAt() >= 50_000L && row.get().expiresAt() < 50_008L);
            assertNotNull(row.get().playerName());
            Integer count = concurrentDb.queryOne(
                    "SELECT COUNT(*) FROM sparklee_rtp_cooldowns WHERE player = ? AND destination = 'overworld'",
                    result -> result.getInt(1), player.toString()).get(10, TimeUnit.SECONDS).orElse(-1);
            assertEquals(1, count, "concurrent writers must end with a single row");
        } finally {
            concurrentDb.close();
            pool.shutdownNow();
        }
    }

    @Test
    void closedDatabaseFailsFuturesInsteadOfThrowingSynchronously() {
        UUID player = UUID.randomUUID();
        RtpStore local = new RtpStore(database);
        local.ready().join();
        database.close();
        ExecutionException findError = assertThrows(ExecutionException.class,
                () -> local.find(player, "overworld").get(5, TimeUnit.SECONDS));
        assertNotNull(findError.getCause());
        assertTrue(String.valueOf(findError.getCause().getMessage()).contains("closed"),
                String.valueOf(findError.getCause()));
        ExecutionException setError = assertThrows(ExecutionException.class,
                () -> local.set(player, "Alex", "overworld", 1L).get(5, TimeUnit.SECONDS));
        assertNotNull(setError.getCause());
        assertTrue(String.valueOf(setError.getCause().getMessage()).contains("closed"),
                String.valueOf(setError.getCause()));
        assertFalse(local.table().isEmpty());
    }
}
