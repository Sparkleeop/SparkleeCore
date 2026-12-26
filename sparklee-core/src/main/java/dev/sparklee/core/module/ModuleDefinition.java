package dev.sparklee.core.module;

import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Declares one built-in module: its feature id and how to create it.
 *
 * <p>The id names the toggle file {@code features/<id>.yml} and the data
 * folder {@code features/<id>/}, so it follows the same rule as extension
 * ids: lowercase letters, digits, {@code -} and {@code _}, starting with a
 * letter. The supplier creates a fresh module instance and may close over
 * shared services.
 *
 * @param id      feature id, for example {@code homes}
 * @param factory creates the module
 */
public record ModuleDefinition(String id, Supplier<? extends SparkleeModule> factory) {

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z][a-z0-9_-]*");

    public ModuleDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(factory, "factory");
        if (!ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "invalid module id '" + id + "' (use lowercase letters, digits, '-' and '_', starting with a letter)");
        }
    }
}
