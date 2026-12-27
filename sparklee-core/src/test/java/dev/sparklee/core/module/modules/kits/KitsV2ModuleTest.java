package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.extension.ExtensionState;
import dev.sparklee.core.extension.ExtensionStatus;
import dev.sparklee.core.module.ModuleDefinition;
import dev.sparklee.core.module.ModuleManager;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.module.modules.kits.KitsV2TestSupport.FakeBank;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.TextService;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsV2ModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.v2module");
    private static final String HEALTHY_ID = "healthy";

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private static final class HealthyModule implements SparkleeModule {
    }

    private static final String FIRST_JOIN_CONFIG = """
            enabled: true
            settings:
              short-commands: true
              first-join-kit: first
              drop-on-full: false
            defaults:
              cooldown-seconds: 0
              one-time: false
              permission: "sparklee.kits.<kit>"
              drop-on-full: false
              price: 0
            kits:
              first:
                name: "&aFirst"
                icon: CHEST
                permission: ""
                one-time: true
                items:
                  - { material: STONE, amount: 1 }
            """;

    private static final String STARTER_CONFIG = """
            enabled: true
            settings:
              short-commands: true
            kits:
              starter:
                name: "&6Starter"
                icon: CHEST
                permission: ""
                order: 1
                cooldown-seconds: 60
                items:
                  - { material: STONE_SWORD, amount: 1 }
            """;

    private static final String VALID_MAIN_MENU = """
            title: "&6Kits"
            size: 27
            content-slots: [10, 11]
            kits:
              category: ""
            items: []
            """;

    private ModuleManager manager(Path featuresDir, KitItemFactory factory) {
        return new ModuleManager(
                LOGGER, new TestScheduler(), PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(
                        new ModuleDefinition(KitsModule.ID, () -> new KitsModule(factory)),
                        new ModuleDefinition(HEALTHY_ID, HealthyModule::new)));
    }

    private TextService textService() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        return text;
    }

    private DatabaseService database() {
        DatabaseService database = new DatabaseService(dataFolder.resolve("db"), LOGGER,
                DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        return database;
    }

    private static ExtensionStatus status(ModuleManager manager, String id) {
        return manager.status().stream()
                .filter(status -> status.id().equals(id))
                .findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static KitsModule moduleInstance(ModuleManager manager) throws Exception {
        Field modulesField = ModuleManager.class.getDeclaredField("modulesById");
        modulesField.setAccessible(true);
        Map<String, Object> modules = (Map<String, Object>) modulesField.get(manager);
        Object loaded = modules.get(KitsModule.ID);
        assertNotNull(loaded, "kits module entry must exist");
        Field instanceField = loaded.getClass().getDeclaredField("instance");
        instanceField.setAccessible(true);
        return assertInstanceOf(KitsModule.class, instanceField.get(loaded));
    }

    private boolean tableExists(DatabaseService database, String name) throws Exception {
        return database.queryOne(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?",
                row -> row.getString(1), name).get(5, TimeUnit.SECONDS).isPresent();
    }

    @Test
    void freshInstallGeneratesDefaultConfigMenusLanguageAndBothTables() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        DatabaseService database = database();
        ModuleManager manager = manager(features, KitsV2TestSupport.stubFactory());
        manager.registerService(TextService.class, textService());
        manager.registerService(DatabaseService.class, database);
        try {
            manager.enableAll();

            assertEquals(ExtensionState.ENABLED, status(manager, KitsModule.ID).state());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(2, manager.enabledCount());
            assertEquals(0, manager.failedCount());

            Path configFile = features.resolve("kits.yml");
            String configText = Files.readString(configFile);
            assertTrue(configText.contains("enabled: true"), configText);
            assertTrue(configText.contains("kits: {}"), configText);
            assertTrue(configText.contains("settings:"), configText);
            assertTrue(configText.contains("first-join-kit:"), configText);
            assertTrue(configText.contains("menus-folder: kits"), configText);

            Path mainMenu = dataFolder.resolve("kits/main.yml");
            assertTrue(Files.isRegularFile(mainMenu), "default menu must be generated");
            String menuText = Files.readString(mainMenu);
            assertTrue(menuText.contains("content-slots:"), menuText);
            assertTrue(menuText.contains("prev-page"), menuText);
            assertTrue(menuText.contains("next-page"), menuText);

            Path language = dataFolder.resolve("lang/kits/en.yml");
            assertTrue(Files.isRegularFile(language), "kits language file must be generated");
            assertTrue(Files.readString(language).contains("claim:"), "language bundle is copied on enable");

            assertTrue(tableExists(database, "sparklee_kits"));
            assertTrue(tableExists(database, "sparklee_kits_first_join"));

            KitsModule module = moduleInstance(manager);
            assertNotNull(module.service());
            assertTrue(module.service().isActive());
            assertTrue(module.service().config().kits().isEmpty(), "no kit ships enabled by default");
            assertNotNull(module.gui());
            assertNotNull(module.editor());
            assertNotNull(module.admin());
            assertEquals("main", module.menus().main().id());
            assertNotNull(module.listeners());

            manager.disableAll();
            assertEquals(ExtensionState.DISABLED, status(manager, KitsModule.ID).state());
            assertFalse(module.service().isActive());
            assertNull(module.listeners());
            assertNull(module.commands());
        } finally {
            database.close();
        }
    }

    @Test
    void firstJoinListenerDeliversOnceToNewPlayerAndSkipsReturningPlayer() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("kits.yml"), FIRST_JOIN_CONFIG);
        DatabaseService database = database();
        ModuleManager manager = manager(features, KitsV2TestSupport.stubFactory());
        manager.registerService(TextService.class, textService());
        manager.registerService(DatabaseService.class, database);
        try {
            manager.enableAll();
            assertEquals(ExtensionState.ENABLED, status(manager, KitsModule.ID).state());
            KitsModule module = moduleInstance(manager);
            KitStore store = new KitStore(database);
            store.ready().get(5, TimeUnit.SECONDS);

            FakePlayer newbie = new FakePlayer("Newbie").playedBefore(false);
            module.listeners().onJoin(new PlayerJoinEvent(newbie.player(), Component.empty()));
            assertTrue(KitsV2TestSupport.awaitTrue(() -> newbie.countTag("first:STONE") == 1),
                    "new player receives the configured first-join kit");
            assertTrue(KitsV2TestSupport.awaitTrue(() -> {
                try {
                    return store.hasFirstJoin(newbie.id()).get(5, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    return false;
                }
            }), "first-join marker is persisted");
            assertEquals(1, newbie.countTag("first:STONE"));

            // A second event for the same player (or a marker already present) never grants twice.
            module.listeners().onJoin(new PlayerJoinEvent(newbie.player(), Component.empty()));
            assertEquals(KitsService.ClaimOutcome.SKIPPED,
                    module.service().deliverFirstJoin(newbie.player(), "first").get(5, TimeUnit.SECONDS).outcome());
            assertTrue(KitsV2TestSupport.awaitTrue(() -> store.hasFirstJoin(newbie.id()).toCompletableFuture().join()));
            assertEquals(1, newbie.countTag("first:STONE"), "first-join kit was delivered exactly once");

            // Returning players are skipped by both the listener and the service before any marker is written.
            FakePlayer returning = new FakePlayer("Returning").playedBefore(true);
            module.listeners().onJoin(new PlayerJoinEvent(returning.player(), Component.empty()));
            assertTrue(module.service().deliverFirstJoin(returning.player(), "first").isDone());
            assertEquals(KitsService.ClaimOutcome.SKIPPED,
                    module.service().deliverFirstJoin(returning.player(), "first").get(5, TimeUnit.SECONDS).outcome());
            assertTrue(awaitFalse(store.hasFirstJoin(returning.id())));
            assertEquals(0, returning.countTag("first:STONE"));

            // Disabling deactivates the old service and clears listener references.
            KitsService oldService = module.service();
            manager.disableAll();
            assertFalse(oldService.isActive());
            assertNull(module.listeners());
            assertEquals(ExtensionState.DISABLED, status(manager, KitsModule.ID).state());
        } finally {
            database.close();
        }
    }

    private static boolean awaitFalse(java.util.concurrent.CompletableFuture<Boolean> future) throws Exception {
        return !future.get(5, TimeUnit.SECONDS);
    }

    @Test
    void pricedKitWithoutEconomyFailsOnlyKitsBeforeMenusAndTables() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        String priced = """
                enabled: true
                kits:
                  vip:
                    name: VIP
                    icon: GOLD_INGOT
                    permission: ""
                    price: 25.0
                    items:
                      - { material: GOLD_INGOT, amount: 1 }
                """;
        Files.writeString(features.resolve("kits.yml"), priced);
        DatabaseService database = database();
        ModuleManager manager = manager(features, KitsV2TestSupport.stubFactory());
        manager.registerService(TextService.class, textService());
        manager.registerService(DatabaseService.class, database);
        try {
            manager.enableAll();

            ExtensionStatus kits = status(manager, KitsModule.ID);
            assertEquals(ExtensionState.FAILED, kits.state());
            assertTrue(kits.detail().contains("kit 'vip' costs"), kits.detail());
            assertTrue(kits.detail().contains("no active economy provider"), kits.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            assertEquals(priced, Files.readString(features.resolve("kits.yml")),
                    "a rejected priced config is not modified");
            assertFalse(Files.exists(dataFolder.resolve("kits")),
                    "menu folder/default menu is not generated when enable is rejected");
            assertFalse(tableExists(database, "sparklee_kits"), "no kits table before economy check passes");
            assertFalse(tableExists(database, "sparklee_kits_first_join"));
            manager.disableAll();
        } finally {
            database.close();
        }

        // Registering an active economy provider lets the exact same config enable.
        DatabaseService secondDatabase = database();
        ModuleManager second = manager(features, KitsV2TestSupport.stubFactory());
        second.registerService(TextService.class, textService());
        second.registerService(DatabaseService.class, secondDatabase);
        EconomyService economy = new EconomyService();
        FakeBank bank = new FakeBank();
        bank.balance = 100;
        economy.publish(bank);
        second.registerService(EconomyService.class, economy);
        try {
            second.enableAll();
            assertEquals(ExtensionState.ENABLED, status(second, KitsModule.ID).state());
            assertTrue(Files.isRegularFile(dataFolder.resolve("kits/main.yml")));
            assertTrue(tableExists(secondDatabase, "sparklee_kits"));
            assertTrue(tableExists(secondDatabase, "sparklee_kits_first_join"));
            second.disableAll();
        } finally {
            secondDatabase.close();
        }
    }

    @Test
    void invalidMenuFailsOnlyKitsWithPathPrefixedReasonAndNoTables() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("kits.yml"), STARTER_CONFIG);
        Path menuFolder = dataFolder.resolve("kits");
        Files.createDirectories(menuFolder);
        String bad = """
                title: "&cBroken"
                size: 27
                content-slots: [10]
                unexpected-key: true
                items: []
                """;
        Files.writeString(menuFolder.resolve("main.yml"), bad);
        DatabaseService database = database();
        ModuleManager manager = manager(features, KitsV2TestSupport.stubFactory());
        manager.registerService(TextService.class, textService());
        manager.registerService(DatabaseService.class, database);
        try {
            manager.enableAll();

            ExtensionStatus kits = status(manager, KitsModule.ID);
            assertEquals(ExtensionState.FAILED, kits.state());
            assertTrue(kits.detail().contains("kits/main.yml"), kits.detail());
            assertTrue(kits.detail().contains("unexpected-key"), kits.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            assertEquals(bad, Files.readString(menuFolder.resolve("main.yml")),
                    "an invalid menu file is never rewritten");
            assertFalse(tableExists(database, "sparklee_kits"),
                    "schema is not created when menu validation fails");
            assertFalse(tableExists(database, "sparklee_kits_first_join"));
            manager.disableAll();
        } finally {
            database.close();
        }
    }

    @Test
    void reloadSwapsLiveStateAndDeactivatesOldServiceAndFailurePreservesEverything() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Path configFile = features.resolve("kits.yml");
        Files.writeString(configFile, STARTER_CONFIG);
        Path menuFolder = dataFolder.resolve("kits");
        Files.createDirectories(menuFolder);
        Files.writeString(menuFolder.resolve("main.yml"), VALID_MAIN_MENU);
        DatabaseService database = database();
        ModuleManager manager = manager(features, KitsV2TestSupport.stubFactory());
        manager.registerService(TextService.class, textService());
        manager.registerService(DatabaseService.class, database);
        try {
            manager.enableAll();
            assertEquals(ExtensionState.ENABLED, status(manager, KitsModule.ID).state());
            KitsModule module = moduleInstance(manager);
            KitsService oldService = module.service();
            KitMenus oldMenus = module.menus();
            KitsGuiController oldGui = module.gui();
            KitsListeners oldListeners = module.listeners();
            assertTrue(oldService.isActive());

            // Valid disk change: add a kit and a category menu, then reload.
            Files.writeString(configFile, """
                    enabled: true
                    settings:
                      short-commands: true
                    kits:
                      starter:
                        name: "&6Starter"
                        icon: CHEST
                        permission: ""
                        order: 1
                        cooldown-seconds: 60
                        items:
                          - { material: STONE_SWORD, amount: 1 }
                      daily:
                        name: Daily
                        icon: DIAMOND
                        permission: ""
                        order: 2
                        cooldown-seconds: 3600
                        items:
                          - { material: APPLE, amount: 2 }
                    """);
            Files.writeString(menuFolder.resolve("vip.yml"), """
                    title: "&bVIP Kits"
                    size: 27
                    content-slots: [10, 11]
                    kits:
                      category: ""
                    items: []
                    """);

            FakePlayer.Sender console = new FakePlayer.Sender("Console").grant(KitsModule.PERMISSION_ADMIN);
            assertTrue(module.reload(console.sender()));
            assertEquals(List.of("Reloaded kits (2 kit(s), 2 menu(s))."), console.takeMessages());
            assertFalse(oldService.isActive(), "the previous service is deactivated on reload");
            KitsService newService = module.service();
            assertNotSame(oldService, newService);
            assertTrue(newService.isActive());
            assertEquals(2, newService.config().kits().size());
            assertEquals("daily", newService.config().find("daily").orElseThrow().id());
            KitMenus newMenus = module.menus();
            assertNotSame(oldMenus, newMenus);
            assertEquals(2, newMenus.size());
            assertSame(newMenus.main(), newMenus.find("main").orElseThrow());
            assertTrue(newMenus.find("vip").isPresent());
            assertNotSame(oldGui, module.gui());
            assertNotSame(oldListeners, module.listeners());
            assertSame(newService, module.service());

            // Failed reload (invalid menu) must keep live service, menus and admin on old state.
            Files.writeString(menuFolder.resolve("vip.yml"), "title: Broken\nsize: 15\nitems: []\n");
            assertFalse(module.reload(console.sender()));
            List<String> failure = console.takeMessages();
            assertEquals(1, failure.size());
            assertTrue(failure.get(0).startsWith(
                    "Could not reload kits; keeping the previous configuration: "), failure.toString());
            assertTrue(failure.get(0).contains("vip.yml"), failure.toString());
            assertSame(newService, module.service());
            assertTrue(newService.isActive());
            assertSame(newMenus, module.menus());
            assertEquals(2, newService.config().kits().size());
            assertTrue(newService.config().find("daily").isPresent());

            // Disabling after reload stops the current service and releases references.
            KitsService live = module.service();
            manager.disableAll();
            assertFalse(live.isActive());
            assertNull(module.listeners());
            assertNull(module.commands());
            assertEquals(ExtensionState.DISABLED, status(manager, KitsModule.ID).state());
        } finally {
            database.close();
        }
    }
}
