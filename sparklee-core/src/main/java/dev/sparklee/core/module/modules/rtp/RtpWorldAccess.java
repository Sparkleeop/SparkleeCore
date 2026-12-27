package dev.sparklee.core.module.modules.rtp;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * Seam between the RTP controller and live server world access, so chunk
 * loading, region-thread block scans and teleport-target construction can be
 * exercised with fakes in unit tests.
 *
 * <p>On a live server every method touches the world exactly where Paper and
 * Folia allow it: chunks load asynchronously, and {@link #findSpot} runs on
 * the region thread owning the column because the controller invokes it
 * through {@link #runAt}.
 */
public interface RtpWorldAccess {

    /** Loaded world by name, or {@code null} when it is not loaded. */
    World world(String name);

    /**
     * Asks the world to load the chunk asynchronously. The returned future
     * completes with {@code true} when the chunk is ready to be scanned.
     */
    CompletableFuture<Boolean> chunkReady(World world, int chunkX, int chunkZ);

    /** Runs {@code task} on the region thread owning {@code location}. */
    void runAt(Location location, Runnable task);

    /** Scans the column at {@code (x, z)} for the highest safe spot. Must run on that column's region thread. */
    Optional<SafetyInspector.Spot> findSpot(World world, int x, int z, SafetyInspector.Rules rules);

    /** Search center for a destination: its configured center, otherwise the world spawn. */
    Location center(World world, Destination destination);
}
