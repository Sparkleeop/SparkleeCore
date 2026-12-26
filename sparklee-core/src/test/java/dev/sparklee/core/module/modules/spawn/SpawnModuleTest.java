package dev.sparklee.core.module.modules.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.core.extension.ExtensionState;
import dev.sparklee.core.extension.ExtensionStatus;
import dev.sparklee.core.module.ModuleDefinition;
import dev.sparklee.core.module.ModuleManager;
import dev.sparklee.core.module.ModuleRegistry;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.TextService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpawnModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.spawn.module");

    @TempDir
    Path dataFolder;

    private ModuleManager manager(Path featuresDir) {
        return new ModuleManager(
                LOGGER, new TestScheduler(), PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(new ModuleDefinition(SpawnModule.ID, SpawnModule::new)));
    }

    private static ExtensionStatus spawnStatus(ModuleManager manager) {
        return manager.status().stream().filter(s -> s.id().equals(SpawnModule.ID)).findFirst().orElseThrow();
    }

    @Test
    void registryDeclaresSpawnAfterLagClearer() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        List<String> ids = definitions.stream().map(ModuleDefinition::id).toList();
        assertTrue(ids.indexOf("spawn") > ids.indexOf("lagclearer"), ids.toString());
        ModuleDefinition spawn = definitions.stream()
                .filter(definition -> definition.id().equals(SpawnModule.ID))
                .findFirst().orElseThrow();
        assertInstanceOf(SpawnModule.class, spawn.factory().get());
        assertEquals("spawn", SpawnModule.ID);
    }

    @Test
    void failsOnlyItselfWhenTextServiceIsMissing() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);

        manager.enableAll();

        ExtensionStatus status = spawnStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("text service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features.resolve("spawn.yml")).contains("enabled: true"));
        manager.disableAll();
    }

    @Test
    void failsOnlyItselfWhenDatabaseServiceIsMissing() {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        manager.registerService(TextService.class, text);

        manager.enableAll();

        ExtensionStatus status = spawnStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("database service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        manager.disableAll();
    }

    @Test
    void disabledInConfigStaysOutWithoutCreatingDataFolder() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("spawn.yml"), "enabled: false\n");
        ModuleManager manager = manager(features);

        manager.enableAll();

        assertEquals(ExtensionState.DISABLED, spawnStatus(manager).state());
        assertEquals(0, manager.enabledCount());
        assertEquals(0, manager.failedCount());
        assertEquals(1, manager.disabledCount());
        assertFalse(Files.exists(features.resolve("spawn")));
        manager.disableAll();
    }
}
