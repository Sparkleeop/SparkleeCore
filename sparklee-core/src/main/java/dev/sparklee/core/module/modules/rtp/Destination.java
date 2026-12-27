package dev.sparklee.core.module.modules.rtp;

import java.util.Objects;

/**
 * One RTP destination from {@code features/rtp.yml}: where it teleports, how
 * far from the center, how long the cooldown and warmup last, what it costs
 * and how its menu icon looks.
 *
 * @param id                lowercase destination id used on the command line
 * @param displayName       raw template shown to players, for example {@code &aOverworld}
 * @param world             world name the destination teleports into
 * @param enabled           false hides the destination as disabled and refuses teleports
 * @param slot              menu slot in the main menu and the admin list
 * @param permission        extra permission required in addition to {@code sparklee.rtp.use}; empty means none
 * @param minRadius         minimum distance from the center in blocks
 * @param maxRadius         maximum distance from the center in blocks
 * @param centerX           custom center X, or {@code null} to use the world spawn
 * @param centerZ           custom center Z, or {@code null} to use the world spawn
 * @param cooldownSeconds   cooldown in seconds; {@code -1} uses {@code settings.default-cooldown-seconds}
 * @param warmupSeconds     warmup in seconds; {@code -1} uses {@code settings.warmup-seconds}
 * @param cost              money charged through the shared economy; {@code 0} is free
 * @param icon              menu icon templates
 */
public record Destination(
        String id,
        String displayName,
        String world,
        boolean enabled,
        int slot,
        String permission,
        int minRadius,
        int maxRadius,
        Double centerX,
        Double centerZ,
        int cooldownSeconds,
        int warmupSeconds,
        double cost,
        RtpIcon icon) {

    public Destination {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(world, "world");
        permission = permission == null ? "" : permission.trim();
        Objects.requireNonNull(icon, "icon");
    }

    /** Cooldown actually applied: the destination override when >= 0, otherwise the global default. */
    public int effectiveCooldownSeconds(RtpConfig.Settings settings) {
        return cooldownSeconds >= 0 ? cooldownSeconds : settings.defaultCooldownSeconds();
    }

    /** Warmup actually applied: the destination override when >= 0, otherwise the global default. */
    public int effectiveWarmupSeconds(RtpConfig.Settings settings) {
        return warmupSeconds >= 0 ? warmupSeconds : settings.warmupSeconds();
    }

    public boolean hasCustomCenter() {
        return centerX != null && centerZ != null;
    }

    public Destination withEnabled(boolean newEnabled) {
        return new Destination(id, displayName, world, newEnabled, slot, permission, minRadius, maxRadius,
                centerX, centerZ, cooldownSeconds, warmupSeconds, cost, icon);
    }

    public Destination withMinRadius(int newMinRadius) {
        return new Destination(id, displayName, world, enabled, slot, permission, newMinRadius, maxRadius,
                centerX, centerZ, cooldownSeconds, warmupSeconds, cost, icon);
    }

    public Destination withMaxRadius(int newMaxRadius) {
        return new Destination(id, displayName, world, enabled, slot, permission, minRadius, newMaxRadius,
                centerX, centerZ, cooldownSeconds, warmupSeconds, cost, icon);
    }

    public Destination withCooldownSeconds(int newCooldownSeconds) {
        return new Destination(id, displayName, world, enabled, slot, permission, minRadius, maxRadius,
                centerX, centerZ, newCooldownSeconds, warmupSeconds, cost, icon);
    }
}
