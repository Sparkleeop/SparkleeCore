package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import dev.sparklee.core.module.modules.economy.EconomyModule;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.TextService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionHouseModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.module");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private ModuleManager manager(Path featuresDir) {
        return new ModuleManager(
                LOGGER, new TestScheduler(), PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(new ModuleDefinition(AuctionHouseModule.ID, AuctionHouseModule::new)));
    }

    private static ExtensionStatus status(ModuleManager manager, String id) {
        return manager.status().stream()
                .filter(status -> status.id().equals(id))
                .findFirst().orElseThrow();
    }

    private TextService textService() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        return text;
    }

    @Test
    void registryDeclaresAuctionHouseAfterEconomy() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        List<String> ids = definitions.stream().map(ModuleDefinition::id).toList();
        assertTrue(ids.indexOf("auctionhouse") > ids.indexOf(EconomyModule.ID), ids.toString());
        assertEquals(ids.size() - 1, ids.indexOf(AuctionHouseModule.ID), "auctionhouse is the last built-in");
        ModuleDefinition definition = definitions.stream()
                .filter(candidate -> candidate.id().equals(AuctionHouseModule.ID))
                .findFirst().orElseThrow();
        assertInstanceOf(AuctionHouseModule.class, definition.factory().get());
        assertEquals("auctionhouse", AuctionHouseModule.ID);
    }

    @Test
    void disabledFeatureStaysOutOfStatusWithoutCreatingAnything() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("auctionhouse.yml"), "enabled: false\n");
        ModuleManager manager = manager(features);
        manager.registerService(TextService.class, textService());

        manager.enableAll();

        ExtensionStatus status = status(manager, AuctionHouseModule.ID);
        assertEquals(ExtensionState.DISABLED, status.state());
        assertEquals(0, manager.enabledCount());
        assertEquals(0, manager.failedCount());
        assertEquals("enabled: false\n", Files.readString(features.resolve("auctionhouse.yml")));
        manager.disableAll();
    }

    @Test
    void missingTextServiceFailsOnlyAuctionHouse() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);

        manager.enableAll();

        ExtensionStatus status = status(manager, AuctionHouseModule.ID);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("text service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features.resolve("auctionhouse.yml")).contains("enabled: true"));
        manager.disableAll();
    }

    @Test
    void missingDatabaseServiceFailsOnlyAuctionHouse() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);
        manager.registerService(TextService.class, textService());
        EconomyService economy = new EconomyService();
        economy.publish(new FakeEconomy());
        manager.registerService(EconomyService.class, economy);

        manager.enableAll();

        ExtensionStatus status = status(manager, AuctionHouseModule.ID);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("database service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        manager.disableAll();
    }

    @Test
    void missingEconomyServiceFailsOnlyAuctionHouseWithClearMessage() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);
        manager.registerService(TextService.class, textService());
        DatabaseService database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(),
                new TestScheduler());
        database.start();
        try {
            manager.registerService(DatabaseService.class, database);

            manager.enableAll();

            ExtensionStatus status = status(manager, AuctionHouseModule.ID);
            assertEquals(ExtensionState.FAILED, status.state());
            assertTrue(status.detail().contains("economy service"), status.detail());
            assertTrue(status.detail().contains("not available"), status.detail());
            assertEquals(0, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            assertTrue(!Files.readString(features.resolve("auctionhouse.yml")).contains("max-price"),
                    "module must fail before touching its settings");
            manager.disableAll();
        } finally {
            database.close();
        }
    }

    @Test
    void economyServiceWithoutProviderFailsWithClearStartupMessage() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);
        manager.registerService(TextService.class, textService());
        DatabaseService database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(),
                new TestScheduler());
        database.start();
        try {
            manager.registerService(DatabaseService.class, database);
            manager.registerService(EconomyService.class, new EconomyService());

            manager.enableAll();

            ExtensionStatus status = status(manager, AuctionHouseModule.ID);
            assertEquals(ExtensionState.FAILED, status.state());
            assertTrue(status.detail().contains("active economy provider"), status.detail());
            assertTrue(status.detail().contains("economy did not start"), status.detail());
            assertEquals(0, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            manager.disableAll();
        } finally {
            database.close();
        }
    }

    @Test
    void invalidSettingsFailOnlyAuctionHouseWithConfigDetail() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("auctionhouse.yml"), "enabled: true\nmax-price: -5\n");
        ModuleManager manager = manager(features);
        manager.registerService(TextService.class, textService());
        DatabaseService database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(),
                new TestScheduler());
        database.start();
        try {
            manager.registerService(DatabaseService.class, database);
            EconomyService economy = new EconomyService();
            economy.publish(new FakeEconomy());
            manager.registerService(EconomyService.class, economy);

            manager.enableAll();

            ExtensionStatus status = status(manager, AuctionHouseModule.ID);
            assertEquals(ExtensionState.FAILED, status.state());
            assertTrue(status.detail().contains("max-price"), status.detail());
            assertEquals(0, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            manager.disableAll();
        } finally {
            database.close();
        }
    }
}
