package dev.sparklee.api.extension;

/**
 * Entry point of a Sparklee extension.
 *
 * <p>An extension is a plain jar dropped into the core {@code extensions}
 * folder - not a Bukkit plugin. Its {@code main} class (named in
 * {@code sparklee-extension.properties}) must implement this interface and
 * have a public no-argument constructor. The core instantiates it in its own
 * classloader, calls {@link #onEnable}, and later {@link #onDisable}.
 * {@link #onLoad} runs just before enable, for extensions that only need to
 * register something early.
 *
 * <p>Keep constructors free of server work: everything interesting belongs in
 * {@link #onEnable(SparkleeContext)}, and anything touching the world,
 * entities or other live state belongs inside a {@link
 * dev.sparklee.api.scheduler.SparkleeScheduler} task of the matching mode.
 */
public interface SparkleeExtension {

    default void onLoad(SparkleeContext context) {
    }

    default void onEnable(SparkleeContext context) {
    }

    default void onDisable(SparkleeContext context) {
    }
}
