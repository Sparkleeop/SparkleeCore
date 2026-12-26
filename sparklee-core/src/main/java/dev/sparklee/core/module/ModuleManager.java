package dev.sparklee.core.module;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.SparkleeApi;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.extension.ExtensionState;
import dev.sparklee.core.extension.ExtensionStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs built-in modules with the same lifecycle as jar extensions, but with
 * no classloader isolation - they ship inside this jar.
 *
 * <ul>
 *   <li>Each module is toggled by {@code features/<id>.yml}
 *       ({@link FeatureConfig}); missing file/key means enabled.</li>
 *   <li>{@link #enableAll()} enables modules in declaration order:
 *       {@code onLoad} then {@code onEnable}. One module throwing fails only
 *       itself; the rest still enable.</li>
 *   <li>{@link #disableAll()} disables in reverse order.</li>
 *   <li>Shared services (text, database, ...) are registered with
 *       {@link #registerService(Class, Object)} before {@code enableAll}
 *       and looked up by modules through {@link ModuleContext#service(Class)}.
 *       No module seam class needs editing to add a service.</li>
 * </ul>
 *
 * <p>The constructor takes plain values (logger, folder, version) instead of
 * a Plugin, so the whole manager can be unit tested without a server.
 */
public final class ModuleManager {

    private final Logger logger;
    private final SparkleeScheduler scheduler;
    private final PlatformType platform;
    private final Path featuresDir;
    private final String coreVersion;
    private final List<ModuleDefinition> definitions;
    private final Map<Class<?>, Object> services = new ConcurrentHashMap<>();

    /** Every declared module by id, in declaration order. */
    private final Map<String, Loaded> modulesById = new LinkedHashMap<>();
    /** Successfully enabled modules, in enable order. */
    private final List<Loaded> enableOrder = new ArrayList<>();

    public ModuleManager(
            Logger logger,
            SparkleeScheduler scheduler,
            PlatformType platform,
            Path featuresDir,
            String coreVersion,
            List<ModuleDefinition> definitions) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.platform = Objects.requireNonNull(platform, "platform");
        this.featuresDir = Objects.requireNonNull(featuresDir, "featuresDir");
        this.coreVersion = Objects.requireNonNull(coreVersion, "coreVersion");
        Objects.requireNonNull(definitions, "definitions");

        this.definitions = List.copyOf(definitions);
        for (ModuleDefinition definition : this.definitions) {
            if (modulesById.containsKey(definition.id())) {
                throw new IllegalArgumentException(
                        "duplicate built-in module id '" + definition.id() + "'");
            }
            modulesById.put(definition.id(), new Loaded(definition));
        }
    }

    /**
     * Registers a shared service for modules. Call before {@link #enableAll()}.
     *
     * @param type     the service class modules will ask for, for example {@code TextService.class}
     * @param instance the service instance; must be an instance of {@code type}
     * @throws IllegalArgumentException when {@code instance} is not a {@code type}
     * @throws IllegalStateException    when a service is already registered for {@code type}
     */
    public synchronized void registerService(Class<?> type, Object instance) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        if (!type.isInstance(instance)) {
            throw new IllegalArgumentException(
                    "service instance " + instance.getClass().getName()
                            + " is not a " + type.getName());
        }
        Object existing = services.putIfAbsent(type, instance);
        if (existing != null) {
            throw new IllegalStateException("service already registered for " + type.getName());
        }
    }

    /**
     * Returns the service registered for {@code type}, or {@code null}.
     * Safe to call from any thread, including scheduler tasks.
     */
    public <T> T service(Class<T> type) {
        Objects.requireNonNull(type, "type");
        return type.cast(services.get(type));
    }

    public synchronized void enableAll() {
        for (ModuleDefinition definition : definitions) {
            Loaded loaded = modulesById.get(definition.id());
            FeatureConfig config;
            try {
                config = FeatureConfig.loadOrCreate(featuresDir, definition.id());
            } catch (Throwable ex) {
                loaded.fail("config error: " + describe(ex));
                logger.warning("feature '" + definition.id() + "' disabled: " + loaded.detail);
                continue;
            }
            if (!config.enabled()) {
                loaded.state = ExtensionState.DISABLED;
                logger.info("feature '" + definition.id() + "' disabled in features/"
                        + definition.id() + ".yml");
                continue;
            }

            try {
                Path dataFolder = featuresDir.resolve(definition.id());
                Files.createDirectories(dataFolder);
                Logger moduleLogger = Logger.getLogger(logger.getName() + "." + definition.id());
                ModuleContext context = new ModuleContextImpl(definition.id(), moduleLogger, dataFolder, config.file());

                loaded.instance = definition.factory().get();
                if (loaded.instance == null) {
                    throw new IllegalStateException("factory returned null");
                }
                loaded.context = context;

                loaded.instance.onLoad(context);
                loaded.instance.onEnable(context);
                loaded.state = ExtensionState.ENABLED;
                enableOrder.add(loaded);
                logger.info("feature '" + definition.id() + "' v" + coreVersion + " enabled");
            } catch (Throwable ex) {
                loaded.fail("failed to enable: " + describe(ex));
                logger.log(Level.WARNING,
                        "feature '" + definition.id() + "' disabled, it failed to enable", ex);
            }
        }
    }

    public synchronized void disableAll() {
        for (int i = enableOrder.size() - 1; i >= 0; i--) {
            Loaded loaded = enableOrder.get(i);
            try {
                if (loaded.instance != null && loaded.context != null) {
                    loaded.instance.onDisable(loaded.context);
                }
            } catch (Throwable ex) {
                logger.log(Level.WARNING,
                        "feature '" + loaded.definition.id() + "' threw while disabling", ex);
            } finally {
                loaded.state = ExtensionState.DISABLED;
            }
            logger.info("feature '" + loaded.definition.id() + "' disabled");
        }
        enableOrder.clear();
    }

    /** Snapshot for {@code /sparklee status}, ordered by id. */
    public synchronized List<ExtensionStatus> status() {
        List<ExtensionStatus> out = new ArrayList<>();
        for (Loaded loaded : modulesById.values()) {
            out.add(new ExtensionStatus(
                    loaded.definition.id(), coreVersion, loaded.state, loaded.detail));
        }
        out.sort(Comparator.comparing(ExtensionStatus::id));
        return List.copyOf(out);
    }

    public synchronized long enabledCount() {
        return modulesById.values().stream().filter(l -> l.state == ExtensionState.ENABLED).count();
    }

    public synchronized long disabledCount() {
        return modulesById.values().stream().filter(l -> l.state == ExtensionState.DISABLED).count();
    }

    public synchronized long failedCount() {
        return modulesById.values().stream().filter(l -> l.state == ExtensionState.FAILED).count();
    }

    private static String describe(Throwable ex) {
        String message = ex.getMessage();
        return ex.getClass().getSimpleName()
                + (message != null && !message.isBlank() ? ": " + message : "");
    }

    /** One module's journey: definition, optional instance/context, outcome. */
    private static final class Loaded {
        final ModuleDefinition definition;
        SparkleeModule instance;
        ModuleContext context;
        ExtensionState state = ExtensionState.FAILED;
        String detail;

        Loaded(ModuleDefinition definition) {
            this.definition = definition;
        }

        void fail(String detail) {
            state = ExtensionState.FAILED;
            this.detail = detail;
        }
    }

    /** Context handed to one module; delegates shared state to the manager. */
    private final class ModuleContextImpl implements ModuleContext {
        private final String id;
        private final Logger moduleLogger;
        private final Path dataFolder;
        private final Path configFile;

        ModuleContextImpl(String id, Logger moduleLogger, Path dataFolder, Path configFile) {
            this.id = id;
            this.moduleLogger = moduleLogger;
            this.dataFolder = dataFolder;
            this.configFile = configFile;
        }

        @Override
        public SparkleeScheduler scheduler() {
            return scheduler;
        }

        @Override
        public PlatformType platform() {
            return platform;
        }

        @Override
        public Logger logger() {
            return moduleLogger;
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
            return ModuleManager.this.service(type);
        }

        @Override
        public String toString() {
            return "ModuleContext(" + id + ")";
        }
    }
}
