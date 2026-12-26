package dev.sparklee.core.module.modules.tpa;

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

class TpaModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.tpa.module");

    @TempDir
    Path dataFolder;

    private ModuleManager manager(Path featuresDir) {
        return new ModuleManager(
                LOGGER, new TestScheduler(), PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(new ModuleDefinition(TpaModule.ID, TpaModule::new)));
    }

    private static ExtensionStatus tpaStatus(ModuleManager manager) {
        return manager.status().stream().filter(s -> s.id().equals(TpaModule.ID)).findFirst().orElseThrow();
    }

    @Test
    void registryDeclaresTpaAfterWarps() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        List<String> ids = definitions.stream().map(ModuleDefinition::id).toList();
        assertTrue(ids.indexOf("tpa") > ids.indexOf("warps"), ids.toString());
        ModuleDefinition tpa = definitions.stream()
                .filter(definition -> definition.id().equals(TpaModule.ID))
                .findFirst().orElseThrow();
        assertInstanceOf(TpaModule.class, tpa.factory().get());
        assertEquals("tpa", TpaModule.ID);
    }

    @Test
    void failsOnlyItselfWhenTextServiceIsMissing() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);

        manager.enableAll();

        ExtensionStatus status = tpaStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("text service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features.resolve("tpa.yml")).contains("enabled: true"));
        manager.disableAll();
    }

    @Test
    void invalidTimeoutFailsOnlyItself() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("tpa.yml"), "enabled: true\ntimeout-seconds: 0\n");
        ModuleManager manager = manager(features);
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        manager.registerService(TextService.class, text);

        manager.enableAll();

        ExtensionStatus status = tpaStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("timeout-seconds"), status.detail());
        assertEquals(1, manager.failedCount());
        manager.disableAll();
    }

    @Test
    void disabledInConfigStaysOutWithoutCreatingDataFolder() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("tpa.yml"), "enabled: false\n");
        ModuleManager manager = manager(features);

        manager.enableAll();

        assertEquals(ExtensionState.DISABLED, tpaStatus(manager).state());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.disabledCount());
        assertFalse(Files.exists(features.resolve("tpa")));
        manager.disableAll();
    }
}
