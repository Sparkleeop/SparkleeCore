package dev.sparklee.core.module.modules.rtp;

import java.util.Locale;

/** Formats cooldown durations for messages, menus and tab completion. */
public final class RtpTime {

    private RtpTime() {
    }

    /**
     * Formats a duration in milliseconds as a short human string such as
     * {@code 45s}, {@code 4m 12s}, {@code 2h 5m} or {@code 1d 3h}. Durations up
     * to one second (and non-positive ones) show as {@code 0s}.
     */
    public static String format(long millis) {
        if (millis <= 0) {
            return "0s";
        }
        long totalSeconds = (millis + 999L) / 1000L;
        long days = totalSeconds / 86_400L;
        long hours = (totalSeconds % 86_400L) / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (days > 0) {
            return hours > 0 ? days + "d " + hours + "h" : days + "d";
        }
        if (hours > 0) {
            return minutes > 0 ? hours + "h " + minutes + "m" : hours + "h";
        }
        if (minutes > 0) {
            return seconds > 0 ? minutes + "m " + seconds + "s" : minutes + "m";
        }
        return seconds + "s";
    }

    /** Formats a whole number of seconds with {@link #format(long)}. */
    public static String formatSeconds(long seconds) {
        return format(seconds * 1000L);
    }

    /** Formats a money amount without an economy provider, e.g. {@code 12.50}. */
    public static String plainMoney(double amount) {
        return String.format(Locale.ROOT, "%.2f", amount);
    }
}
