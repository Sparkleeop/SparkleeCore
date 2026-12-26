package dev.sparklee.core.module.modules.homes;

import dev.sparklee.core.testsupport.TestScheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.database.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HomeStoreTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.homes");

    @TempDir
    Path dataFolder;

    private ExecutorService executor;
    private DatabaseService database;
    private HomeStore store;

    @BeforeEach
    void setUp() throws Exception {
        executor = Executors.newFixedThreadPool(3);
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler(executor));
        database.start();
        store = new HomeStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() {
        database.close();
        executor.shutdownNow();
    }

    private static Home home(UUID owner, String name, String world, double x) {
        return new Home(owner, name, world, x, 64.5, -3.25, 90.0f, -15.5f);
    }

    private static <T> T await(java.util.concurrent.CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    void createsPrefixedTableReadyForQueries() {
        assertEquals("sparklee_homes", store.table());
        assertTrue(store.ready().isDone());
    }

    @Test
    void saveFindListCountOverwriteAndDelete() throws Exception {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        assertEquals(1, await(store.save(home(alice, "Zeta", "world", 10.0))));
        assertEquals(1, await(store.save(home(alice, "Base", "world_nether", 1.5))));
        assertEquals(1, await(store.save(home(bob, "base", "world", 99.0))));

        List<Home> aliceHomes = await(store.list(alice));
        assertEquals(List.of("base", "zeta"), aliceHomes.stream().map(Home::name).toList());
        assertEquals("world_nether", aliceHomes.get(0).world());
        assertEquals(List.of("base"), await(store.list(bob)).stream().map(Home::name).toList());

        assertEquals(2, await(store.count(alice)));
        assertEquals(1, await(store.count(bob)));

        Home base = await(store.find(alice, "  BASE ")).orElseThrow();
        assertEquals(new Home(alice, "base", "world_nether", 1.5, 64.5, -3.25, 90.0f, -15.5f), base);
        assertEquals(Optional.empty(), await(store.find(alice, "missing")));
        assertEquals(Optional.empty(), await(store.find(alice, "bad name!")));

        // Saving the same name again replaces the position without adding a home.
        assertEquals(1, await(store.save(home(alice, "base", "world_the_end", 42.0))));
        Home moved = await(store.find(alice, "base")).orElseThrow();
        assertEquals("world_the_end", moved.world());
        assertEquals(42.0, moved.x());
        assertEquals(2, await(store.count(alice)));

        assertEquals(1, await(store.delete(alice, "BASE")));
        assertEquals(0, await(store.delete(alice, "base")));
        assertEquals(0, await(store.delete(alice, "bad name!")));
        assertEquals(1, await(store.count(alice)));
        assertEquals(Optional.empty(), await(store.find(alice, "base")));
        assertEquals(Optional.of("base"), await(store.find(bob, "base")).map(Home::name));
    }

    @Test
    void operationsWaitForTheSchemaBeforeRunning() throws Exception {
        HomeStore fresh = new HomeStore(database);
        UUID owner = UUID.randomUUID();
        // Called immediately, before ready() is awaited anywhere in this test.
        assertEquals(1, await(fresh.save(home(owner, "home", "world", 0.0))));
        assertEquals(1, await(fresh.count(owner)));
    }

    @Test
    void schemaFailureFailsStoreOperationsInsteadOfHanging() throws Exception {
        // A file where the database folder should be makes SQLite opening fail.
        Files.writeString(dataFolder.resolve("blocker"), "not a folder");
        DatabaseConfig broken = new DatabaseConfig(
                DatabaseType.SQLITE, "blocker/homes.db", "127.0.0.1", 3306, "sparklee", "sparklee", "", "sparklee_");
        DatabaseService brokenDatabase = new DatabaseService(dataFolder, LOGGER, broken, new TestScheduler(executor));
        brokenDatabase.start();
        try {
            HomeStore brokenStore = new HomeStore(brokenDatabase);
            assertThrows(ExecutionException.class, () -> await(brokenStore.ready()));
            UUID owner = UUID.randomUUID();
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> await(brokenStore.save(home(owner, "home", "world", 0.0))));
            assertTrue(failure.getCause() != null);
        } finally {
            brokenDatabase.close();
        }
    }
}
