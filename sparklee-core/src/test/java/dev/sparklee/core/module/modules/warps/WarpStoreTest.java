package dev.sparklee.core.module.modules.warps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.database.DatabaseType;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WarpStoreTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.warps");

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private WarpStore store;

    @BeforeEach
    void setUp() throws Exception {
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new WarpStore(database);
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
        assertEquals("sparklee_warps", store.table());
        assertTrue(store.ready().isDone());
    }

    @Test
    void saveFindListOverwriteAndDelete() throws Exception {
        assertEquals(1, await(store.save(new Warp("Zeta", "world", 10.0, 64.5, -3.25, 90.0f, -15.5f))));
        assertEquals(1, await(store.save(new Warp("market", "world_nether", 1.5, 70.0, 2.5, 0.0f, 0.0f))));

        List<Warp> warps = await(store.list());
        assertEquals(List.of("market", "zeta"), warps.stream().map(Warp::name).toList());
        assertEquals("world_nether", warps.get(0).world());

        Warp found = await(store.find("  ZETA ")).orElseThrow();
        assertEquals(new Warp("zeta", "world", 10.0, 64.5, -3.25, 90.0f, -15.5f), found);
        assertEquals(Optional.empty(), await(store.find("missing")));
        assertEquals(Optional.empty(), await(store.find("bad name!")));

        // Saving the same name again moves the warp without adding another.
        assertEquals(1, await(store.save(new Warp("zeta", "world_the_end", 42.0, 80.0, 7.0, 180.0f, 5.0f))));
        Warp moved = await(store.find("zeta")).orElseThrow();
        assertEquals("world_the_end", moved.world());
        assertEquals(42.0, moved.x());
        assertEquals(2, await(store.list()).size());

        assertEquals(1, await(store.delete("ZETA")));
        assertEquals(0, await(store.delete("zeta")));
        assertEquals(0, await(store.delete("bad name!")));
        assertEquals(List.of("market"), await(store.list()).stream().map(Warp::name).toList());
    }

    @Test
    void operationsWaitForTheSchemaBeforeRunning() throws Exception {
        WarpStore fresh = new WarpStore(database);
        assertEquals(1, await(fresh.save(new Warp("spawn", "world", 0, 70, 0, 0, 0))));
        assertEquals(1, await(fresh.list()).size());
    }

    @Test
    void schemaFailureFailsStoreOperationsInsteadOfHanging() throws Exception {
        Files.writeString(dataFolder.resolve("blocker"), "not a folder");
        DatabaseConfig broken = new DatabaseConfig(
                DatabaseType.SQLITE, "blocker/warps.db", "127.0.0.1", 3306, "sparklee", "sparklee", "", "sparklee_");
        DatabaseService brokenDatabase = new DatabaseService(dataFolder, LOGGER, broken, new TestScheduler());
        brokenDatabase.start();
        try {
            WarpStore brokenStore = new WarpStore(brokenDatabase);
            assertThrows(ExecutionException.class, () -> await(brokenStore.ready()));
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> await(brokenStore.save(new Warp("spawn", "world", 0, 70, 0, 0, 0))));
            assertTrue(failure.getCause() != null);
        } finally {
            brokenDatabase.close();
        }
    }
}
