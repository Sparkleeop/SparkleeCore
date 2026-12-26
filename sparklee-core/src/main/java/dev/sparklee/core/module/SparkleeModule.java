package dev.sparklee.core.module;

/**
 * Entry point of a built-in module shipped inside the SparkleeCore jar.
 *
 * <p>Same lifecycle as a jar extension ({@link
 * dev.sparklee.api.extension.SparkleeExtension}):
 *
 * <ol>
 *   <li>{@link #onLoad(ModuleContext)} then {@link #onEnable(ModuleContext)}
 *       when the module is enabled, in registry order;</li>
 *   <li>{@link #onDisable(ModuleContext)} at shutdown, in reverse order.</li>
 * </ol>
 *
 * <p>A module is enabled only when its {@code features/<id>.yml} says
 * {@code enabled: true} (or the file/key is absent). A module that throws
 * disables only itself; later modules still enable.
 */
public interface SparkleeModule {

    default void onLoad(ModuleContext context) {
    }

    default void onEnable(ModuleContext context) {
    }

    default void onDisable(ModuleContext context) {
    }
}
