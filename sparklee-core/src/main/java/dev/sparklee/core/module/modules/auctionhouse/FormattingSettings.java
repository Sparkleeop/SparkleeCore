package dev.sparklee.core.module.modules.auctionhouse;

/** Number abbreviation settings used by messages and GUIs. */
public record FormattingSettings(boolean abbreviateNumbers, double abbreviateThreshold) {

    public static FormattingSettings defaults() {
        return new FormattingSettings(true, 1_000_000.0);
    }
}
