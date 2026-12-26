package dev.sparklee.core.extension;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.SparkleeApi;
import dev.sparklee.api.extension.ExtensionManifest;
import dev.sparklee.api.extension.SparkleeExtension;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.plugin.Plugin;

/**
 * Loads extension jars from the {@code extensions} folder, one classloader
 * per jar.
 *
 * <p>Isolation rules, deliberately boring:
 *
 * <ul>
 *   <li>Each jar gets its own {@link URLClassLoader} whose parent is the
 *       classloader that loaded {@link SparkleeExtension} (the API inside the
 *       core jar). Extensions therefore share the exact same API classes as
 *       the core, and see nothing of each other's classes. {@code depends}
 *       only orders loading - it does not share classes.</li>
 *   <li>Every jar is handled in its own try/catch. A broken manifest, missing
 *       class, wrong API version or crashing {@code onEnable} disables only
 *       that jar (and anything depending on it); the rest of the server keeps
 *       starting.</li>
 *   <li>Extensions enable in dependency order and disable in reverse.</li>
 * </ul>
 */
public final class ExtensionManager {

    public static final String MANIFEST_ENTRY = "sparklee-extension.properties";

    private final Plugin plugin;
    private final SparkleeScheduler scheduler;
    private final PlatformType platform;
    private final Path extensionsDir;
    private final Logger logger;

    /** Every jar we have seen, keyed by extension id (or jar file name when no id was readable). */
    private final Map<String, Loaded> loadedById = new LinkedHashMap<>();
    /** Successfully enabled extensions, in enable order. */
    private final List<Loaded> enableOrder = new ArrayList<>();

    public ExtensionManager(
            Plugin plugin, SparkleeScheduler scheduler, PlatformType platform, Path extensionsDir) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.platform = platform;
        this.extensionsDir = extensionsDir;
        this.logger = plugin.getLogger();
    }

    public synchronized void loadAll() {
        List<Path> jars;
        try {
            Files.createDirectories(extensionsDir);
            jars = listJars();
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "cannot read extensions folder " + extensionsDir, ex);
            return;
        }
        if (jars.isEmpty()) {
            logger.info("no extensions found in " + extensionsDir.toAbsolutePath());
            return;
        }
        logger.info("found " + jars.size() + " extension jar(s)");

        Map<String, Path> jarById = new HashMap<>();
        List<ExtensionManifest> candidates = new ArrayList<>();
        for (Path jar : jars) {
            ExtensionManifest manifest;
            try {
                manifest = readManifest(jar);
            } catch (RuntimeException | IOException ex) {
                failJar(jar, ex.getMessage());
                continue;
            }
            if (jarById.containsKey(manifest.id())) {
                Loaded failed = new Loaded(jar, manifest);
                failed.fail("duplicate extension id '" + manifest.id() + "' (also in "
                        + jarById.get(manifest.id()).getFileName() + ")");
                registerJarFailure(failed);
                continue;
            }
            if (!SparkleeApi.isCompatible(manifest.apiVersion())) {
                Loaded failed = new Loaded(jar, manifest);
                failed.fail("needs Sparklee API " + manifest.apiVersion()
                        + ", this core provides " + SparkleeApi.VERSION);
                registerJarFailure(failed);
                continue;
            }
            jarById.put(manifest.id(), jar);
            candidates.add(manifest);
        }

        DependencySorter.Result sorted = DependencySorter.sort(candidates);
        for (Map.Entry<String, String> failure : sorted.failures().entrySet()) {
            ExtensionManifest manifest = candidateById(candidates, failure.getKey());
            Loaded failed = new Loaded(jarById.get(failure.getKey()), manifest);
            failed.fail(failure.getValue());
            register(failed);
            logFailure(failed);
        }

        for (ExtensionManifest manifest : sorted.order()) {
            enableOne(jarById.get(manifest.id()), manifest);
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
                logger.log(Level.WARNING, "extension '" + loaded.manifest.id() + "' threw while disabling", unwrap(ex));
            } finally {
                closeQuietly(loaded);
                loaded.state = ExtensionState.DISABLED;
            }
            logger.info("extension '" + loaded.manifest.id() + "' disabled");
        }
        enableOrder.clear();
    }

    /** Snapshot for {@code /sparklee status}, ordered by id. */
    public synchronized List<ExtensionStatus> status() {
        List<ExtensionStatus> out = new ArrayList<>();
        for (Loaded loaded : loadedById.values()) {
            String id = loaded.manifest != null
                    ? loaded.manifest.id()
                    : loaded.jar.getFileName().toString();
            String version = loaded.manifest != null ? loaded.manifest.version() : "?";
            out.add(new ExtensionStatus(id, version, loaded.state, loaded.detail));
        }
        out.sort(Comparator.comparing(ExtensionStatus::id));
        return List.copyOf(out);
    }

    public synchronized long enabledCount() {
        return loadedById.values().stream().filter(l -> l.state == ExtensionState.ENABLED).count();
    }

    public synchronized long failedCount() {
        return loadedById.values().stream().filter(l -> l.state == ExtensionState.FAILED).count();
    }

    private List<Path> listJars() throws IOException {
        try (Stream<Path> stream = Files.list(extensionsDir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
    }

    private ExtensionManifest readManifest(Path jar) throws IOException {
        Properties properties = new Properties();
        try (var jarFile = new java.util.jar.JarFile(jar.toFile())) {
            var entry = jarFile.getJarEntry(MANIFEST_ENTRY);
            if (entry == null) {
                throw new IllegalArgumentException(
                        "jar is missing " + MANIFEST_ENTRY + " at its root");
            }
            try (InputStream in = jarFile.getInputStream(entry)) {
                properties.load(in);
            }
        }
        return ExtensionManifest.fromProperties(properties);
    }

    private void enableOne(Path jar, ExtensionManifest manifest) {
        Loaded loaded = new Loaded(jar, manifest);
        register(loaded);
        URLClassLoader classLoader = null;
        try {
            classLoader = new URLClassLoader(
                    new URL[] {jar.toUri().toURL()},
                    SparkleeExtension.class.getClassLoader());
            loaded.classLoader = classLoader;

            Class<?> mainClass = Class.forName(manifest.mainClass(), true, classLoader);
            if (!SparkleeExtension.class.isAssignableFrom(mainClass)) {
                throw new IllegalArgumentException(
                        "main class " + manifest.mainClass() + " does not implement SparkleeExtension");
            }
            var constructor = mainClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            loaded.instance = (SparkleeExtension) constructor.newInstance();

            Path dataFolder = extensionsDir.resolve(manifest.id());
            Files.createDirectories(dataFolder);
            Logger extensionLogger = Logger.getLogger(logger.getName() + "." + manifest.id());
            loaded.context = new CoreExtensionContext(scheduler, platform, extensionLogger, dataFolder);

            loaded.instance.onLoad(loaded.context);
            loaded.instance.onEnable(loaded.context);
            loaded.state = ExtensionState.ENABLED;
            enableOrder.add(loaded);
            logger.info("extension '" + manifest.id() + "' v" + manifest.version() + " enabled");
        } catch (Throwable ex) {
            Throwable cause = unwrap(ex);
            loaded.fail("failed to load: " + describe(cause));
            logger.log(Level.WARNING,
                    "extension '" + manifest.id() + "' (" + jar.getFileName() + ") disabled, it failed to load",
                    cause);
            closeQuietly(loaded);
        }
    }

    private void failJar(Path jar, String reason) {
        Loaded failed = new Loaded(jar, null);
        failed.fail(reason != null ? reason : "unreadable jar");
        registerJarFailure(failed);
    }

    /**
     * For jars rejected before they can load (missing manifest, duplicate id,
     * incompatible API): keyed by jar file name so a valid jar with the same
     * manifest id still keeps the plain id in {@code /sparklee status}.
     */
    private void registerJarFailure(Loaded failed) {
        loadedById.put(failed.jar.getFileName().toString(), failed);
        logFailure(failed);
    }

    private void register(Loaded loaded) {
        String key = loaded.manifest != null
                ? loaded.manifest.id()
                : loaded.jar.getFileName().toString();
        // Defensive only: manifest ids cannot collide with jar file names
        // (ids contain no dot). Keeps both entries if that ever changes.
        if (loadedById.containsKey(key)) {
            key = key + " (" + loaded.jar.getFileName() + ")";
        }
        loadedById.put(key, loaded);
    }

    private void logFailure(Loaded loaded) {
        String id = loaded.manifest != null ? loaded.manifest.id() : loaded.jar.getFileName().toString();
        logger.warning("extension jar '" + loaded.jar.getFileName() + "' (" + id + ") disabled: " + loaded.detail);
    }

    private static ExtensionManifest candidateById(List<ExtensionManifest> candidates, String id) {
        for (ExtensionManifest manifest : candidates) {
            if (manifest.id().equals(id)) {
                return manifest;
            }
        }
        return null;
    }

    private static Throwable unwrap(Throwable ex) {
        if (ex instanceof InvocationTargetException ite && ite.getTargetException() != null) {
            return ite.getTargetException();
        }
        return ex;
    }

    private static String describe(Throwable ex) {
        String message = ex.getMessage();
        return ex.getClass().getSimpleName() + (message != null && !message.isBlank() ? ": " + message : "");
    }

    private void closeQuietly(Loaded loaded) {
        if (loaded.classLoader != null) {
            try {
                loaded.classLoader.close();
            } catch (IOException | RuntimeException ignored) {
                // Closing a broken loader must never block shutdown.
            }
            loaded.classLoader = null;
        }
    }

    /** One jar's journey: manifest (maybe null), classloader, instance, outcome. */
    private static final class Loaded {
        final Path jar;
        final ExtensionManifest manifest;
        URLClassLoader classLoader;
        SparkleeExtension instance;
        CoreExtensionContext context;
        ExtensionState state = ExtensionState.FAILED;
        String detail;

        Loaded(Path jar, ExtensionManifest manifest) {
            this.jar = jar;
            this.manifest = manifest;
        }

        void fail(String detail) {
            state = ExtensionState.FAILED;
            this.detail = detail;
        }
    }
}
