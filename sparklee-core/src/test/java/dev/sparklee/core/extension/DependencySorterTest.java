package dev.sparklee.core.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.extension.ExtensionManifest;
import java.util.List;
import org.junit.jupiter.api.Test;

class DependencySorterTest {

    private static ExtensionManifest manifest(String id, String... depends) {
        return new ExtensionManifest(id, "1.0.0", "1.0", "com.example." + id + ".Main", List.of(depends));
    }

    private static List<String> ids(List<ExtensionManifest> manifests) {
        return manifests.stream().map(ExtensionManifest::id).toList();
    }

    @Test
    void ordersDependenciesFirst() {
        DependencySorter.Result result = DependencySorter.sort(List.of(
                manifest("app", "lib"),
                manifest("lib", "base"),
                manifest("base")));

        assertEquals(List.of("base", "lib", "app"), ids(result.order()));
        assertTrue(result.failures().isEmpty());
    }

    @Test
    void missingDependencyFailsOnlyDependents() {
        DependencySorter.Result result = DependencySorter.sort(List.of(
                manifest("app", "ghost"),
                manifest("child", "app"),
                manifest("solo")));

        assertEquals(List.of("solo"), ids(result.order()));
        assertTrue(result.failures().get("app").contains("missing dependency"));
        assertTrue(result.failures().get("child").contains("failed to load"));
    }

    @Test
    void cycleFailsOnlyCycleMembers() {
        DependencySorter.Result result = DependencySorter.sort(List.of(
                manifest("a", "b"),
                manifest("b", "a"),
                manifest("free")));

        assertEquals(List.of("free"), ids(result.order()));
        assertTrue(result.failures().get("a").contains("cycle"));
        assertTrue(result.failures().get("b").contains("cycle"));
    }

    @Test
    void independentExtensionsAreAlphabetical() {
        DependencySorter.Result result = DependencySorter.sort(List.of(
                manifest("zeta"), manifest("alpha"), manifest("mid")));

        assertEquals(List.of("alpha", "mid", "zeta"), ids(result.order()));
    }
}
