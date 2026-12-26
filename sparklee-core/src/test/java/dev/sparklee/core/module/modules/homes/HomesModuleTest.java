package dev.sparklee.core.module.modules.homes;

import dev.sparklee.core.testsupport.TestScheduler;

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
import dev.sparklee.core.text.TextService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HomesModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.homes.module");

    @TempDir
    Path dataFolder;

    private ModuleManager manager(Path featuresDir, TestScheduler scheduler) {
        return new ModuleManager(
                LOGGER, scheduler, PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(new ModuleDefinition(HomesModule.ID, HomesModule::new)));
    }

    private static ExtensionStatus homesStatus(ModuleManager manager) {
        return manager.status().stream().filter(s -> s.id().equals(HomesModule.ID)).findFirst().orElseThrow();
    }

    @Test
    void registryDeclaresHomesFirst() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        assertFalse(definitions.isEmpty());
        assertEquals("homes", definitions.get(0).id());
        assertInstanceOf(HomesModule.class, definitions.get(0).factory().get());
        assertEquals("homes", HomesModule.ID);
    }

    @Test
    void failsOnlyItselfWhenTextServiceIsMissing() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features, new TestScheduler());

        manager.enableAll();

        ExtensionStatus status = homesStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("text service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features.resolve("homes.yml")).contains("enabled: true"));
        manager.disableAll();
    }

    @Test
    void failsOnlyItselfWhenDatabaseServiceIsMissing() {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features, new TestScheduler());
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        manager.registerService(TextService.class, text);

        manager.enableAll();

        ExtensionStatus status = homesStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("database service"), status.detail());
        assertTrue(Files.isDirectory(features.resolve("homes")));
        manager.disableAll();
    }

    @Test
    void disabledInConfigStaysOutWithoutCreatingDataFolder() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("homes.yml"), "enabled: false\n");
        ModuleManager manager = manager(features, new TestScheduler());

        manager.enableAll();

        assertEquals(ExtensionState.DISABLED, homesStatus(manager).state());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.disabledCount());
        assertEquals(0, manager.failedCount());
        assertFalse(Files.exists(features.resolve("homes")));
        manager.disableAll();
    }
}
