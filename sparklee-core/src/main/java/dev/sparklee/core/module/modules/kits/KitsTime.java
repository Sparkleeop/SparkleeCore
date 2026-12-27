package dev.sparklee.core.module.modules.kits;

/** Formats kit cooldown durations in the same short style as auction timers. */
public final class KitsTime {

    private KitsTime() {
    }

    /** Short remaining time, for example {@code 2d 4h}, {@code 3m 12s}, {@code 45s}; never {@code 0s} for a live cooldown. */
    public static String formatRemaining(long millis) {
        if (millis <= 0) {
            return "0s";
        }
        long seconds = (millis + 999L) / 1000L;
        long days = seconds / 86_400L;
        long hours = (seconds % 86_400L) / 3_600L;
        long minutes = (seconds % 3_600L) / 60L;
        long secs = seconds % 60L;
        if (days > 0) {
            return days + "d " + hours + "h";
        }
        if (hours > 0) {
            return hours + "h " + minutes + "m";
        }
        if (minutes > 0) {
            return minutes + "m " + secs + "s";
        }
        return secs + "s";
    }
}
