package dev.sparklee.core.platform;

import dev.sparklee.api.PlatformType;
import org.bukkit.Bukkit;

/**
 * Tells Paper and Folia apart at runtime.
 *
 * <p>Primary signal: Folia's server implementation class
 * {@code io.papermc.paper.threadedregions.RegionizedServer}, which plain
 * Paper does not have (the scheduler <em>interfaces</em> exist in the Paper
 * API on both, so they cannot be used for detection). Fallback: the server
 * brand name reported by Bukkit.
 */
public final class PlatformDetector {

    private static final String[] FOLIA_ONLY_CLASSES = {
        "io.papermc.paper.threadedregions.RegionizedServer",
        "io.papermc.paper.threadedregions.TickThread"
    };

    private PlatformDetector() {
    }

    public static PlatformType detect() {
        return detect(PlatformDetector.class.getClassLoader());
    }

    static PlatformType detect(ClassLoader classLoader) {
        for (String className : FOLIA_ONLY_CLASSES) {
            try {
                Class.forName(className, false, classLoader);
                return PlatformType.FOLIA;
            } catch (ClassNotFoundException | LinkageError ignored) {
                // Not Folia (or the class is unavailable) - try the next signal.
            }
        }
        try {
            if (Bukkit.getServer() != null && "Folia".equalsIgnoreCase(Bukkit.getName())) {
                return PlatformType.FOLIA;
            }
        } catch (Throwable ignored) {
            // No server yet (unit tests) - fall through to PAPER.
        }
        return PlatformType.PAPER;
    }
}
