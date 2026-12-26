package dev.sparklee.core.module;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The {@code features/<id>.yml} convention for built-in modules.
 *
 * <ul>
 *   <li>Config file: {@code plugins/SparkleeCore/features/<id>.yml}.</li>
 *   <li>Top-level boolean {@code enabled}. Missing file is created with
 *       {@code enabled: true}; a missing key also defaults to {@code true}.
 *       Any other value fails only that module with a clear reason.</li>
 *   <li>The {@code enabled} key belongs to the core. Every other key belongs
 *       to the module, which reads and writes it through
 *       {@link ModuleContext#configFile()}.</li>
 *   <li>Module data lives in the sibling folder
 *       {@code plugins/SparkleeCore/features/<id>/} (the context's
 *       {@code dataFolder()}). The core creates it when enabling.</li>
 * </ul>
 *
 * @param file    the module's config file
 * @param enabled the parsed {@code enabled} toggle
 */
public record FeatureConfig(Path file, boolean enabled) {

    private static final String NEW_FILE_TEMPLATE =
            "# SparkleeCore feature toggle.\n"
            + "# Set enabled to false to turn this feature off.\n"
            + "enabled: true\n";

    /**
     * Loads {@code features/<id>.yml}, creating it with {@code enabled: true}
     * when it does not exist yet.
     *
     * @throws IOException              when the folder or file cannot be read or created
     * @throws IllegalArgumentException when the YAML or the {@code enabled} value is invalid
     */
    public static FeatureConfig loadOrCreate(Path featuresDir, String id) throws IOException {
        Path file = featuresDir.resolve(id + ".yml");
        if (Files.notExists(file)) {
            Files.createDirectories(featuresDir);
            Files.writeString(file, NEW_FILE_TEMPLATE, StandardCharsets.UTF_8);
        }

        YamlConfiguration yaml = new YamlConfiguration();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            yaml.load(reader);
        } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
            throw new IllegalArgumentException(
                    "features/" + id + ".yml is not valid YAML: " + ex.getMessage(), ex);
        }

        boolean enabled = true;
        if (yaml.contains("enabled")) {
            if (!yaml.isBoolean("enabled")) {
                throw new IllegalArgumentException(
                        "features/" + id + ".yml: 'enabled' must be true or false");
            }
            enabled = yaml.getBoolean("enabled");
        }
        return new FeatureConfig(file, enabled);
    }
}
