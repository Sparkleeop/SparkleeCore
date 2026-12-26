package dev.sparklee.core.module.modules.lagclearer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.module.modules.lagclearer.LagTestFixtures.FakeEntity;
import dev.sparklee.core.module.modules.lagclearer.LagTestFixtures.FakeItem;
import dev.sparklee.core.testsupport.TestScheduler;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

class LagClearerTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.lagclearer");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static LagClearer clearer(TestScheduler scheduler, Supplier<? extends Collection<? extends World>> worlds) {
        return new LagClearer(scheduler, LOGGER, worlds);
    }

    @Test
    void clearsOnlyDroppedItemsChunkByChunkAtEachChunkLocation() {
        TestScheduler scheduler = new TestScheduler();

        List<Chunk> worldAChunks = new ArrayList<>();
        World worldA = LagTestFixtures.world("world_a", worldAChunks);
        FakeItem item1 = LagTestFixtures.item();
        FakeItem item2 = LagTestFixtures.item();
        FakeEntity zombie = LagTestFixtures.otherEntity();
        worldAChunks.add(LagTestFixtures.chunk(worldA, 0, 0, item1.entity, zombie.entity, item2.entity));
        FakeEntity armorStand = LagTestFixtures.otherEntity();
        worldAChunks.add(LagTestFixtures.chunk(worldA, -2, 3, armorStand.entity));

        List<Chunk> worldBChunks = new ArrayList<>();
        World worldB = LagTestFixtures.world("world_b", worldBChunks);
        FakeItem item3 = LagTestFixtures.item();
        FakeEntity itemFrame = LagTestFixtures.otherEntity();
        worldBChunks.add(LagTestFixtures.chunk(worldB, 1, 1, itemFrame.entity, item3.entity));

        LagClearer clearer = clearer(scheduler, () -> List.of(worldA, worldB));
        List<LagClearer.Result> results = new ArrayList<>();
        clearer.clear(results::add);

        assertEquals(List.of(new LagClearer.Result(3, 3)), results);
        assertTrue(item1.removed);
        assertTrue(item2.removed);
        assertTrue(item3.removed);
        assertFalse(zombie.removed, "mobs are never removed");
        assertFalse(armorStand.removed, "armor stands are never removed");
        assertFalse(itemFrame.removed, "item frames are never removed");

        List<Location> locations = scheduler.atLocations();
        assertEquals(3, locations.size(), "one region task per loaded chunk");
        assertEquals(List.of(0, -32, 16), locations.stream().map(loc -> loc.getBlockX()).toList());
        assertEquals(List.of(0, 48, 16), locations.stream().map(loc -> loc.getBlockZ()).toList());
        assertEquals(List.of(worldA, worldA, worldB), locations.stream().map(Location::getWorld).toList());
        assertEquals(0, locations.get(0).getBlockY(), "the y coordinate does not matter for region ownership");
    }

    @Test
    void emptyWorldsOrNoLoadedChunksCompletesWithZeroes() {
        TestScheduler scheduler = new TestScheduler();
        World emptyWorld = LagTestFixtures.world("empty", new ArrayList<>());

        List<LagClearer.Result> noWorlds = new ArrayList<>();
        clearer(scheduler, List::of).clear(noWorlds::add);
        assertEquals(List.of(new LagClearer.Result(0, 0)), noWorlds);

        List<LagClearer.Result> noChunks = new ArrayList<>();
        clearer(scheduler, () -> List.of(emptyWorld)).clear(noChunks::add);
        assertEquals(List.of(new LagClearer.Result(0, 0)), noChunks);
        assertTrue(scheduler.atLocations().isEmpty(), "no chunk means no region task");
    }

    @Test
    void failingChunkIsLoggedAndDoesNotStopCompletion() {
        TestScheduler scheduler = new TestScheduler();
        List<Chunk> chunks = new ArrayList<>();
        World world = LagTestFixtures.world("world", chunks);
        FakeItem item = LagTestFixtures.item();
        chunks.add(LagTestFixtures.chunk(world, 0, 0, item.entity));
        chunks.add(LagTestFixtures.failingChunk(world, 1, 0));

        List<LagClearer.Result> results = new ArrayList<>();
        clearer(scheduler, () -> List.of(world)).clear(results::add);

        assertEquals(List.of(new LagClearer.Result(1, 2)), results);
        assertTrue(item.removed);
    }

    @Test
    void automaticLoopClearsAfterTheIntervalThenReschedules() {
        TestScheduler scheduler = new TestScheduler();
        List<Chunk> chunks = new ArrayList<>();
        World world = LagTestFixtures.world("world", chunks);
        FakeItem item = LagTestFixtures.item();
        chunks.add(LagTestFixtures.chunk(world, 0, 0, item.entity));

        LagClearer clearer = clearer(scheduler, () -> List.of(world));
        clearer.start(100L);

        assertEquals(1, scheduler.delayedGlobal().size());
        assertEquals(100L, scheduler.delayedGlobal().get(0).delayTicks());
        assertFalse(scheduler.delayedGlobal().get(0).handle().isCancelled());
        assertFalse(item.removed, "nothing is cleared before the delay elapses");

        assertEquals(1, scheduler.runGlobalDelayed());
        assertTrue(item.removed);
        assertEquals(1, scheduler.delayedGlobal().size(), "another clear is queued after the first finishes");
        assertEquals(100L, scheduler.delayedGlobal().get(0).delayTicks());
        assertFalse(scheduler.delayedGlobal().get(0).handle().isCancelled());

        clearer.stop();
        assertTrue(scheduler.delayedGlobal().get(0).handle().isCancelled());
        assertEquals(0, scheduler.runGlobalDelayed(), "cancelled tasks never run");
        assertTrue(scheduler.delayedGlobal().isEmpty(), "stopping does not schedule anything new");
    }

    @Test
    void stopCancelsPendingTaskAndStartRejectsNonPositiveIntervals() {
        TestScheduler scheduler = new TestScheduler();
        World world = LagTestFixtures.world("world", new ArrayList<>());
        LagClearer clearer = clearer(scheduler, () -> List.of(world));

        assertThrows(IllegalArgumentException.class, () -> clearer.start(0L));
        assertThrows(IllegalArgumentException.class, () -> clearer.start(-20L));
        assertTrue(scheduler.delayedGlobal().isEmpty());

        // Stopping before starting is a harmless no-op.
        clearer.stop();

        clearer.start(20L);
        assertFalse(scheduler.delayedGlobal().get(0).handle().isCancelled());
        clearer.stop();
        assertTrue(scheduler.delayedGlobal().get(0).handle().isCancelled());
        assertFalse(scheduler.delayedGlobal().get(0).handle().isRepeatingTask());
    }
}
