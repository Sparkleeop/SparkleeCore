package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.extension.ExtensionState;
import dev.sparklee.core.extension.ExtensionStatus;
import dev.sparklee.core.module.ModuleDefinition;
import dev.sparklee.core.module.ModuleManager;
import dev.sparklee.core.module.ModuleRegistry;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.module.modules.auctionhouse.AuctionHouseModule;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.TextService;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.module");
    private static final String HEALTHY_ID = "healthy";

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private static final class HealthyModule implements SparkleeModule {
    }

    private static KitItemFactory stubFactory() {
        return (kit, ignored) -> kit.items().stream()
                .map(item -> (org.bukkit.inventory.ItemStack) new StubItem(
                        kit.id() + ":" + item.material().name(), item.amount()))
                .toList();
    }

    private ModuleManager manager(Path featuresDir, KitItemFactory factory) {
        return new ModuleManager(
                LOGGER, new TestScheduler(), PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(
                        new ModuleDefinition(KitsModule.ID, () -> new KitsModule(factory)),
                        new ModuleDefinition(HEALTHY_ID, HealthyModule::new)));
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

    private DatabaseService database() {
        DatabaseService database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(),
                new TestScheduler());
        database.start();
        return database;
    }

    private static final String VALID_KIT = """
            enabled: true
            kits:
              starter:
                name: "Starter"
                icon: CHEST
                items:
                  - { material: STONE, amount: 1 }
            """;

    @Test
    void registryAppendsKitsAfterExistingModules() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        List<String> ids = definitions.stream().map(ModuleDefinition::id).toList();
        assertTrue(ids.indexOf(KitsModule.ID) > ids.indexOf(AuctionHouseModule.ID), ids.toString());
        assertEquals(ids.size() - 1, ids.indexOf(KitsModule.ID), "kits is appended after existing entries");
        ModuleDefinition definition = definitions.stream()
                .filter(candidate -> candidate.id().equals(KitsModule.ID))
                .findFirst().orElseThrow();
        assertInstanceOf(KitsModule.class, definition.factory().get());
        assertEquals("kits", KitsModule.ID);
        assertEquals("sparklee.kits.use", KitsModule.PERMISSION_USE);
        assertEquals("sparklee.kits.admin", KitsModule.PERMISSION_ADMIN);
    }

    @Test
    void pluginYmlDeclaresKitsCommandsAndPermissions() throws Exception {
        YamlConfiguration yml = new YamlConfiguration();
        try (InputStream in = KitsModuleTest.class.getClassLoader().getResourceAsStream("plugin.yml")) {
            assertNotNull(in, "plugin.yml must be on the test classpath");
            yml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertEquals("sparklee.kits.use", yml.getString("commands.kits.permission"));
        assertEquals("sparklee.kits.use", yml.getString("commands.kit.permission"));
        assertEquals("/kits", yml.getString("commands.kits.usage"));
        assertNotNull(yml.getString("commands.kit.usage"));
        assertEquals(Boolean.TRUE, yml.get("permissions.sparklee.kits.use.default"));
        assertEquals("op", yml.getString("permissions.sparklee.kits.admin.default"));
    }

    @Test
    void disabledFeatureStaysOutWithoutCreatingAnything() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("kits.yml"), "enabled: false\n");
        ModuleManager manager = manager(features, stubFactory());
        manager.registerService(TextService.class, textService());

        manager.enableAll();

        ExtensionStatus status = status(manager, KitsModule.ID);
        assertEquals(ExtensionState.DISABLED, status.state());
        assertNull(status.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.disabledCount());
        assertEquals(0, manager.failedCount());
        assertEquals("enabled: false\n", Files.readString(features.resolve("kits.yml")));
        assertFalse(Files.exists(features.resolve("kits")), "no module data folder or config touched");
        manager.disableAll();
    }

    @Test
    void missingTextServiceFailsOnlyKits() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features, stubFactory());

        manager.enableAll();

        ExtensionStatus status = status(manager, KitsModule.ID);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("text service"), status.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features.resolve("kits.yml")).contains("enabled: true"));
        manager.disableAll();
    }

    @Test
    void missingDatabaseServiceFailsOnlyKits() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features, stubFactory());
        manager.registerService(TextService.class, textService());

        manager.enableAll();

        ExtensionStatus status = status(manager, KitsModule.ID);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("database service"), status.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        manager.disableAll();
    }

    @Test
    void invalidConfigFailsOnlyKitsWithClearReasonAndNoTable() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        String bad = "enabled: true\nkits:\n  starter:\n    name: Starter\n    icon: CHEST\n"
                + "    items:\n      - material: NOT_A_MATERIAL\n";
        Files.writeString(features.resolve("kits.yml"), bad);
        DatabaseService database = database();
        try {
            ModuleManager manager = manager(features, stubFactory());
            manager.registerService(TextService.class, textService());
            manager.registerService(DatabaseService.class, database);

            manager.enableAll();

            ExtensionStatus status = status(manager, KitsModule.ID);
            assertEquals(ExtensionState.FAILED, status.state());
            assertTrue(status.detail().contains("features/kits.yml"), status.detail());
            assertTrue(status.detail().contains("NOT_A_MATERIAL"), status.detail());
            assertTrue(status.detail().contains("not a valid item material"), status.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            assertEquals(bad, Files.readString(features.resolve("kits.yml")),
                    "invalid config must not get defaults appended");
            assertTrue(database.queryOne(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'sparklee_kits'",
                    row -> row.getString(1)).get(5, java.util.concurrent.TimeUnit.SECONDS).isEmpty());
            manager.disableAll();
        } finally {
            database.close();
        }
    }

    @Test
    void invalidServerItemFailsOnlyKitsBeforeTouchingTheDatabase() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("kits.yml"), VALID_KIT);
        KitItemFactory failingFactory = (kit, ignored) -> {
            throw new IllegalArgumentException("bad enchantment on this server");
        };
        DatabaseService database = database();
        try {
            ModuleManager manager = manager(features, failingFactory);
            manager.registerService(TextService.class, textService());
            manager.registerService(DatabaseService.class, database);

            manager.enableAll();

            ExtensionStatus status = status(manager, KitsModule.ID);
            assertEquals(ExtensionState.FAILED, status.state());
            assertTrue(status.detail().contains("invalid kit 'starter'"), status.detail());
            assertTrue(status.detail().contains("bad enchantment on this server"), status.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            assertTrue(database.queryOne(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'sparklee_kits'",
                    row -> row.getString(1)).get(5, java.util.concurrent.TimeUnit.SECONDS).isEmpty());
            manager.disableAll();
        } finally {
            database.close();
        }
    }
}
