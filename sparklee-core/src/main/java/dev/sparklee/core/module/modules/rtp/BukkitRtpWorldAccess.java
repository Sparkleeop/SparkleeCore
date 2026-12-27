package dev.sparklee.core.module.modules.rtp;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;

/**
 * Paper / Folia implementation of {@link RtpWorldAccess}: chunks load through
 * {@code World#getChunkAtAsync}, block scans run through the scheduler facade
 * on the owning region thread, and the landing spot itself is read with
 * ordinary synchronous block access only there.
 */
public final class BukkitRtpWorldAccess implements RtpWorldAccess {

    private final SparkleeScheduler scheduler;

    public BukkitRtpWorldAccess(SparkleeScheduler scheduler) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @Override
    public World world(String name) {
        if (Bukkit.getServer() == null || name == null) {
            return null;
        }
        return Bukkit.getWorld(name);
    }

    @Override
    public CompletableFuture<Boolean> chunkReady(World world, int chunkX, int chunkZ) {
        try {
            CompletableFuture<Chunk> future = world.getChunkAtAsync(chunkX, chunkZ);
            if (future == null) {
                return CompletableFuture.completedFuture(false);
            }
            return future.thenApply(chunk -> chunk != null);
        } catch (Throwable ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }

    @Override
    public void runAt(Location location, Runnable task) {
        scheduler.executeAtLocation(location, task);
    }

    @Override
    public Optional<SafetyInspector.Spot> findSpot(World world, int x, int z, SafetyInspector.Rules rules) {
        return SafetyInspector.findSpot(new WorldBlockSource(world), rules, x, z);
    }

    @Override
    public Location center(World world, Destination destination) {
        if (destination.hasCustomCenter()) {
            return new Location(world, destination.centerX(), 0, destination.centerZ());
        }
        return world.getSpawnLocation();
    }

    /** Synchronous block/biome view of one live world. Only use on the region thread owning the column. */
    private static final class WorldBlockSource implements SafetyInspector.BlockSource {

        private final World world;
        private final int minHeight;
        private final int maxHeight;
        private final boolean nether;

        WorldBlockSource(World world) {
            this.world = world;
            this.minHeight = world.getMinHeight();
            this.maxHeight = world.getMaxHeight();
            this.nether = world.getEnvironment() == World.Environment.NETHER;
        }

        @Override
        public Material materialAt(int x, int y, int z) {
            if (y < minHeight || y >= maxHeight) {
                return Material.AIR;
            }
            return world.getBlockAt(x, y, z).getType();
        }

        @Override
        public String biomeId(int x, int y, int z) {
            try {
                Biome biome = world.getBiome(x, y, z);
                if (biome != null) {
                    return biome.getKey().toString();
                }
            } catch (RuntimeException ignored) {
                // Fall through to "unknown": an unreadable biome never matches a blacklist entry.
            }
            return "unknown";
        }

        @Override
        public boolean solid(Material material) {
            return material != null && material.isSolid();
        }

        @Override
        public int minHeight() {
            return minHeight;
        }

        @Override
        public int maxHeight() {
            return maxHeight;
        }

        @Override
        public boolean isNether() {
            return nether;
        }
    }
}
