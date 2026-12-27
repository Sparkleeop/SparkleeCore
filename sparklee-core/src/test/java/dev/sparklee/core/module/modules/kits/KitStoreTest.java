package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitStoreTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.store");
    private static final UUID ALICE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BOB = UUID.fromString("22222222-2222-2222-2222-222222222222");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private KitStore store;

    @BeforeEach
    void setUp() throws Exception {
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        store = new KitStore(database);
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
    void usesPrefixedKitsTableAndRoundTripsClaims() throws Exception {
        assertEquals("sparklee_kits", store.table());
        assertTrue(await(store.find(ALICE, "daily")).isEmpty());
        assertTrue(await(store.listForPlayer(ALICE)).isEmpty());

        assertTrue(await(store.claim(ALICE, "Alice", "vip", 1000, Long.MIN_VALUE)));
        assertTrue(await(store.claim(ALICE, "Alice", "daily", 2000, 2000)));

        KitClaim vip = await(store.find(ALICE, "vip")).orElseThrow();
        assertEquals(new KitClaim(ALICE, "Alice", "vip", 1000), vip);
        assertEquals(List.of("daily", "vip"),
                await(store.listForPlayer(ALICE)).stream().map(KitClaim::kitId).toList());
        assertTrue(await(store.find(BOB, "daily")).isEmpty());
        assertTrue(await(store.listForPlayer(BOB)).isEmpty());
    }

    @Test
    void claimIsConditionalOnTheOldTimestamp() throws Exception {
        assertTrue(await(store.claim(ALICE, "Alice", "daily", 2000, 2000)));
        // 2500 at threshold 1500 must not overwrite the row from 2000.
        assertFalse(await(store.claim(ALICE, "Alice", "daily", 2500, 1500)));
        assertEquals(2000, await(store.find(ALICE, "daily")).orElseThrow().claimedAt());

        // 3000 at threshold 2000 may overwrite, boundary included.
        assertTrue(await(store.claim(ALICE, "Alice", "daily", 3000, 2000)));
        assertEquals(3000, await(store.find(ALICE, "daily")).orElseThrow().claimedAt());

        // A later claim at the same clock threshold no longer wins.
        assertFalse(await(store.claim(ALICE, "Alice", "daily", 3000, 2000)));
        assertEquals(3000, await(store.find(ALICE, "daily")).orElseThrow().claimedAt());
    }

    @Test
    void oneTimeThresholdNeverOverwritesAnExistingRow() throws Exception {
        assertTrue(await(store.claim(ALICE, "Alice", "starter", 1000, Long.MIN_VALUE)));
        assertFalse(await(store.claim(ALICE, "Alice", "starter", 2000, Long.MIN_VALUE)));
        assertEquals(1000, await(store.find(ALICE, "starter")).orElseThrow().claimedAt());

        // A fresh row still wins with the one-time threshold.
        assertTrue(await(store.claim(BOB, "Bob", "starter", 500, Long.MIN_VALUE)));
        assertEquals(500, await(store.find(BOB, "starter")).orElseThrow().claimedAt());
    }

    @Test
    void revertDeletesAFreshRowOrRestoresThePreviousState() throws Exception {
        assertTrue(await(store.claim(ALICE, "Alice", "daily", 1000, 1000)));
        assertTrue(await(store.revert(ALICE, "Alice", "daily", 1000, null)));
        assertTrue(await(store.find(ALICE, "daily")).isEmpty());
        assertFalse(await(store.revert(ALICE, "Alice", "daily", 1000, null)));

        KitClaim previous = new KitClaim(ALICE, "Alice", "daily", 1000);
        assertTrue(await(store.claim(ALICE, "NewName", "daily", 2000, 1000)));
        assertTrue(await(store.revert(ALICE, "NewName", "daily", 2000, previous)));
        assertEquals(new KitClaim(ALICE, "Alice", "daily", 1000),
                await(store.find(ALICE, "daily")).orElseThrow());

        // Stale writtenAt no longer matches the row, so nothing is changed.
        assertFalse(await(store.revert(ALICE, "NewName", "daily", 9999, previous)));
        assertEquals(new KitClaim(ALICE, "Alice", "daily", 1000),
                await(store.find(ALICE, "daily")).orElseThrow());
    }

    @Test
    void resetMatchesPlayerNameCaseInsensitivelyOrUuidAndOnlyThatKit() throws Exception {
        await(store.claim(ALICE, "Alice", "daily", 1000, 1000));
        await(store.claim(ALICE, "Alice", "vip", 1000, Long.MIN_VALUE));
        await(store.claim(BOB, "Bob", "daily", 1000, 1000));

        assertEquals(1, await(store.reset("alice", "daily")));
        assertTrue(await(store.find(ALICE, "daily")).isEmpty());
        assertTrue(await(store.find(ALICE, "vip")).isPresent());
        assertTrue(await(store.find(BOB, "daily")).isPresent());

        assertEquals(1, await(store.reset(ALICE.toString(), "vip")));
        assertTrue(await(store.find(ALICE, "vip")).isEmpty());

        assertEquals(0, await(store.reset("Alice", "daily")));
        assertEquals(0, await(store.reset("Nobody", "daily")));
        assertTrue(await(store.find(BOB, "daily")).isPresent());
    }

    @Test
    void concurrentClaimsOnTheSameFreshRowHaveExactlyOneWinner() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    // Both claims are at the same instant; threshold 1000 is
                    // older than the written 2000 (as for a one-hour cooldown).
                    return await(store.claim(ALICE, "Alice", "daily", 2000, 1000));
                }));
            }
            start.countDown();
            int winners = 0;
            for (Future<Boolean> result : results) {
                winners += result.get(10, TimeUnit.SECONDS) ? 1 : 0;
            }
            assertEquals(1, winners);
            Optional<KitClaim> row = await(store.find(ALICE, "daily"));
            assertTrue(row.isPresent());
            assertEquals(2000, row.get().claimedAt());
            assertEquals("Alice", row.get().playerName());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void databaseFailuresPropagateToCallers() {
        database.close();
        ExecutionException error = assertThrows(ExecutionException.class,
                () -> await(store.find(ALICE, "daily")));
        assertTrue(error.getCause().getMessage().contains("closed"), error.toString());
    }
}
