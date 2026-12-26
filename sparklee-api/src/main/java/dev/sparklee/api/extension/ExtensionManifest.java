package dev.sparklee.api.extension;

import dev.sparklee.api.SparkleeApi;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * The {@code sparklee-extension.properties} manifest at the root of an
 * extension jar:
 *
 * <pre>
 * id=probe
 * version=0.1.0
 * api-version=1.0
 * main=dev.sparklee.extensions.probe.ProbeExtension
 * depends=core-lib, other-ext
 * </pre>
 *
 * <p>{@code depends} is optional and comma-separated; listed extensions load
 * (and enable) first. Parsing is strict about the required keys so a broken
 * jar fails with a clear reason instead of half-loading.
 */
public record ExtensionManifest(
        String id,
        String version,
        String apiVersion,
        String mainClass,
        List<String> depends) {

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z][a-z0-9_-]*");
    private static final Pattern CLASS_PATTERN = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+");

    public ExtensionManifest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(apiVersion, "apiVersion");
        Objects.requireNonNull(mainClass, "mainClass");
        depends = List.copyOf(depends);
    }

    /**
     * @throws IllegalArgumentException with a human-readable reason when a
     *                                  required key is missing or malformed
     */
    public static ExtensionManifest fromProperties(Properties properties) {
        String id = required(properties, "id").trim();
        if (!ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "invalid extension id '" + id + "' (use lowercase letters, digits, '-' and '_', starting with a letter)");
        }

        String version = required(properties, "version").trim();
        if (version.isBlank()) {
            throw new IllegalArgumentException("extension version must not be blank");
        }

        String apiVersion = required(properties, "api-version").trim();
        if (SparkleeApi.parse(apiVersion) == null) {
            throw new IllegalArgumentException(
                    "invalid api-version '" + apiVersion + "' (expected e.g. 1.0)");
        }

        String main = required(properties, "main").trim();
        if (!CLASS_PATTERN.matcher(main).matches()) {
            throw new IllegalArgumentException(
                    "invalid main class '" + main + "' (expected a fully qualified class name)");
        }

        List<String> depends = parseDepends(properties.getProperty("depends"));
        if (depends.contains(id)) {
            throw new IllegalArgumentException("extension '" + id + "' must not depend on itself");
        }

        return new ExtensionManifest(id, version, apiVersion, main, depends);
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("missing required manifest key '" + key + "'");
        }
        return value;
    }

    static List<String> parseDepends(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String part : raw.split("[,\\s]+")) {
            String dep = part.trim();
            if (dep.isEmpty()) {
                continue;
            }
            if (!ID_PATTERN.matcher(dep).matches()) {
                throw new IllegalArgumentException(
                        "invalid dependency id '" + dep + "' in depends (use lowercase letters, digits, '-' and '_')");
            }
            out.add(dep);
        }
        return List.copyOf(out);
    }
}
