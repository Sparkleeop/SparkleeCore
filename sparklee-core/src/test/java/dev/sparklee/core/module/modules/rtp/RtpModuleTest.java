package dev.sparklee.core.module.modules.rtp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.module.modules.rtp.RtpTestSupport.FakeEconomy;
import dev.sparklee.core.module.modules.shop.ShopModule;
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

/** RTP module wiring, service requirements, config isolation, generated files and reload. */
class RtpModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.rtp.module");
    private static final String HEALTHY_ID = "healthy";

    static {
        LOGGER.setUseParentHandlers(false);
    }

    private static final class HealthyModule implements SparkleeModule {
    }

    @TempDir
    Path base;

    private static Path features(Path base) {
        return base.resolve("features");
    }

    private ModuleManager manager(Path base, TestScheduler scheduler) {
        return new ModuleManager(
                LOGGER, scheduler, PlatformType.PAPER, features(base), "0.1.0",
                List.of(
                        new ModuleDefinition(RtpModule.ID, RtpModule::new),
                        new ModuleDefinition(HEALTHY_ID, HealthyModule::new)));
    }

    private static TextService textService(Path base) {
        TextService text = new TextService(base, LOGGER, "en");
        text.load();
        return text;
    }

    private static DatabaseService database(Path base, TestScheduler scheduler) {
        DatabaseService database = new DatabaseService(base.resolve("db"), LOGGER,
                DatabaseConfig.defaults(), scheduler);
        database.start();
        return database;
    }

    private static ExtensionStatus status(ModuleManager manager, String id) {
        return manager.status().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    private static Path writeRtpConfig(Path base, String body) throws Exception {
        Path features = features(base);
        Files.createDirectories(features);
        Path file = features.resolve("rtp.yml");
        Files.writeString(file, body, StandardCharsets.UTF_8);
        return file;
    }

    // ---- wiring ------------------------------------------------------------

    @Test
    void registryAppendsRtpAfterShopAsTheTwelfthBuiltIn() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        List<String> ids = definitions.stream().map(ModuleDefinition::id).toList();
        assertEquals(12, ids.size(), ids.toString());
        assertEquals("rtp", ids.get(ids.size() - 1), "rtp is appended after shop");
        assertEquals("shop", ids.get(ids.size() - 2));
        assertEquals("rtp", RtpModule.ID);
        ModuleDefinition definition = definitions.get(ids.size() - 1);
        assertInstanceOf(RtpModule.class, definition.factory().get());
    }

    @Test
    void pluginYmlDeclaresRtpCommandsAliasAndPermissions() throws Exception {
        YamlConfiguration yml = new YamlConfiguration();
        try (InputStream in = RtpModuleTest.class.getClassLoader().getResourceAsStream("plugin.yml")) {
            assertNotNull(in, "plugin.yml must be on the test classpath");
            yml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertEquals("sparklee.rtp.use", yml.getString("commands.rtp.permission"));
        assertEquals(List.of("wild"), yml.getStringList("commands.rtp.aliases"));
        assertEquals("/rtp [destination|reload]", yml.getString("commands.rtp.usage"));
        assertNotNull(yml.getString("commands.rtp.description"));
        assertEquals("sparklee.rtp.admin", yml.getString("commands.adminrtp.permission"));
        assertEquals("/adminrtp", yml.getString("commands.adminrtp.usage"));
        assertNotNull(yml.getString("commands.adminrtp.description"));

        assertEquals(Boolean.TRUE, yml.get("permissions.sparklee.rtp.use.default"));
        for (String permission : List.of("admin", "bypass.cooldown", "bypass.warmup", "bypass.cost",
                "bypass.worlds")) {
            assertEquals("op", yml.getString("permissions.sparklee.rtp." + permission + ".default"),
                    "admin permission sparklee.rtp." + permission);
            assertNotNull(yml.getString("permissions.sparklee.rtp." + permission + ".description"),
                    "description for sparklee.rtp." + permission);
        }
        assertNotNull(yml.getString("permissions.sparklee.rtp.use.description"));
    }

    // ---- service and economy requirements ----------------------------------

    @Test
    void missingTextServiceFailsOnlyRtp() throws Exception {
        TestScheduler inline = new TestScheduler();
        ModuleManager manager = manager(base, inline);

        manager.enableAll();

        ExtensionStatus rtp = status(manager, RtpModule.ID);
        assertEquals(ExtensionState.FAILED, rtp.state());
        assertTrue(rtp.detail().contains("text service"), rtp.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features(base).resolve("rtp.yml")).contains("enabled: true"),
                "the core config is created before services are requested");
        manager.disableAll();
    }

    @Test
    void missingDatabaseServiceFailsOnlyRtp() throws Exception {
        TestScheduler inline = new TestScheduler();
        ModuleManager manager = manager(base, inline);
        manager.registerService(TextService.class, textService(base));

        manager.enableAll();

        ExtensionStatus rtp = status(manager, RtpModule.ID);
        assertEquals(ExtensionState.FAILED, rtp.state());
        assertTrue(rtp.detail().contains("database service"), rtp.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertFalse(Files.exists(base.resolve("lang/rtp/en.yml")), "language is only copied once requirements pass");
        manager.disableAll();
    }

    @Test
    void enabledDestinationCostWithoutEconomyFailsClearlyWhileHealthyStaysUp() throws Exception {
        writeRtpConfig(base, """
                enabled: true
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                    cost: 25.0
                """);
        TestScheduler inline = new TestScheduler();
        DatabaseService database = database(base, inline);
        try {
            ModuleManager manager = manager(base, inline);
            manager.registerService(TextService.class, textService(base));
            manager.registerService(DatabaseService.class, database);

            manager.enableAll();

            ExtensionStatus rtp = status(manager, RtpModule.ID);
            assertEquals(ExtensionState.FAILED, rtp.state());
            assertTrue(rtp.detail().contains("destination 'overworld' costs 25.00"), rtp.detail());
            assertTrue(rtp.detail().contains("no active economy provider is available"), rtp.detail());
            assertTrue(rtp.detail().contains("enable the economy feature"), rtp.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            manager.disableAll();
        } finally {
            database.close();
        }

        // The same clear failure happens when the service exists but no provider is published.
        Path second = base.resolve("second");
        writeRtpConfig(second, """
                enabled: true
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                    cost: 25.0
                """);
        TestScheduler secondInline = new TestScheduler();
        DatabaseService secondDatabase = database(second, secondInline);
        try {
            ModuleManager manager = manager(second, secondInline);
            manager.registerService(TextService.class, textService(second));
            manager.registerService(DatabaseService.class, secondDatabase);
            manager.registerService(EconomyService.class, new EconomyService());

            manager.enableAll();

            ExtensionStatus rtp = status(manager, RtpModule.ID);
            assertEquals(ExtensionState.FAILED, rtp.state());
            assertTrue(rtp.detail().contains("destination 'overworld' costs 25.00"), rtp.detail());
            assertTrue(rtp.detail().contains("no active economy provider is available"), rtp.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            manager.disableAll();
        } finally {
            secondDatabase.close();
        }
    }

    @Test
    void costsOnDisabledDestinationsAndZeroCostsEnableWithoutEconomy() throws Exception {
        // Costs above zero are only a problem on enabled destinations.
        writeRtpConfig(base, """
                enabled: true
                settings:
                  warmup-seconds: 0
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                    cost: 0.0
                  paid:
                    display-name: "Paid"
                    world: world
                    enabled: false
                    slot: 12
                    cost: 50.0
                """);
        TestScheduler inline = new TestScheduler();
        TextService text = textService(base);
        DatabaseService database = database(base, inline);
        Map<Class<?>, Object> services = new HashMap<>();
        services.put(TextService.class, text);
        services.put(DatabaseService.class, database);
        RtpModule module = new RtpModule();
        ModuleContext context = context(inline, base, services);
        try {
            module.onEnable(context);

            RtpState state = module.state();
            assertNotNull(state);
            assertTrue(state.config().destinations().get("overworld").enabled());
            assertFalse(state.config().destinations().get("paid").enabled());
            assertEquals(0.0, state.config().destinations().get("overworld").cost());
            assertEquals(50.0, state.config().destinations().get("paid").cost());
            assertEquals(2, state.config().destinations().size(), "only the configured destinations exist");
            assertFalse(state.config().destinations().containsKey("locked-cost"));
            assertNotNull(module.controller());
            assertEquals(0, module.controller().activeAttempts());
            // Without an economy provider money is shown as a plain number.
            assertEquals("50.00", state.money().apply(50.0));
            assertTrue(Files.exists(base.resolve("lang/rtp/en.yml")));
        } finally {
            module.onDisable(context);
            database.close();
        }
    }

    // ---- config isolation --------------------------------------------------

    @Test
    void disabledConfigStaysDisabledWithoutCreatingAnything() throws Exception {
        Path file = writeRtpConfig(base, "enabled: false\n");
        ModuleManager manager = manager(base, new TestScheduler());
        manager.registerService(TextService.class, textService(base));

        manager.enableAll();

        ExtensionStatus rtp = status(manager, RtpModule.ID);
        assertEquals(ExtensionState.DISABLED, rtp.state());
        assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.disabledCount());
        assertEquals(0, manager.failedCount());
        assertEquals("enabled: false\n", Files.readString(file, StandardCharsets.UTF_8),
                "a disabled toggle is never rewritten");
        assertFalse(Files.exists(features(base).resolve("rtp")), "disabled rtp creates no data folder");
        assertFalse(Files.exists(base.resolve("lang/rtp/en.yml")), "disabled rtp copies no language files");
        manager.disableAll();
    }

    @Test
    void invalidYamlConfigFailsOnlyRtp() throws Exception {
        String broken = "enabled: true\nsettings: [broken\n";
        Path file = writeRtpConfig(base, broken);
        TestScheduler inline = new TestScheduler();
        DatabaseService database = database(base, inline);
        try {
            ModuleManager manager = manager(base, inline);
            manager.registerService(TextService.class, textService(base));
            manager.registerService(DatabaseService.class, database);

            manager.enableAll();

            ExtensionStatus rtp = status(manager, RtpModule.ID);
            assertEquals(ExtensionState.FAILED, rtp.state());
            assertTrue(rtp.detail().contains("config error"), rtp.detail());
            assertTrue(rtp.detail().contains("rtp"), rtp.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            assertEquals(broken, Files.readString(file, StandardCharsets.UTF_8), "a broken config is left untouched");
            manager.disableAll();
        } finally {
            database.close();
        }
    }

    @Test
    void invalidConfigValueFailsOnlyRtpAndHealthyStillEnables() throws Exception {
        String badValue = "enabled: true\nsettings:\n  warmup-seconds: -5\n";
        Path file = writeRtpConfig(base, badValue);
        TestScheduler inline = new TestScheduler();
        DatabaseService database = database(base, inline);
        try {
            ModuleManager manager = manager(base, inline);
            manager.registerService(TextService.class, textService(base));
            manager.registerService(DatabaseService.class, database);

            manager.enableAll();

            ExtensionStatus rtp = status(manager, RtpModule.ID);
            assertEquals(ExtensionState.FAILED, rtp.state());
            assertTrue(rtp.detail().contains("warmup-seconds"), rtp.detail());
            assertTrue(rtp.detail().contains("between 0 and 300"), rtp.detail());
            assertEquals(ExtensionState.ENABLED, status(manager, HEALTHY_ID).state());
            assertEquals(1, manager.enabledCount());
            assertEquals(1, manager.failedCount());
            assertEquals(badValue, Files.readString(file, StandardCharsets.UTF_8),
                    "an invalid value leaves the file alone");
            manager.disableAll();
        } finally {
            database.close();
        }
    }

    // ---- DirectContext: generation, persistence, reload --------------------

    private ModuleContext context(TestScheduler scheduler, Path base, Map<Class<?>, Object> services) {
        Path features = features(base);
        return new DirectContext(scheduler, features.resolve("rtp"), features.resolve("rtp.yml"), services);
    }

    @Test
    void enabledModuleGeneratesDefaultsAndCreatesCooldownTable() throws Exception {
        Path features = features(base);
        Files.createDirectories(features);
        Files.writeString(features.resolve("rtp.yml"), "enabled: true\n", StandardCharsets.UTF_8);
        TestScheduler inline = new TestScheduler();
        TextService text = textService(base);
        DatabaseService database = database(base, inline);
        Map<Class<?>, Object> services = new HashMap<>();
        services.put(TextService.class, text);
        services.put(DatabaseService.class, database);
        RtpModule module = new RtpModule();
        ModuleContext context = context(inline, base, services);
        try {
            module.onEnable(context);

            RtpState state = module.state();
            assertNotNull(state);
            assertEquals(3, state.config().destinations().size());
            assertEquals(List.of("overworld", "nether", "end"),
                    List.copyOf(state.config().destinations().keySet()));
            assertEquals("world", state.config().destinations().get("overworld").world());
            assertEquals("world_nether", state.config().destinations().get("nether").world());
            assertEquals("world_the_end", state.config().destinations().get("end").world());
            assertEquals(5, state.config().settings().warmupSeconds());
            assertEquals(300, state.config().settings().defaultCooldownSeconds());
            assertNotNull(module.controller());

            // The full commented default template is written for a fresh toggle-only file.
            String configText = Files.readString(features.resolve("rtp.yml"), StandardCharsets.UTF_8);
            assertTrue(configText.contains("# SparkleeCore RTP settings."));
            assertTrue(configText.contains("warmup-seconds: 5"));
            assertTrue(configText.contains("default-cooldown-seconds: 300"));
            assertTrue(configText.contains("world_the_end"));
            assertTrue(configText.contains("blocked-worlds"));

            // Both bundled language files are copied to <plugin>/lang/rtp.
            Path en = base.resolve("lang/rtp/en.yml");
            Path pl = base.resolve("lang/rtp/pl.yml");
            assertTrue(Files.exists(en), "English language file is copied");
            assertTrue(Files.exists(pl), "Polish language file is copied");
            assertTrue(Files.readString(en, StandardCharsets.UTF_8).contains("RTP reloaded: <destinations>"));
            assertTrue(Files.readString(pl, StandardCharsets.UTF_8).contains("RTP przeładowany"));
            // The bundled template still carries the original wording.
            try (InputStream bundled = RtpModuleTest.class.getClassLoader()
                    .getResourceAsStream("lang/rtp/en.yml")) {
                assertNotNull(bundled, "lang/rtp/en.yml is packaged in the jar");
                assertTrue(new String(bundled.readAllBytes(), StandardCharsets.UTF_8)
                        .contains("RTP reloaded: <destinations>"));
            }

            // The cooldown table exists in the real SQLite database.
            String table = database.queryOne(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'sparklee_rtp_cooldowns'",
                    row -> row.getString(1)).get(5, TimeUnit.SECONDS).orElse(null);
            assertEquals("sparklee_rtp_cooldowns", table);
        } finally {
            module.onDisable(context);
            database.close();
        }
    }

    @Test
    void reloadSwapsFreshLanguageAndConfigAndKeepsOldStateOnFailure() throws Exception {
        Path features = features(base);
        Files.createDirectories(features);
        Files.writeString(features.resolve("rtp.yml"), "enabled: true\n", StandardCharsets.UTF_8);
        TestScheduler inline = new TestScheduler();
        TextService text = textService(base);
        DatabaseService database = database(base, inline);
        Map<Class<?>, Object> services = new HashMap<>();
        services.put(TextService.class, text);
        services.put(DatabaseService.class, database);
        RtpModule module = new RtpModule();
        ModuleContext context = context(inline, base, services);
        try {
            module.onEnable(context);
            RtpState initial = module.state();
            assertNotNull(initial);

            // Edit the copied language file and the config before reloading.
            Path en = base.resolve("lang/rtp/en.yml");
            String language = Files.readString(en, StandardCharsets.UTF_8);
            String original = "success: \"&aRTP reloaded: <destinations> destinations.\"";
            assertTrue(language.contains(original), "bundled English reload template is present");
            Files.writeString(en, language.replace(original,
                    "success: \"&aFRESH RTP <destinations> destinations.\""), StandardCharsets.UTF_8);
            Path configFile = features.resolve("rtp.yml");
            String config = Files.readString(configFile, StandardCharsets.UTF_8);
            String originalName = "display-name: \"Overworld\"";
            assertTrue(config.contains(originalName));
            Files.writeString(configFile, config.replaceFirst(originalName, "display-name: \"Fresh World\""),
                    StandardCharsets.UTF_8);

            FakePlayer.Sender sender = new FakePlayer.Sender("Admin");
            assertTrue(module.reload(sender.sender()));
            RtpState reloaded = module.state();
            assertFalse(reloaded == initial, "reload swaps in a fresh state");
            assertEquals("Fresh World", reloaded.config().destinations().get("overworld").displayName());
            assertEquals(3, reloaded.config().destinations().size());
            assertEquals(List.of("FRESH RTP 3 destinations."), sender.takeMessages());

            // A broken config fails the reload with a message and keeps the last good state.
            String brokenValue = "enabled: true\nsettings:\n  warmup-seconds: -5\n";
            Files.writeString(configFile, brokenValue, StandardCharsets.UTF_8);
            assertFalse(module.reload(sender.sender()));
            List<String> failure = sender.takeMessages();
            assertEquals(1, failure.size(), failure.toString());
            assertTrue(failure.get(0).startsWith("RTP reload failed: "), failure.toString());
            assertTrue(failure.get(0).contains("warmup-seconds"), failure.toString());
            assertSame(reloaded, module.state(), "the active state reference is untouched by a failed reload");
            assertEquals("Fresh World", module.state().config().destinations().get("overworld").displayName());
            assertEquals(3, module.state().config().destinations().size());

            // Invalid YAML also fails reload cleanly.
            Files.writeString(configFile, "enabled: true\nsettings: [broken\n", StandardCharsets.UTF_8);
            assertFalse(module.reload(sender.sender()));
            assertTrue(sender.takeMessages().get(0).contains("RTP reload failed"));
            assertSame(reloaded, module.state());
        } finally {
            module.onDisable(context);
            database.close();
        }

        // A module that never enabled simply reports false to reload.
        FakePlayer.Sender sender = new FakePlayer.Sender("Admin");
        assertFalse(new RtpModule().reload(sender.sender()));
        assertTrue(sender.takeMessages().isEmpty());
    }

    @Test
    void economyProviderEnablesPaidDestinationsAndReloadRejectsLosingIt() throws Exception {
        Path features = features(base);
        Files.createDirectories(features);
        Files.writeString(features.resolve("rtp.yml"), """
                enabled: true
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                    cost: 25.0
                """, StandardCharsets.UTF_8);
        TestScheduler inline = new TestScheduler();
        TextService text = textService(base);
        DatabaseService database = database(base, inline);
        EconomyService economy = new EconomyService();
        FakeEconomy provider = new FakeEconomy().balance(100);
        economy.publish(provider);
        Map<Class<?>, Object> services = new HashMap<>();
        services.put(TextService.class, text);
        services.put(DatabaseService.class, database);
        services.put(EconomyService.class, economy);
        RtpModule module = new RtpModule();
        ModuleContext context = context(inline, base, services);
        try {
            module.onEnable(context);
            RtpState initial = module.state();
            assertNotNull(initial);
            assertEquals(25.0, initial.config().destinations().get("overworld").cost());
            assertEquals("$25.00", initial.money().apply(25.0), "provider format is used for prices");

            // Losing the provider makes a reload fail before swapping state.
            economy.clear(provider);
            FakePlayer.Sender sender = new FakePlayer.Sender("Admin");
            assertFalse(module.reload(sender.sender()));
            List<String> failure = sender.takeMessages();
            assertEquals(1, failure.size(), failure.toString());
            assertTrue(failure.get(0).contains("RTP reload failed"), failure.toString());
            assertTrue(failure.get(0).contains("destination 'overworld' costs 25.00"), failure.toString());
            assertTrue(failure.get(0).contains("no active economy provider"), failure.toString());
            assertSame(initial, module.state(), "the old state keeps serving after a failed reload");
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
