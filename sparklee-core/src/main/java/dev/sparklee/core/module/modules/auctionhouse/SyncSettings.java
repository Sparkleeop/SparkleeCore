package dev.sparklee.core.module.modules.auctionhouse;

/** Sweep, multi-server poll and crash-recovery lease timings in seconds. */
public record SyncSettings(int sweepSeconds, int pollSeconds, int pendingRecoverySeconds, int leaseSeconds) {

    public static SyncSettings defaults() {
        return new SyncSettings(60, 15, 60, 120);
    }
}
