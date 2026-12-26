package dev.sparklee.core.text;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * PlaceholderAPI bridge. PlaceholderAPI is an optional plugin: when it is not
 * installed (or its class cannot be reached) no hook is created and
 * {@code %placeholder%} text is simply left as written.
 *
 * <p>Reflection keeps PlaceholderAPI out of the compile classpath, so
 * SparkleeCore has no hard dependency on it and still works when it is absent.
 */
final class PapiPlaceholderHook implements PlaceholderHook {

    private static final String PLUGIN_NAME = "PlaceholderAPI";
    private static final String API_CLASS = "me.clip.placeholderapi.PlaceholderAPI";

    private final Method setPlaceholders;
    private final Logger logger;
    private final AtomicBoolean warned = new AtomicBoolean();

    private PapiPlaceholderHook(Method setPlaceholders, Logger logger) {
        this.setPlaceholders = setPlaceholders;
        this.logger = logger;
    }

    /**
     * @return a hook when PlaceholderAPI is installed and enabled, otherwise {@code null}
     */
    static PlaceholderHook detect(Logger logger) {
        try {
            if (Bukkit.getServer() == null || !Bukkit.getPluginManager().isPluginEnabled(PLUGIN_NAME)) {
                return null;
            }
            Class<?> api = Class.forName(API_CLASS);
            Method method = api.getMethod("setPlaceholders", Player.class, String.class);
            logger.info("PlaceholderAPI detected: placeholders in messages will be expanded for players");
            return new PapiPlaceholderHook(method, logger);
        } catch (Throwable ex) {
            logger.log(Level.FINE, "PlaceholderAPI not available; placeholders stay as written", ex);
            return null;
        }
    }

    @Override
    public String apply(Player player, String text) {
        try {
            Object result = setPlaceholders.invoke(null, player, text);
            return result instanceof String expanded ? expanded : text;
        } catch (InvocationTargetException ex) {
            if (warned.compareAndSet(false, true)) {
                logger.log(Level.WARNING,
                        "PlaceholderAPI failed to expand placeholders; leaving them as written from now on",
                        ex.getCause() != null ? ex.getCause() : ex);
            }
            return text;
        } catch (IllegalAccessException | RuntimeException ex) {
            if (warned.compareAndSet(false, true)) {
                logger.log(Level.WARNING, "PlaceholderAPI could not be called; placeholders stay as written", ex);
            }
            return text;
        }
    }
}
