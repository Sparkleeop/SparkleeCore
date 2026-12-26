package dev.sparklee.core.module.modules.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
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

class EconomyModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.economy.module");

    @TempDir
    Path dataFolder;

    private ModuleManager manager(Path featuresDir) {
        return new ModuleManager(
                LOGGER, new TestScheduler(Runnable::run), PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(new ModuleDefinition(EconomyModule.ID, EconomyModule::new)));
    }

    private static ExtensionStatus economyStatus(ModuleManager manager) {
        return manager.status().stream()
                .filter(status -> status.id().equals(EconomyModule.ID))
                .findFirst().orElseThrow();
    }

    private TextService textService() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        return text;
    }

    @Test
    void registryDeclaresEconomyAfterSpawn() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        List<String> ids = definitions.stream().map(ModuleDefinition::id).toList();
        assertTrue(ids.indexOf("economy") > ids.indexOf("spawn"), ids.toString());
        ModuleDefinition definition = definitions.stream()
                .filter(candidate -> candidate.id().equals(EconomyModule.ID))
                .findFirst().orElseThrow();
        assertInstanceOf(EconomyModule.class, definition.factory().get());
        assertEquals("economy", EconomyModule.ID);
    }

    @Test
    void failsOnlyItselfWhenTextServiceIsMissing() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);

        manager.enableAll();

        ExtensionStatus status = economyStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("text service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features.resolve("economy.yml")).contains("enabled: true"));
        manager.disableAll();
    }

    @Test
    void forcedSparkleeFailsWithoutTheDatabaseService() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("economy.yml"), "enabled: true\nmode: sparklee\n");
        ModuleManager manager = manager(features);
        manager.registerService(TextService.class, textService());

        manager.enableAll();

        ExtensionStatus status = economyStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("database service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        String config = Files.readString(features.resolve("economy.yml"));
        assertTrue(config.contains("starting-balance: 100.0"));
        assertTrue(config.contains("currency-symbol: \"$\""));
        manager.disableAll();
    }

    @Test
    void forcedVaultModeFailsWhenNoVaultProviderExists() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("economy.yml"), "enabled: true\nmode: vault\n");
        ModuleManager manager = manager(features);
        manager.registerService(TextService.class, textService());

        manager.enableAll();

        ExtensionStatus status = economyStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("forced"), status.detail());
        assertTrue(status.detail().contains("Vault"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        manager.disableAll();
    }

    @Test
    void invalidModeFailsWithConfigDetail() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("economy.yml"), "enabled: true\nmode: bogus\n");
        ModuleManager manager = manager(features);
        manager.registerService(TextService.class, textService());

        manager.enableAll();

        ExtensionStatus status = economyStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("mode"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        manager.disableAll();
    }

    @Test
    void disabledInConfigStaysOutWithoutCreatingDataFolder() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("economy.yml"), "enabled: false\n");
        ModuleManager manager = manager(features);

        manager.enableAll();

        assertEquals(ExtensionState.DISABLED, economyStatus(manager).state());
        assertEquals(0, manager.enabledCount());
        assertEquals(0, manager.failedCount());
        assertEquals(1, manager.disabledCount());
        assertFalse(Files.exists(features.resolve("economy")));
        manager.disableAll();
    }
}
