package dev.sparklee.api.extension;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import java.nio.file.Path;
import java.util.logging.Logger;

/**
 * Everything an extension needs from the core, handed in at load time.
 */
public interface SparkleeContext {

    /** Scheduling facade for global, region, entity and async work. */
    SparkleeScheduler scheduler();

    PlatformType platform();

    /** Logger named after the extension, for example {@code SparkleeCore.probe}. */
    Logger logger();

    /** Private folder for this extension's files; created by the core. */
    Path dataFolder();

    /** Sparklee API version of the running core, for example {@code 1.0}. */
    String apiVersion();
}
