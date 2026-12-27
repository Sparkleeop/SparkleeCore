package dev.sparklee.core.module.modules.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.SparkleeApi;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.extension.ExtensionState;
import dev.sparklee.core.extension.ExtensionStatus;
import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.ModuleDefinition;
import dev.sparklee.core.module.ModuleManager;
import dev.sparklee.core.module.ModuleRegistry;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.module.modules.auctionhouse.AuctionHouseModule;
import dev.sparklee.core.module.modules.economy.EconomyModule;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.module.modules.kits.KitsModule;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.TextService;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShopModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.shop.module");
    private static final String HEALTHY_ID = "healthy";

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static final class HealthyModule implements SparkleeModule {
    }

    @TempDir
    Path dataFolder;

    private ModuleManager manager(Path featuresDir, TestScheduler scheduler) {
        return new ModuleManager(
                LOGGER, scheduler, PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(
                        new ModuleDefinition(ShopModule.ID, ShopModule::new),
                        new ModuleDefinition(HEALTHY_ID, HealthyModule::new)));
    }

    private TextService textService() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        return text;
    }

    private DatabaseService database(TestScheduler scheduler) {
        DatabaseService database = new DatabaseService(dataFolder.resolve("db"), LOGGER,
                DatabaseConfig.defaults(), scheduler);
        database.start();
        return database;
    }

    private static ExtensionStatus status(ModuleManager manager, String id) {
        return manager.status().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void registryAppendsShopAfterKitsBeforeRtpWithEconomyBeforeIt() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        List<String> ids = definitions.stream().map(ModuleDefinition::id).toList();
        assertEquals(12, ids.size(), ids.toString());
        assertEquals("rtp", ids.get(ids.size() - 1), "rtp is appended after shop");
        assertEquals("shop", ids.get(ids.size() - 2), "shop stays ahead of rtp");
        assertTrue(ids.indexOf(ShopModule.ID) > ids.indexOf(KitsModule.ID), ids.toString());
        assertTrue(ids.indexOf(ShopModule.ID) > ids.indexOf(AuctionHouseModule.ID), ids.toString());
        assertTrue(ids.indexOf(EconomyModule.ID) < ids.indexOf(ShopModule.ID),
                "economy must enable before shop so its provider can be published");
        ModuleDefinition definition = definitions.get(ids.indexOf(ShopModule.ID));
        assertInstanceOf(ShopModule.class, definition.factory().get());
        assertEquals("shop", ShopModule.ID);
    }

    @Test
    void pluginYmlDeclaresShopCommandsAliasesAndPermissions() throws Exception {
        YamlConfiguration yml = new YamlConfiguration();
        try (InputStream in = ShopModuleTest.class.getClassLoader().getResourceAsStream("plugin.yml")) {
            assertNotNull(in, "plugin.yml must be on the test classpath");
            yml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertEquals("sparklee.shop.use", yml.getString("commands.shop.permission"));
        assertEquals("sparklee.shop.sell", yml.getString("commands.sell.permission"));
        assertEquals("sparklee.shop.sellgui", yml.getString("commands.sellgui.permission"));
        assertEquals("sparklee.shop.worth", yml.getString("commands.worth.permission"));
        assertEquals(List.of("shops", "shopgui"), yml.getStringList("commands.shop.aliases"));
        assertEquals("/shop [shop-id|player [shop-id]|help|reload|worth|check|checkmodifiers|addmodifier|resetmodifier]",
                yml.getString("commands.shop.usage"));
        assertEquals("/sell hand [quantity|all] | /sell handall | /sell all", yml.getString("commands.sell.usage"));
        assertEquals("/sellgui", yml.getString("commands.sellgui.usage"));
        assertEquals("/worth [hand]", yml.getString("commands.worth.usage"));
        for (String permission : List.of("use", "sell", "sellgui", "worth", "check")) {
            assertEquals(Boolean.TRUE, yml.get("permissions.sparklee.shop." + permission + ".default"),
                    "player permission sparklee.shop." + permission);
        }
        for (String permission : List.of("others", "reload", "modifiers", "bypass")) {
            assertEquals("op", yml.getString("permissions.sparklee.shop." + permission + ".default"),
                    "admin permission sparklee.shop." + permission);
        }
        assertNotNull(yml.getString("permissions.sparklee.shop.use.description"));
        assertNotNull(yml.getString("permissions.sparklee.shop.bypass.description"));
    }

    @Test
    void failsOnlyItselfWhenTextServiceIsMissing() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features, new TestScheduler());

        manager.enableAll();

        ExtensionStatus shop = status(manager, ShopModule.ID);
        assertEquals(ExtensionState.FAILED, shop.state());
        assertTrue(shop.detail().contains("text service"), shop.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features.resolve("shop.yml")).contains("enabled: true"));
        manager.disableAll();
    }

    @Test
    void failsOnlyItselfWhenDatabaseServiceIsMissing() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features, new TestScheduler());
        manager.registerService(TextService.class, textService());

        manager.enableAll();

        ExtensionStatus shop = status(manager, ShopModule.ID);
        assertEquals(ExtensionState.FAILED, shop.state());
        assertTrue(shop.detail().contains("database service"), shop.detail());
        assertTrue(shop.detail().contains("shop"), shop.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertFalse(Files.exists(features.resolve("shop/shops")));
        manager.disableAll();
    }

    @Test
    void failsOnlyItselfWithClearEconomyDetailWhenEconomyServiceOrProviderIsMissing() throws Exception {
        Path features = dataFolder.resolve("features");
        TestScheduler inline = new TestScheduler();
        DatabaseService database = database(inline);
        try {
            ModuleManager manager = manager(features, inline);
            manager.registerService(TextService.class, textService());
            manager.registerService(DatabaseService.class, database);

            manager.enableAll();

            ExtensionStatus shop = status(manager, ShopModule.ID);
            assertEquals(ExtensionState.FAILED, shop.state());
            assertTrue(shop.detail().contains("economy service"), shop.detail());
            assertTrue(shop.detail().contains("enable the economy feature"), shop.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.failedCount());
            manager.disableAll();
        } finally {
            database.close();
        }

        // Service exists but the economy module failed to start and published no provider.
        Path second = dataFolder.resolve("second");
        Path secondFeatures = second.resolve("features");
        TestScheduler inline2 = new TestScheduler();
        DatabaseService secondDatabase = new DatabaseService(second.resolve("db"), LOGGER,
                DatabaseConfig.defaults(), inline2);
        secondDatabase.start();
        try {
            ModuleManager manager = manager(secondFeatures, inline2);
            TextService text = new TextService(second, LOGGER, "en");
            text.load();
            manager.registerService(TextService.class, text);
            manager.registerService(DatabaseService.class, secondDatabase);
            manager.registerService(EconomyService.class, new EconomyService());

            manager.enableAll();

            ExtensionStatus shop = status(manager, ShopModule.ID);
            assertEquals(ExtensionState.FAILED, shop.state());
            assertTrue(shop.detail().contains("active economy provider"), shop.detail());
            assertTrue(shop.detail().contains("economy did not start"), shop.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            manager.disableAll();
        } finally {
            secondDatabase.close();
        }
    }

    @Test
    void disabledInConfigStaysOutWithoutCreatingAnything() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("shop.yml"), "enabled: false\n");
        ModuleManager manager = manager(features, new TestScheduler());
        manager.registerService(TextService.class, textService());

        manager.enableAll();

        ExtensionStatus shop = status(manager, ShopModule.ID);
        assertEquals(ExtensionState.DISABLED, shop.state());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(0, manager.failedCount());
        assertEquals("enabled: false\n", Files.readString(features.resolve("shop.yml")));
        assertFalse(Files.exists(features.resolve("shop")), "disabled shop leaves its feature folder untouched");
    }

    @Test
    void enabledModuleGeneratesDefaultsAndReloadSwapsOrKeepsState() throws Exception {
        Path pluginFolder = dataFolder;
        Path features = pluginFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("shop.yml"), "enabled: true\n");
        TestScheduler inline = new TestScheduler();
        TextService text = textService();
        DatabaseService database = database(inline);
        EconomyService economy = new EconomyService();
        economy.publish(new ShopTestSupport.FakeShopEconomy());
        Map<Class<?>, Object> services = new HashMap<>();
        services.put(TextService.class, text);
        services.put(DatabaseService.class, database);
        services.put(EconomyService.class, economy);
        ShopModule module = new ShopModule();
        ModuleContext context = new DirectContext(inline, pluginFolder.resolve("features/shop"),
                features.resolve("shop.yml"), services);
        try {
            module.onEnable(context);

            ShopState initial = module.state();
            assertNotNull(initial);
            assertEquals("blocks", initial.config().defaultShop());
            assertEquals(ShopLoader.DEFAULT_SHOPS.stream().sorted().toList(),
                    initial.registry().shops().stream().map(ShopDefinition::id).toList());
            for (String id : ShopLoader.DEFAULT_SHOPS) {
                assertTrue(Files.exists(pluginFolder.resolve("shops").resolve(id + ".yml")), id);
            }
            assertTrue(Files.exists(pluginFolder.resolve("lang/shop/en.yml")));
            assertTrue(Files.exists(pluginFolder.resolve("lang/shop/pl.yml")));
            String table = database.queryOne(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'sparklee_shop_modifiers'",
                    row -> row.getString(1)).get(5, TimeUnit.SECONDS).orElse(null);
            assertEquals("sparklee_shop_modifiers", table);

            // Reload reads a fresh language bundle and newly added shop files.
            Path en = pluginFolder.resolve("lang/shop/en.yml");
            String language = Files.readString(en, StandardCharsets.UTF_8);
            String original = "success: \"&aShop reloaded: <shops> shops, <items> items.\"";
            assertTrue(language.contains(original), "bundled language template present");
            Files.writeString(en, language.replace(original,
                    "success: \"&aFRESH RELOAD <shops> shops, <items> items.\""), StandardCharsets.UTF_8);
            Files.writeString(pluginFolder.resolve("shops/custom.yml"), """
                    title: "&bCustom"
                    icon: { material: CHEST, name: "&bCustom" }
                    size: 27
                    items:
                      - { id: stone, slot: 10, product: { material: STONE, amount: 1 }, buy-price: 5, sell-price: 2 }
                    """, StandardCharsets.UTF_8);
            FakePlayer.Sender sender = new FakePlayer.Sender("Admin");
            assertTrue(module.reload(sender.sender()));
            assertTrue(sender.takeMessages().stream().anyMatch(m -> m.contains("FRESH RELOAD 7 shops")),
                    "reload constructs a fresh TextService and reads the edited language file");
            ShopState reloaded = module.state();
            assertEquals(7, reloaded.registry().size());
            assertTrue(reloaded.registry().find("custom").isPresent());

            // A broken shop file fails reload and keeps the last good state.
            Files.writeString(pluginFolder.resolve("shops/custom.yml"), "title: [broken\n", StandardCharsets.UTF_8);
            assertFalse(module.reload(sender.sender()));
            assertTrue(sender.takeMessages().stream().anyMatch(m -> m.contains("reload failed")), "failure message");
            assertTrue(module.state() == reloaded, "state reference is untouched on failed reload");
            assertEquals(7, module.state().registry().size());
            assertTrue(module.state().registry().find("custom").isPresent());
        } finally {
            module.onDisable(context);
            database.close();
        }
    }

    private static final class DirectContext implements ModuleContext {
        private final SparkleeScheduler scheduler;
        private final Path dataFolder;
        private final Path configFile;
        private final Map<Class<?>, Object> services;

        DirectContext(SparkleeScheduler scheduler, Path dataFolder, Path configFile,
                Map<Class<?>, Object> services) {
            this.scheduler = scheduler;
            this.dataFolder = dataFolder;
            this.configFile = configFile;
            this.services = services;
        }

        @Override
        public SparkleeScheduler scheduler() {
            return scheduler;
        }

        @Override
        public PlatformType platform() {
            return PlatformType.PAPER;
        }

        @Override
        public Logger logger() {
            return LOGGER;
        }

        @Override
        public Path dataFolder() {
            return dataFolder;
        }

        @Override
        public String apiVersion() {
            return SparkleeApi.VERSION;
        }

        @Override
        public Path configFile() {
            return configFile;
        }

        @Override
        public <T> T service(Class<T> type) {
            return type.cast(services.get(type));
        }
    }
}
