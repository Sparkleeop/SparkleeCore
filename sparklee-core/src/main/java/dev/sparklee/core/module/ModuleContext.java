package dev.sparklee.core.module;

import dev.sparklee.api.extension.SparkleeContext;
import java.nio.file.Path;

/**
 * Context handed to a built-in module.
 *
 * <p>Same surface as an extension's {@link SparkleeContext} - scheduler,
 * platform, logger, data folder and API version - plus the module's own
 * toggle file and access to shared services registered with the core.
 */
public interface ModuleContext extends SparkleeContext {

    /**
     * The module's config file: {@code plugins/SparkleeCore/features/<id>.yml}.
     * The core creates it with {@code enabled: true} on first enable; the
     * {@code enabled} key belongs to the core, every other key belongs to the
     * module.
     */
    Path configFile();

    /**
     * Returns the shared core service registered for {@code type}, or
     * {@code null} when no such service is registered.
     *
     * <p>Example: {@code TextService text = context.service(TextService.class);}
     *
     * @param type service class (not null)
     */
    <T> T service(Class<T> type);
}
