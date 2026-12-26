package dev.sparklee.core.module.modules.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.database.DatabaseType;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpawnStoreTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.spawn");

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private SpawnStore store;

    @BeforeEach
    void setUp() throws Exception {
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new SpawnStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    void createsPrefixedTable() {
        assertEquals("sparklee_spawn", store.table());
        assertTrue(store.ready().isDone());
    }

    @Test
    void startsEmptyOverwritesSingletonAndReadsBack() throws Exception {
        assertEquals(Optional.empty(), await(store.get()));

        SpawnPoint first = new SpawnPoint("world", 10.0, 64.5, -3.25, 90.0f, -15.5f);
        assertEquals(1, await(store.save(first)));
        assertEquals(Optional.of(first), await(store.get()));

        // Saving again replaces the single spawn point instead of adding a row.
        SpawnPoint second = new SpawnPoint("world_nether", 1.5, 70.0, 2.5, 180.0f, 5.0f);
        assertEquals(1, await(store.save(second)));
        assertEquals(Optional.of(second), await(store.get()));
        assertEquals(1, await(database.queryOne(
                "SELECT COUNT(*) AS total FROM " + store.table(), row -> row.getInt("total"))).orElseThrow());
    }

    @Test
    void operationsWaitForTheSchemaBeforeRunning() throws Exception {
        SpawnStore fresh = new SpawnStore(database);
        assertEquals(1, await(fresh.save(new SpawnPoint("world", 0, 70, 0, 0, 0))));
        assertTrue(await(fresh.get()).isPresent());
    }

    @Test
    void schemaFailureFailsStoreOperationsInsteadOfHanging() throws Exception {
        Files.writeString(dataFolder.resolve("blocker"), "not a folder");
        DatabaseConfig broken = new DatabaseConfig(
                DatabaseType.SQLITE, "blocker/spawn.db", "127.0.0.1", 3306, "sparklee", "sparklee", "", "sparklee_");
        DatabaseService brokenDatabase = new DatabaseService(dataFolder, LOGGER, broken, new TestScheduler());
        brokenDatabase.start();
        try {
            SpawnStore brokenStore = new SpawnStore(brokenDatabase);
            assertThrows(ExecutionException.class, () -> await(brokenStore.ready()));
            ExecutionException saveFailure = assertThrows(ExecutionException.class,
                    () -> await(brokenStore.save(new SpawnPoint("world", 0, 70, 0, 0, 0))));
            assertTrue(saveFailure.getCause() != null);
            ExecutionException getFailure = assertThrows(ExecutionException.class, () -> await(brokenStore.get()));
            assertTrue(getFailure.getCause() != null);
        } finally {
            brokenDatabase.close();
        }
    }
}
