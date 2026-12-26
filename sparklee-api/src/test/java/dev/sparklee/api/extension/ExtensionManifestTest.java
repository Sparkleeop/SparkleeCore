package dev.sparklee.api.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Properties;
import org.junit.jupiter.api.Test;

class ExtensionManifestTest {

    private static Properties props(String... keyValues) {
        Properties properties = new Properties();
        for (int i = 0; i < keyValues.length; i += 2) {
            properties.setProperty(keyValues[i], keyValues[i + 1]);
        }
        return properties;
    }

    private static Properties valid() {
        return props(
                "id", "probe",
                "version", "0.1.0",
                "api-version", "1.0",
                "main", "dev.sparklee.extensions.probe.ProbeExtension");
    }

    @Test
    void parsesValidManifestWithoutDepends() {
        ExtensionManifest manifest = ExtensionManifest.fromProperties(valid());
        assertEquals("probe", manifest.id());
        assertEquals("0.1.0", manifest.version());
        assertEquals("1.0", manifest.apiVersion());
        assertEquals("dev.sparklee.extensions.probe.ProbeExtension", manifest.mainClass());
        assertTrue(manifest.depends().isEmpty());
    }

    @Test
    void parsesDependsList() {
        Properties properties = valid();
        properties.setProperty("depends", "core-lib, other-ext");
        ExtensionManifest manifest = ExtensionManifest.fromProperties(properties);
        assertEquals(java.util.List.of("core-lib", "other-ext"), manifest.depends());
    }

    @Test
    void rejectsMissingId() {
        Properties properties = valid();
        properties.remove("id");
        assertThrows(IllegalArgumentException.class, () -> ExtensionManifest.fromProperties(properties));
    }

    @Test
    void rejectsUppercaseId() {
        Properties properties = valid();
        properties.setProperty("id", "Probe");
        assertThrows(IllegalArgumentException.class, () -> ExtensionManifest.fromProperties(properties));
    }

    @Test
    void rejectsSelfDependency() {
        Properties properties = valid();
        properties.setProperty("depends", "probe");
        assertThrows(IllegalArgumentException.class, () -> ExtensionManifest.fromProperties(properties));
    }

    @Test
    void rejectsInvalidApiVersion() {
        Properties properties = valid();
        properties.setProperty("api-version", "next");
        assertThrows(IllegalArgumentException.class, () -> ExtensionManifest.fromProperties(properties));
    }
}
