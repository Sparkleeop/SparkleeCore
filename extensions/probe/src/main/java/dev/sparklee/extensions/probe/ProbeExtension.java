package dev.sparklee.extensions.probe;

import dev.sparklee.api.extension.SparkleeContext;
import dev.sparklee.api.extension.SparkleeExtension;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;

/**
 * Walking-skeleton probe: proves the scheduler facade from a real jar
 * extension on both Paper and Folia.
 *
 * <p>On enable it runs one task in each of the four modes, plus a delayed
 * global task and an async teleport:
 *
 * <ol>
 *   <li><b>global</b> - logs immediately, and again after a 20-tick delay.</li>
 *   <li><b>async</b> - logs from the async pool, touching no live state.</li>
 *   <li><b>region</b> - at world spawn: spawns a short-lived item display
 *       entity (no player needed, zero gravity, removed by the probe).</li>
 *   <li><b>entity</b> - on that entity: calls {@code teleportAsync} (Paper's
 *       future-based, chunk-loading teleport) on the owning thread and logs
 *       the outcome; the entity is then removed on the destination region
 *       thread. On both Paper and Folia 26.1.2 the result is {@code true}.</li>
 * </ol>
 *
 * <p>Every line is prefixed {@code [probe]} so smoke runs can grep for it.
 * If any mode is broken the server log shows it - that is the point.
 */
public final class ProbeExtension implements SparkleeExtension {

    @Override
    public void onEnable(SparkleeContext context) {
        SparkleeScheduler scheduler = context.scheduler();
        Logger log = context.logger();
        log.info("enabling (platform=" + context.platform() + ", api=" + context.apiVersion() + ")");

        // 1. Global mode: server-wide state, immediate and delayed.
        scheduler.executeGlobal(() -> log.info("[probe] global task ran on thread '" + thread() + "'"));
        scheduler.scheduleGlobalDelayed(
                () -> log.info("[probe] global delayed task ran on thread '" + thread() + "'"), 20L);

        // 2. Async mode: blocking work belongs here, live state does not.
        scheduler.executeAsync(() -> log.info("[probe] async task ran on thread '" + thread() + "'"));

        // 3+4. Region then entity mode, ending in an async teleport.
        World world = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
        if (world == null) {
            log.warning("[probe] no world loaded yet - skipping region/entity/async-teleport checks");
            return;
        }
        Location spawn = world.getSpawnLocation();
        scheduler.executeAtLocation(spawn, () -> {
            log.info("[probe] region task ran on thread '" + thread() + "' at spawn "
                    + format(spawn));

            // Zero-gravity display entity: no AI, no physics, nothing that
            // keeps ticking or cleaning itself up.
            Entity probe = world.spawnEntity(
                    spawn.clone().add(0, 2, 0), EntityType.ITEM_DISPLAY);
            log.info("[probe] spawned probe entity " + probe.getType()
                    + " id=" + probe.getEntityId());

            Location destination = spawn.clone().add(0, 5, 0);
            boolean accepted = scheduler.executeForEntity(probe, () -> {
                log.info("[probe] entity task ran on thread '" + thread() + "' for "
                        + probe.getType());

                // Async teleport: teleportAsync is Paper's future-based,
                // chunk-loading teleport. Started right away on the owning
                // entity thread: observed on real 26.1.2 servers, waiting a
                // few ticks lets a headless spawn chunk go inactive (the
                // entity turns invalid and the result is false), and on
                // Folia calling teleportAsync from the async pool thread
                // also completed false. From this thread both Paper and
                // Folia complete with result=true and the entity moves.
                // The completion only logs plain values (safe anywhere);
                // reading the entity and removing it happens on the region
                // thread owning the destination.
                log.info("[probe] async teleport starting on thread '" + thread() + "' to "
                        + format(destination));
                probe.teleportAsync(destination).whenComplete((result, error) -> {
                    if (error != null) {
                        log.warning("[probe] async teleport failed: " + error);
                    } else if (Boolean.TRUE.equals(result)) {
                        log.info("[probe] async teleport finished result=true"
                                + " on thread '" + thread() + "'");
                    } else {
                        log.warning("[probe] async teleport returned result=false"
                                + " on thread '" + thread() + "'");
                    }
                    scheduler.executeAtLocation(destination, () -> {
                        log.info("[probe] teleport landed, entity at "
                                + format(probe.getLocation()) + " on thread '" + thread() + "'");
                        if (probe.isValid()) {
                            probe.remove();
                        }
                        log.info("[probe] probe entity removed");
                    });
                });
            });
            if (!accepted) {
                log.warning("[probe] entity scheduler already retired the probe entity; removing it from region task");
                probe.remove();
            }
        });
    }

    @Override
    public void onDisable(SparkleeContext context) {
        context.logger().info("[probe] disabling");
    }

    private static String thread() {
        return Thread.currentThread().getName();
    }

    private static String format(Location location) {
        return String.format("%.1f, %.1f, %.1f", location.getX(), location.getY(), location.getZ());
    }
}
