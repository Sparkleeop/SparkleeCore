package dev.sparklee.core.text;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/**
 * Shared text service: per-module, per-locale language files rendered with
 * MiniMessage, legacy {@code &}/{@code §} codes, {@code &#RRGGBB} hex and
 * optional PlaceholderAPI expansion.
 *
 * <p>Files live in {@code <plugin data folder>/lang/<module>/<locale>.yml}.
 * Bundled defaults are read from the jar at {@code lang/<module>/<locale>.yml}
 * and copied to the data folder when missing. English ({@code en}) is always
 * the fallback language.
 *
 * <p>The service is safe to call from any thread: loaded bundles and the
 * placeholder hook are immutable after {@link #load()}.
 */
public final class TextService {

    /** Language used when the configured one is missing or a key is untranslated. */
    public static final String DEFAULT_LOCALE = "en";

    private static final String[] SHIPPED_LOCALES = {DEFAULT_LOCALE, "pl"};
    private static final Pattern LOCALE = Pattern.compile("[a-z][a-z0-9_-]{0,15}");
    private static final Pattern BUNDLE_ID = Pattern.compile("[a-z][a-z0-9_-]*");
    private static final Pattern PLACEHOLDER_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private final Path dataFolder;
    private final Logger logger;
    private final String language;
    private final PlaceholderHook injectedHook;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final Map<String, Bundle> bundles = new ConcurrentHashMap<>();
    private final Set<String> warnedMissing = ConcurrentHashMap.newKeySet();
    private volatile PlaceholderHook placeholderHook;

    /**
     * @param dataFolder plugin data folder (the one that holds {@code config.yml})
     * @param logger     core logger
     * @param language   configured language code from {@code config.yml}; blank or invalid means {@code en}
     */
    public TextService(Path dataFolder, Logger logger, String language) {
        this(dataFolder, logger, language, null);
    }

    /**
     * @param placeholderHook fixed hook for tests; {@code null} means detect PlaceholderAPI
     */
    public TextService(Path dataFolder, Logger logger, String language, PlaceholderHook placeholderHook) {
        this.dataFolder = Objects.requireNonNull(dataFolder, "dataFolder");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.injectedHook = placeholderHook;
        String normalized = language == null ? "" : language.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            this.language = DEFAULT_LOCALE;
        } else if (LOCALE.matcher(normalized).matches()) {
            this.language = normalized;
        } else {
            logger.warning("language '" + language + "' in config.yml is not a valid locale code; using '"
                    + DEFAULT_LOCALE + "'");
            this.language = DEFAULT_LOCALE;
        }
    }

    /** Call once on plugin enable, before any bundle is requested. */
    public void load() {
        placeholderHook = injectedHook != null ? injectedHook : PapiPlaceholderHook.detect(logger);
    }

    /** Active language code, for example {@code en} or {@code pl}. */
    public String language() {
        return language;
    }

    /**
     * Expands PlaceholderAPI placeholders in {@code text} for {@code player}
     * without parsing MiniMessage or legacy formatting. Returns the text
     * unchanged when PlaceholderAPI is not installed or no player is given.
     */
    public String applyPlaceholders(Player player, String text) {
        if (player == null || text == null) {
            return text;
        }
        PlaceholderHook hook = placeholderHook;
        if (hook == null) {
            return text;
        }
        try {
            String expanded = hook.apply(player, text);
            return expanded == null ? text : expanded;
        } catch (RuntimeException ex) {
            logger.log(Level.WARNING, "placeholder expansion failed for a requirement", ex);
            return text;
        }
    }

    /**
     * Returns the messages of one module. On first use the bundled defaults
     * {@code lang/<module>/<locale>.yml} are copied to the data folder.
     *
     * @param moduleId lowercase module id, for example {@code homes}
     */
    public Messages bundle(String moduleId) {
        Objects.requireNonNull(moduleId, "moduleId");
        if (!BUNDLE_ID.matcher(moduleId).matches()) {
            throw new IllegalArgumentException("invalid message bundle id '" + moduleId + "'");
        }
        bundles.computeIfAbsent(moduleId, this::loadBundle);
        return new Messages(this, moduleId);
    }

    /** Raw template in the active language, or {@code null} when the key exists in no loaded or bundled file. */
    String raw(String moduleId, String key) {
        Objects.requireNonNull(key, "key");
        Bundle bundle = bundles.computeIfAbsent(moduleId, this::loadBundle);
        return bundle.lookup(key, language);
    }

    Component render(String moduleId, String key, Player player, String... placeholders) {
        Objects.requireNonNull(key, "key");
        String[] pairs = validate(placeholders);

        String template = raw(moduleId, key);
        if (template == null) {
            if (warnedMissing.add(moduleId + "." + key)) {
                logger.warning("missing message '" + moduleId + "." + key + "' for language '" + language
                        + "' (fallback '" + DEFAULT_LOCALE + "')");
            }
            return Component.text("[missing message: " + moduleId + "." + key + "]").color(NamedTextColor.RED);
        }
        return renderTemplate(template, player, pairs, "message '" + moduleId + "." + key + "'");
    }

    /**
     * Renders a custom template (MiniMessage, legacy codes and {@code &#RRGGBB}
     * hex) with the same placeholder and PlaceholderAPI handling as message
     * keys. Placeholder values are inserted as plain text, never as markup.
     */
    public Component renderTemplate(String template, Player player, String... placeholders) {
        Objects.requireNonNull(template, "template");
        return renderTemplate(template, player, validate(placeholders), "template");
    }

    private Component renderTemplate(String template, Player player, String[] pairs, String what) {
        TagResolver.Builder resolvers = TagResolver.builder();
        String formatted = template;
        for (int i = 0; i < pairs.length; i += 2) {
            String name = pairs[i];
            // Accept legacy %name% as well as <name>; the value itself is
            // supplied as an unparsed placeholder below and never treated as markup.
            formatted = formatted.replace("%" + name + "%", "<" + name + ">");
            resolvers.resolver(Placeholder.unparsed(name, pairs[i + 1]));
        }

        PlaceholderHook hook = placeholderHook;
        if (player != null && hook != null) {
            try {
                String expanded = hook.apply(player, formatted);
                if (expanded != null) {
                    formatted = expanded;
                }
            } catch (RuntimeException ex) {
                logger.log(Level.WARNING, "placeholder expansion failed for " + what, ex);
            }
        }

        String miniMessageText = TextFormat.toMiniMessage(formatted);
        TagResolver resolver = resolvers.build();
        try {
            return miniMessage.deserialize(miniMessageText, resolver);
        } catch (RuntimeException ex) {
            logger.warning(what + " has invalid formatting: " + ex.getMessage());
            try {
                return Component.text(miniMessage.stripTags(miniMessageText, resolver));
            } catch (RuntimeException ignored) {
                return Component.text(formatted);
            }
        }
    }

    private static String[] validate(String[] placeholders) {
        if (placeholders == null) {
            return new String[0];
        }
        if (placeholders.length % 2 != 0) {
            throw new IllegalArgumentException("placeholders must be name/value pairs, got " + placeholders.length + " values");
        }
        for (int i = 0; i < placeholders.length; i += 2) {
            String name = placeholders[i];
            if (name == null || !PLACEHOLDER_NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("invalid placeholder name '" + name
                        + "' (use letters, digits and underscore, starting with a letter or underscore)");
            }
            if (placeholders[i + 1] == null) {
                throw new IllegalArgumentException("placeholder '" + name + "' has a null value");
            }
        }
        return placeholders;
    }

    private Bundle loadBundle(String moduleId) {
        if (!BUNDLE_ID.matcher(moduleId).matches()) {
            throw new IllegalArgumentException("invalid message bundle id '" + moduleId + "'");
        }
        Path dir = dataFolder.resolve("lang").resolve(moduleId);
        Map<String, Map<String, String>> disk = new HashMap<>();
        Map<String, Map<String, String>> bundled = new HashMap<>();
        ClassLoader loader = TextService.class.getClassLoader();
        LinkedHashSet<String> locales = new LinkedHashSet<>();
        for (String shipped : SHIPPED_LOCALES) {
            locales.add(shipped);
        }
        locales.add(language);

        try {
            Files.createDirectories(dir);
        } catch (IOException ex) {
            logger.log(Level.WARNING, "cannot create language folder " + dir + "; using bundled defaults only", ex);
        }

        for (String locale : locales) {
            String resource = "lang/" + moduleId + "/" + locale + ".yml";
            try (InputStream in = loader.getResourceAsStream(resource)) {
                if (in == null) {
                    continue;
                }
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                Map<String, String> defaults;
                try {
                    defaults = flatten(text, "bundled " + resource);
                } catch (RuntimeException ex) {
                    logger.log(Level.WARNING, "bundled language file " + resource + " is invalid; ignoring it", ex);
                    continue;
                }
                bundled.put(locale, defaults);
                Path target = dir.resolve(locale + ".yml");
                if (!Files.exists(target)) {
                    try {
                        Files.writeString(target, text, StandardCharsets.UTF_8);
                        logger.info("created language file " + target);
                    } catch (IOException ex) {
                        logger.log(Level.WARNING, "cannot write language file " + target, ex);
                    }
                }
            } catch (IOException ex) {
                logger.log(Level.WARNING, "cannot read bundled language file " + resource, ex);
            }
        }

        if (Files.isDirectory(dir)) {
            List<Path> files;
            try (Stream<Path> stream = Files.list(dir)) {
                files = stream.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".yml"))
                        .sorted()
                        .toList();
            } catch (IOException ex) {
                logger.log(Level.WARNING, "cannot list language folder " + dir, ex);
                files = List.of();
            }
            for (Path file : files) {
                String name = file.getFileName().toString();
                String locale = name.substring(0, name.length() - 4).toLowerCase(Locale.ROOT);
                try {
                    disk.put(locale, flatten(Files.readString(file, StandardCharsets.UTF_8), file.toString()));
                } catch (IOException | RuntimeException ex) {
                    logger.log(Level.WARNING, "skipping unreadable language file " + file, ex);
                }
            }
        }

        return new Bundle(Map.copyOf(disk), Map.copyOf(bundled));
    }

    private static Map<String, String> flatten(String yaml, String source) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.loadFromString(yaml);
        } catch (InvalidConfigurationException ex) {
            throw new IllegalArgumentException("invalid YAML in " + source + ": " + ex.getMessage(), ex);
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : config.getValues(true).entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof ConfigurationSection) {
                continue;
            }
            out.put(entry.getKey(), value instanceof String s ? s : String.valueOf(value));
        }
        return out;
    }

    /** Loaded language data for one module. */
    private record Bundle(Map<String, Map<String, String>> disk, Map<String, Map<String, String>> bundled) {

        String lookup(String key, String locale) {
            String found = lookupIn(disk, locale, key);
            if (found == null) {
                found = lookupIn(bundled, locale, key);
            }
            if (found == null && !DEFAULT_LOCALE.equals(locale)) {
                found = lookupIn(disk, DEFAULT_LOCALE, key);
            }
            if (found == null && !DEFAULT_LOCALE.equals(locale)) {
                found = lookupIn(bundled, DEFAULT_LOCALE, key);
            }
            return found;
        }

        private static String lookupIn(Map<String, Map<String, String>> maps, String locale, String key) {
            Map<String, String> messages = maps.get(locale);
            return messages == null ? null : messages.get(key);
        }
    }
}
