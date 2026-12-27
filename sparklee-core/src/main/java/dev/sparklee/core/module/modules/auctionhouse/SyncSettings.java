package dev.sparklee.core.module.modules.auctionhouse;

/** Single-server periodic sweep timing in seconds. */
public record SyncSettings(int sweepSeconds) {

    public static SyncSettings defaults() {
        return new SyncSettings(60);
    }
}
