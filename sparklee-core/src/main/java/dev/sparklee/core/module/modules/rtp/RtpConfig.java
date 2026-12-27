package dev.sparklee.core.module.modules.rtp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Settings from {@code features/rtp.yml}. A missing file, or a file that only
 * carries the core {@code enabled} toggle, is replaced with the fully commented
 * default template. Older files keep their values and receive any missing
 * top-level section appended with its defaults. Invalid YAML or values throw
 * {@link IllegalArgumentException} before the file is touched, so a bad config
 * fails only the rtp module.
 */
public record RtpConfig(
        Settings settings,
        MenuConfig menu,
        AdminConfig admin,
        Map<String, Destination> destinations) {

    /** Upper bound for radii edited in the admin menu, in blocks. */
    public static final int MAX_RADIUS = 30_000_000;
    /** Upper bound for a cooldown edited in the admin menu, in seconds (30 days). */
    public static final int MAX_COOLDOWN_SECONDS = 2_592_000;
    /** Upper bound for a warmup, in seconds. */
    public static final int MAX_WARMUP_SECONDS = 300;

    private static final Pattern TOP_KEY = Pattern.compile("(?m)^['\"]?([A-Za-z0-9_-]+)['\"]?[ ]*:");
    private static final Pattern DESTINATION_ID = Pattern.compile("[a-z][a-z0-9_-]{0,31}");
    private static final Pattern BIOME_ID = Pattern.compile("[a-z0-9_.-]+(:[a-z0-9_./-]+)?");
    private static final Pattern SOUND_NAME = Pattern.compile("[A-Za-z0-9_]+");
    private static final String HEADER =
            "# SparkleeCore RTP settings. Missing sections are appended with defaults.\n";

    static final List<String> DEFAULT_UNSAFE_MATERIALS = List.of(
            "WATER", "LAVA", "FIRE", "SOUL_FIRE", "CACTUS", "MAGMA_BLOCK", "POWDER_SNOW",
            "SWEET_BERRY_BUSH", "CAMPFIRE", "SOUL_CAMPFIRE",
            "OAK_LEAVES", "SPRUCE_LEAVES", "BIRCH_LEAVES", "JUNGLE_LEAVES", "ACACIA_LEAVES",
            "DARK_OAK_LEAVES", "MANGROVE_LEAVES", "CHERRY_LEAVES", "AZALEA_LEAVES",
            "FLOWERING_AZALEA_LEAVES", "PALE_OAK_LEAVES");

    static final List<String> DEFAULT_BLACKLISTED_BIOMES = List.of(
            "ocean", "deep_ocean", "cold_ocean", "deep_cold_ocean", "lukewarm_ocean",
            "deep_lukewarm_ocean", "warm_ocean", "deep_frozen_ocean", "frozen_ocean");

    public static final String DEFAULT_TEMPLATE = """
            enabled: true
            # Cooldowns, warmup, search and safety. All times are in seconds.
            settings:
              # Cooldown used by destinations whose cooldown-seconds is -1.
              default-cooldown-seconds: 300
              # Countdown before the landing search (0 turns it off; warmup-seconds per destination overrides).
              warmup-seconds: 5
              cancel-on-move: true
              cancel-on-damage: true
              # How far a player may move during warmup before it cancels, in blocks.
              move-tolerance: 0.5
              # Random positions tried per teleport before giving up. Each try loads one chunk asynchronously.
              search-attempts: 64
              # Radius defaults for destinations that do not set min-radius / max-radius.
              default-min-radius: 100
              default-max-radius: 1500
              # Lowest and highest block Y searched for a landing spot (clamped to the world build height).
              min-y: -64
              max-y: 320
              # In Nether worlds the search stays below the bedrock roof and never above this Y.
              nether-max-y: 127
              # Players standing in these worlds cannot use RTP (sparklee.rtp.bypass.worlds ignores this).
              # A destination whose world is listed here is disabled with an explanation.
              blocked-worlds: []
              # Materials that may never be the ground, the feet block or the head block of a landing spot.
              unsafe-materials:
                - WATER
                - LAVA
                - FIRE
                - SOUL_FIRE
                - CACTUS
                - MAGMA_BLOCK
                - POWDER_SNOW
                - SWEET_BERRY_BUSH
                - CAMPFIRE
                - SOUL_CAMPFIRE
                - OAK_LEAVES
                - SPRUCE_LEAVES
                - BIRCH_LEAVES
                - JUNGLE_LEAVES
                - ACACIA_LEAVES
                - DARK_OAK_LEAVES
                - MANGROVE_LEAVES
                - CHERRY_LEAVES
                - AZALEA_LEAVES
                - FLOWERING_AZALEA_LEAVES
                - PALE_OAK_LEAVES
              # Biomes never chosen as a landing spot ("namespace:path" or just the path).
              blacklisted-biomes:
                - ocean
                - deep_ocean
                - cold_ocean
                - deep_cold_ocean
                - lukewarm_ocean
                - deep_lukewarm_ocean
                - warm_ocean
                - deep_frozen_ocean
                - frozen_ocean
              # Sound enum names; unknown names are silent and "" silences a sound.
              sounds:
                tick: BLOCK_NOTE_BLOCK_HAT
                cancel: ENTITY_VILLAGER_NO
                teleport: ENTITY_ENDEREYE_LAUNCH
                error: BLOCK_NOTE_BLOCK_BASS
                click: UI_BUTTON_CLICK
              # Action bar shown during the warmup countdown.
              warmup-action-bar: "&eTeleporting in &b<seconds>s &7- don't move"
            # Main /rtp menu. Each destination's icon and slot live under destinations below.
            menu:
              title: "&bRandom Teleport"
              size: 27
              filler: { material: GRAY_STAINED_GLASS_PANE, name: " " }
            # /adminrtp menus. The destination list reuses each destination's icon and slot.
            admin-menu:
              title: "&bRTP settings"
              size: 27
              filler: { material: GRAY_STAINED_GLASS_PANE, name: " " }
              edit-title: "&bRTP settings: <destination>"
              edit-size: 27
              edit-filler: { material: GRAY_STAINED_GLASS_PANE, name: " " }
              # Left-click decreases, right-click increases, by the configured step.
              toggle: { slot: 10, material: LIME_DYE, disabled-material: GRAY_DYE, name: "&fEnabled: <state>", lore: ["&7Click to turn this destination on or off."] }
              min-radius: { slot: 11, material: PAPER, name: "&fMin radius: &b<value> blocks", lore: ["&7Left-click: &c-<step>", "&7Right-click: &a+<step>"], step: 100 }
              max-radius: { slot: 12, material: PAPER, name: "&fMax radius: &b<value> blocks", lore: ["&7Left-click: &c-<step>", "&7Right-click: &a+<step>"], step: 100 }
              cooldown: { slot: 13, material: CLOCK, name: "&fCooldown: &b<value>s", lore: ["&7Left-click: &c-<step>s", "&7Right-click: &a+<step>s"], step: 30 }
              back: { slot: 22, material: ARROW, name: "&aBack", lore: ["&7Back to the destination list."] }
            # Destinations shown in /rtp. Add as many as you like; each may point at any world.
            # Center defaults to the world's spawn point; set center-x and center-z together to change it.
            destinations:
              overworld:
                display-name: "Overworld"
                world: world
                enabled: true
                slot: 11
                # Empty permission means any player with sparklee.rtp.use.
                permission: ""
                min-radius: 100
                max-radius: 1500
                # center-x: 0
                # center-z: 0
                # -1 uses settings.default-cooldown-seconds; 0 means no cooldown.
                cooldown-seconds: -1
                # -1 uses settings.warmup-seconds; 0 skips the countdown.
                warmup-seconds: -1
                cost: 0.0
                icon:
                  material: GRASS_BLOCK
                  name: "&a<destination>"
                  lore:
                    - "&7World: &f<world>"
                    - "&7Range: &f<min_radius> - <max_radius> blocks"
                    - "&7Cooldown: &f<cooldown>"
                    - "&7Cost: &f<cost>"
              nether:
                display-name: "Nether"
                world: world_nether
                enabled: true
                slot: 13
                permission: ""
                min-radius: 100
                max-radius: 1000
                cooldown-seconds: -1
                warmup-seconds: -1
                cost: 0.0
                icon:
                  material: NETHERRACK
                  name: "&c<destination>"
                  lore:
                    - "&7World: &f<world>"
                    - "&7Range: &f<min_radius> - <max_radius> blocks"
                    - "&7Cooldown: &f<cooldown>"
                    - "&7Cost: &f<cost>"
              end:
                display-name: "End"
                world: world_the_end
                enabled: true
                slot: 15
                permission: ""
                min-radius: 200
                max-radius: 1000
                cooldown-seconds: -1
                warmup-seconds: -1
                cost: 0.0
                icon:
                  material: END_STONE
                  name: "&d<destination>"
                  lore:
                    - "&7World: &f<world>"
                    - "&7Range: &f<min_radius> - <max_radius> blocks"
                    - "&7Cooldown: &f<cooldown>"
                    - "&7Cost: &f<cost>"
            """;

    private static final Map<String, String> SECTION_DEFAULTS = new LinkedHashMap<>();

    static {
        YamlConfiguration yml = new YamlConfiguration();
        try {
            yml.loadFromString(DEFAULT_TEMPLATE);
        } catch (InvalidConfigurationException ex) {
            throw new IllegalStateException(ex);
        }
        for (String key : yml.getKeys(false)) {
            if (key.equals("enabled")) {
                continue;
            }
            YamlConfiguration single = new YamlConfiguration();
            single.set(key, yml.get(key));
            SECTION_DEFAULTS.put(key, single.saveToString());
        }
    }

    public RtpConfig {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(admin, "admin");
        destinations = destinations == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(destinations));
    }

    /** Default configuration with the bundled three destinations. */
    public static RtpConfig defaults() {
        return parseTemplate(DEFAULT_TEMPLATE);
    }

    /**
     * Reads the config file, creating the commented default template when it
     * is missing or only holds the core toggle, and appending missing sections
     * to older files. Invalid YAML or values throw without modifying the file.
     */
    public static RtpConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (!source.isBlank()) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException("features/rtp.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }

        Set<String> rawKeys = topKeys(source);
        boolean onlyCoreToggle = rawKeys.stream().allMatch("enabled"::equals);
        if (!exists || source.isBlank() || onlyCoreToggle) {
            String template = HEADER + DEFAULT_TEMPLATE;
            if (yaml.contains("enabled") && Boolean.FALSE.equals(yaml.get("enabled"))) {
                template = template.replaceFirst("(?m)^enabled: true$", "enabled: false");
            }
            RtpConfig fresh = parseTemplate(template);
            Path parent = configFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(configFile, template, StandardCharsets.UTF_8);
            return fresh;
        }

        // Build the merged config in memory and validate it first: an invalid
        // file fails without writing anything.
        StringBuilder append = new StringBuilder();
        for (Map.Entry<String, String> entry : SECTION_DEFAULTS.entrySet()) {
            if (!rawKeys.contains(entry.getKey())) {
                append.append("# ").append(entry.getKey()).append(" defaults:\n")
                        .append(entry.getValue()).append('\n');
            }
        }
        String prefix = !source.isEmpty() && !source.endsWith("\n") ? "\n" : "";
        String merged = append.isEmpty() ? source : source + prefix + append;
        YamlConfiguration mergedYaml = new YamlConfiguration();
        try {
            mergedYaml.loadFromString(merged);
        } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
            throw new IllegalArgumentException("features/rtp.yml is not valid YAML: " + ex.getMessage(), ex);
        }
        RtpConfig config = loadFromYaml(mergedYaml);
        if (!append.isEmpty()) {
            Files.writeString(configFile, prefix + append, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return config;
    }

    private static Set<String> topKeys(String source) {
        Set<String> keys = new LinkedHashSet<>();
        Matcher matcher = TOP_KEY.matcher(source);
        while (matcher.find()) {
            keys.add(matcher.group(1));
        }
        return keys;
    }

    private static RtpConfig parseTemplate(String template) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(template);
        } catch (InvalidConfigurationException ex) {
            throw new IllegalStateException("bundled rtp default template is invalid", ex);
        }
        return loadFromYaml(yaml);
    }

    static RtpConfig loadFromYaml(ConfigurationSection yaml) {
        Settings settings = Settings.parse(optionalSection(yaml, "settings"), "settings");
        MenuConfig menu = MenuConfig.parse(optionalSection(yaml, "menu"), "menu");
        AdminConfig admin = AdminConfig.parse(optionalSection(yaml, "admin-menu"), "admin-menu");
        Map<String, Destination> destinations = parseDestinations(
                optionalSection(yaml, "destinations"), settings, menu, admin);
        return new RtpConfig(settings, menu, admin, destinations);
    }

    /**
     * Writes the four admin-editable fields of one destination back to the
     * config file, leaving every other key, and its comments, intact.
     */
    public static void writeDestination(Path configFile, Destination destination) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        Objects.requireNonNull(destination, "destination");
        String source = Files.readString(configFile, StandardCharsets.UTF_8);
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.options().parseComments(true);
            yaml.loadFromString(source);
        } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
            throw new IllegalArgumentException("features/rtp.yml is not valid YAML: " + ex.getMessage(), ex);
        }
        if (yaml.getConfigurationSection("destinations") == null
                || yaml.getConfigurationSection("destinations." + destination.id()) == null) {
            throw new IllegalArgumentException(
                    "features/rtp.yml: destination '" + destination.id() + "' no longer exists");
        }
        String base = "destinations." + destination.id();
        yaml.set(base + ".enabled", destination.enabled());
        yaml.set(base + ".min-radius", destination.minRadius());
        yaml.set(base + ".max-radius", destination.maxRadius());
        yaml.set(base + ".cooldown-seconds", destination.cooldownSeconds());
        Files.writeString(configFile, yaml.saveToString(), StandardCharsets.UTF_8);
    }

    /** True when {@code worldName} is in {@code settings.blocked-worlds} (case-insensitive). */
    public static boolean isBlockedWorld(RtpConfig config, String worldName) {
        if (worldName == null) {
            return false;
        }
        String wanted = worldName.trim().toLowerCase(Locale.ROOT);
        for (String blocked : config.settings().blockedWorlds()) {
            if (blocked.equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    // ---- sections ----------------------------------------------------------

    /** Global cooldown, warmup, search and safety settings. */
    public record Settings(
            int defaultCooldownSeconds,
            int warmupSeconds,
            boolean cancelOnMove,
            boolean cancelOnDamage,
            double moveTolerance,
            int searchAttempts,
            int defaultMinRadius,
            int defaultMaxRadius,
            int minY,
            int maxY,
            int netherMaxY,
            List<String> blockedWorlds,
            Set<Material> unsafeMaterials,
            Set<String> blacklistedBiomes,
            Sounds sounds,
            String warmupActionBar) {

        public Settings {
            blockedWorlds = blockedWorlds == null ? List.of() : List.copyOf(blockedWorlds);
            unsafeMaterials = unsafeMaterials == null ? Set.of() : java.util.Collections.unmodifiableSet(
                    new LinkedHashSet<>(unsafeMaterials));
            blacklistedBiomes = blacklistedBiomes == null ? Set.of() : java.util.Collections.unmodifiableSet(
                    new LinkedHashSet<>(blacklistedBiomes));
            Objects.requireNonNull(sounds, "sounds");
            warmupActionBar = warmupActionBar == null ? "" : warmupActionBar;
        }

        static Settings parse(ConfigurationSection s, String where) {
            if (s == null) {
                s = new YamlConfiguration();
            }
            String p = "features/rtp.yml: " + where + ".";
            int defaultCooldown = intValue(s, "default-cooldown-seconds", 300, 0, MAX_COOLDOWN_SECONDS, p);
            int warmup = intValue(s, "warmup-seconds", 5, 0, MAX_WARMUP_SECONDS, p);
            boolean cancelMove = boolValue(s, "cancel-on-move", true, p);
            boolean cancelDamage = boolValue(s, "cancel-on-damage", true, p);
            double tolerance = doubleValue(s, "move-tolerance", 0.5, 0d, 1024d, p);
            int attempts = intValue(s, "search-attempts", 64, 1, 500, p);
            int defaultMin = intValue(s, "default-min-radius", 100, 0, MAX_RADIUS, p);
            int defaultMax = intValue(s, "default-max-radius", 1500, 1, MAX_RADIUS, p);
            if (defaultMax < defaultMin) {
                throw new IllegalArgumentException(
                        p + "default-max-radius (" + defaultMax + ") must be at least default-min-radius ("
                                + defaultMin + ")");
            }
            int minY = intValue(s, "min-y", -64, -2048, 2048, p);
            int maxY = intValue(s, "max-y", 320, -2048, 2048, p);
            if (maxY <= minY) {
                throw new IllegalArgumentException(p + "max-y (" + maxY + ") must be greater than min-y (" + minY + ")");
            }
            int netherMaxY = intValue(s, "nether-max-y", 127, -2048, 2048, p);
            List<String> blocked = lowerStringList(s.get("blocked-worlds"), "blocked-worlds", p, false);
            Set<Material> unsafe = materials(s.get("unsafe-materials"), "unsafe-materials", p,
                    DEFAULT_UNSAFE_MATERIALS);
            Set<String> biomes = biomes(s.get("blacklisted-biomes"), "blacklisted-biomes", p,
                    DEFAULT_BLACKLISTED_BIOMES);
            Sounds sounds = Sounds.parse(optionalSection(s, "sounds"));
            String actionBar = s.contains("warmup-action-bar")
                    ? requireString(s.get("warmup-action-bar"), p + "warmup-action-bar")
                    : "&eTeleporting in &b<seconds>s &7- don't move";
            return new Settings(defaultCooldown, warmup, cancelMove, cancelDamage, tolerance, attempts,
                    defaultMin, defaultMax, minY, maxY, netherMaxY, blocked, unsafe, biomes, sounds, actionBar);
        }
    }

    /** Sound enum names; {@code null} means silent. */
    public record Sounds(String tick, String cancel, String teleport, String error, String click) {

        static Sounds parse(ConfigurationSection s) {
            if (s == null) {
                return new Sounds("BLOCK_NOTE_BLOCK_HAT", "ENTITY_VILLAGER_NO", "ENTITY_ENDEREYE_LAUNCH",
                        "BLOCK_NOTE_BLOCK_BASS", "UI_BUTTON_CLICK");
            }
            return new Sounds(
                    sound(s, "tick", "BLOCK_NOTE_BLOCK_HAT"),
                    sound(s, "cancel", "ENTITY_VILLAGER_NO"),
                    sound(s, "teleport", "ENTITY_ENDEREYE_LAUNCH"),
                    sound(s, "error", "BLOCK_NOTE_BLOCK_BASS"),
                    sound(s, "click", "UI_BUTTON_CLICK"));
        }

        private static String sound(ConfigurationSection s, String key, String fallback) {
            if (!s.contains(key)) {
                return fallback;
            }
            Object raw = s.get(key);
            if (raw == null) {
                return null;
            }
            if (!(raw instanceof String text)) {
                throw new IllegalArgumentException("features/rtp.yml: settings.sounds." + key
                        + " must be a sound enum name or blank");
            }
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            if (!SOUND_NAME.matcher(trimmed).matches()) {
                throw new IllegalArgumentException("features/rtp.yml: settings.sounds." + key + " '" + text
                        + "' is not a sound enum name");
            }
            return trimmed.toUpperCase(Locale.ROOT);
        }
    }

    /** Main RTP menu chrome. Destination icons and slots come from each destination. */
    public record MenuConfig(String title, int size, RtpIcon filler) {

        public MenuConfig {
            title = requireText(title, "menu.title");
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException("features/rtp.yml: menu.size must be 27, 36, 45 or 54");
            }
            Objects.requireNonNull(filler, "filler");
        }

        static MenuConfig parse(ConfigurationSection s, String where) {
            if (s == null) {
                s = new YamlConfiguration();
            }
            String p = "features/rtp.yml: " + where + ".";
            String title = s.contains("title") ? requireText(s.get("title"), p + "title") : "&bRandom Teleport";
            int size = intValue(s, "size", 27, 1, 54, p);
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException(p + "size must be 27, 36, 45 or 54");
            }
            RtpIcon filler = parseIcon(s, "filler", defaultFiller(), p);
            return new MenuConfig(title, size, filler);
        }
    }

    /** /adminrtp chrome and edit buttons. */
    public record AdminConfig(
            String title,
            int size,
            RtpIcon filler,
            String editTitle,
            int editSize,
            RtpIcon editFiller,
            ToggleButton toggle,
            StepperButton minRadius,
            StepperButton maxRadius,
            StepperButton cooldown,
            BackButton back) {

        public AdminConfig {
            title = requireText(title, "admin-menu.title");
            editTitle = requireText(editTitle, "admin-menu.edit-title");
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException("features/rtp.yml: admin-menu.size must be 27, 36, 45 or 54");
            }
            if (!isValidMenuSize(editSize)) {
                throw new IllegalArgumentException("features/rtp.yml: admin-menu.edit-size must be 27, 36, 45 or 54");
            }
            Objects.requireNonNull(filler, "filler");
            Objects.requireNonNull(editFiller, "editFiller");
            Objects.requireNonNull(toggle, "toggle");
            Objects.requireNonNull(minRadius, "minRadius");
            Objects.requireNonNull(maxRadius, "maxRadius");
            Objects.requireNonNull(cooldown, "cooldown");
            Objects.requireNonNull(back, "back");
        }

        static AdminConfig parse(ConfigurationSection s, String where) {
            if (s == null) {
                s = new YamlConfiguration();
            }
            String p = "features/rtp.yml: " + where + ".";
            String title = s.contains("title") ? requireText(s.get("title"), p + "title") : "&bRTP settings";
            int size = intValue(s, "size", 27, 1, 54, p);
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException(p + "size must be 27, 36, 45 or 54");
            }
            RtpIcon filler = parseIcon(s, "filler", defaultFiller(), p);
            String editTitle = s.contains("edit-title")
                    ? requireText(s.get("edit-title"), p + "edit-title")
                    : "&bRTP settings: <destination>";
            int editSize = intValue(s, "edit-size", 27, 1, 54, p);
            if (!isValidMenuSize(editSize)) {
                throw new IllegalArgumentException(p + "edit-size must be 27, 36, 45 or 54");
            }
            RtpIcon editFiller = parseIcon(s, "edit-filler", defaultFiller(), p);

            ConfigurationSection toggle = optionalSection(s, "toggle");
            if (toggle == null) {
                toggle = new YamlConfiguration();
            }
            String tp = p + "toggle.";
            ToggleButton toggleButton = new ToggleButton(
                    slot(toggle, "slot", 10, editSize, tp),
                    parseMaterialOr(toggle, "material", Material.LIME_DYE, tp),
                    parseMaterialOr(toggle, "disabled-material", Material.GRAY_DYE, tp),
                    toggle.contains("name")
                            ? requireText(toggle.get("name"), tp + "name")
                            : "&fEnabled: <state>",
                    toggle.contains("lore")
                            ? stringList(toggle.get("lore"), "toggle.lore", tp)
                            : List.of("&7Click to turn this destination on or off."));

            StepperButton min = stepper(s, "min-radius", 11, editSize, Material.PAPER,
                    "&fMin radius: &b<value> blocks",
                    List.of("&7Left-click: &c-<step>", "&7Right-click: &a+<step>"), 100, 1, MAX_RADIUS, p);
            StepperButton max = stepper(s, "max-radius", 12, editSize, Material.PAPER,
                    "&fMax radius: &b<value> blocks",
                    List.of("&7Left-click: &c-<step>", "&7Right-click: &a+<step>"), 100, 1, MAX_RADIUS, p);
            StepperButton cd = stepper(s, "cooldown", 13, editSize, Material.CLOCK,
                    "&fCooldown: &b<value>s",
                    List.of("&7Left-click: &c-<step>s", "&7Right-click: &a+<step>s"), 30, 1, MAX_COOLDOWN_SECONDS, p);

            ConfigurationSection backSection = optionalSection(s, "back");
            if (backSection == null) {
                backSection = new YamlConfiguration();
            }
            String bp = p + "back.";
            BackButton back = new BackButton(
                    slot(backSection, "slot", 22, editSize, bp),
                    parseMaterialOr(backSection, "material", Material.ARROW, bp),
                    backSection.contains("name") ? requireText(backSection.get("name"), bp + "name") : "&aBack",
                    backSection.contains("lore")
                            ? stringList(backSection.get("lore"), "back.lore", bp)
                            : List.of("&7Back to the destination list."));

            Set<Integer> slots = new LinkedHashSet<>();
            for (int used : List.of(toggleButton.slot(), min.slot(), max.slot(), cd.slot(), back.slot())) {
                if (!slots.add(used)) {
                    throw new IllegalArgumentException(p + "admin-menu buttons must use different slots, slot "
                            + used + " is repeated");
                }
            }
            return new AdminConfig(title, size, filler, editTitle, editSize, editFiller,
                    toggleButton, min, max, cd, back);
        }

        private static StepperButton stepper(ConfigurationSection s, String key, int defaultSlot, int editSize,
                Material defaultMaterial, String defaultName, List<String> defaultLore, int defaultStep,
                int minStep, int maxStep, String p) {
            ConfigurationSection section = optionalSection(s, key);
            if (section == null) {
                section = new YamlConfiguration();
            }
            String sp = p + key + ".";
            return new StepperButton(
                    slot(section, "slot", defaultSlot, editSize, sp),
                    parseMaterialOr(section, "material", defaultMaterial, sp),
                    section.contains("name") ? requireText(section.get("name"), sp + "name") : defaultName,
                    section.contains("lore") ? stringList(section.get("lore"), key + ".lore", sp) : defaultLore,
                    intValue(section, "step", defaultStep, minStep, maxStep, sp));
        }
    }

    /** Edit-menu on/off button. */
    public record ToggleButton(int slot, Material material, Material disabledMaterial, String name, List<String> lore) {
        public ToggleButton {
            Objects.requireNonNull(material, "material");
            Objects.requireNonNull(disabledMaterial, "disabledMaterial");
            Objects.requireNonNull(name, "name");
            lore = lore == null ? List.of() : List.copyOf(lore);
        }
    }

    /** Edit-menu left/right click button that steps a number. */
    public record StepperButton(int slot, Material material, String name, List<String> lore, int step) {
        public StepperButton {
            Objects.requireNonNull(material, "material");
            Objects.requireNonNull(name, "name");
            lore = lore == null ? List.of() : List.copyOf(lore);
            if (step < 1) {
                throw new IllegalArgumentException("features/rtp.yml: stepper step must be at least 1");
            }
        }
    }

    /** Edit-menu button returning to the destination list. */
    public record BackButton(int slot, Material material, String name, List<String> lore) {
        public BackButton {
            Objects.requireNonNull(material, "material");
            Objects.requireNonNull(name, "name");
            lore = lore == null ? List.of() : List.copyOf(lore);
        }
    }

    // ---- destinations ------------------------------------------------------

    private static Map<String, Destination> parseDestinations(
            ConfigurationSection section, Settings settings, MenuConfig menu, AdminConfig admin) {
        if (section == null || section.getKeys(false).isEmpty()) {
            throw new IllegalArgumentException("features/rtp.yml: destinations must define at least one destination");
        }
        Map<String, Destination> out = new LinkedHashMap<>();
        Map<Integer, String> slotOwners = new LinkedHashMap<>();
        List<String> missingSlot = new ArrayList<>();
        for (String rawId : section.getKeys(false)) {
            String id = rawId.trim().toLowerCase(Locale.ROOT);
            if (!DESTINATION_ID.matcher(id).matches()) {
                throw new IllegalArgumentException("features/rtp.yml: destination id '" + rawId
                        + "' must use lowercase letters, digits, '_' or '-' and start with a letter");
            }
            if (out.containsKey(id)) {
                throw new IllegalArgumentException("features/rtp.yml: destination id '" + id + "' is duplicated");
            }
            ConfigurationSection d = optionalSection(section, rawId);
            if (d == null) {
                throw new IllegalArgumentException("features/rtp.yml: destinations." + rawId + " must be a section");
            }
            String p = "features/rtp.yml: destinations." + id + ".";
            String displayName = d.contains("display-name")
                    ? requireText(d.get("display-name"), p + "display-name")
                    : capitalize(id);
            if (!d.contains("world")) {
                throw new IllegalArgumentException(p + "world is required");
            }
            String world = requireText(d.get("world"), p + "world");
            boolean enabled = boolValue(d, "enabled", true, p);
            Integer slot = d.contains("slot") ? intValue(d, "slot", 0, 0, 53, p) : null;
            String permission = d.contains("permission") ? requireString(d.get("permission"), p + "permission") : "";
            permission = permission.trim();
            if (!permission.isEmpty() && !permission.contains(".")) {
                throw new IllegalArgumentException(p + "permission '" + permission
                        + "' must be a permission node such as sparklee.rtp.dest." + id);
            }
            int minRadius = d.contains("min-radius")
                    ? intValue(d, "min-radius", settings.defaultMinRadius(), 0, MAX_RADIUS, p)
                    : settings.defaultMinRadius();
            int maxRadius = d.contains("max-radius")
                    ? intValue(d, "max-radius", settings.defaultMaxRadius(), 1, MAX_RADIUS, p)
                    : settings.defaultMaxRadius();
            if (maxRadius < minRadius) {
                throw new IllegalArgumentException(p + "max-radius (" + maxRadius
                        + ") must be at least min-radius (" + minRadius + ")");
            }
            Double centerX = null;
            Double centerZ = null;
            if (d.contains("center-x") || d.contains("center-z")) {
                if (!(d.contains("center-x") && d.contains("center-z"))) {
                    throw new IllegalArgumentException(p + "set both center-x and center-z, or neither");
                }
                centerX = finiteDouble(d.get("center-x"), p + "center-x");
                centerZ = finiteDouble(d.get("center-z"), p + "center-z");
            }
            int cooldown = intValue(d, "cooldown-seconds", -1, -1, MAX_COOLDOWN_SECONDS, p);
            int warmup = intValue(d, "warmup-seconds", -1, -1, MAX_WARMUP_SECONDS, p);
            double cost = d.contains("cost") ? nonNegativeDouble(d.get("cost"), p + "cost") : 0d;
            RtpIcon icon = parseIcon(d, "icon",
                    new RtpIcon(Material.PAPER, "&b<destination>", List.of()), p);
            Destination destination = new Destination(id, displayName, world, enabled, slot == null ? -1 : slot,
                    permission, minRadius, maxRadius, centerX, centerZ, cooldown, warmup, cost, icon);
            out.put(id, destination);
            if (slot == null) {
                missingSlot.add(id);
            } else {
                validateDestinationSlot(id, slot, menu.size(), admin.size());
                String previous = slotOwners.put(slot, id);
                if (previous != null) {
                    throw new IllegalArgumentException("features/rtp.yml: slot " + slot
                            + " is used by both destination '" + previous + "' and '" + id + "'");
                }
            }
        }
        if (!missingSlot.isEmpty()) {
            int cursor = 10;
            for (String id : missingSlot) {
                while (cursor < Math.min(menu.size(), admin.size()) && slotOwners.containsKey(cursor)) {
                    cursor++;
                }
                if (cursor >= Math.min(menu.size(), admin.size())) {
                    throw new IllegalArgumentException("features/rtp.yml: no free menu slot left for destination '"
                            + id + "'; set 'slot' explicitly or use a larger menu");
                }
                validateDestinationSlot(id, cursor, menu.size(), admin.size());
                slotOwners.put(cursor, id);
                Destination old = out.get(id);
                out.put(id, new Destination(old.id(), old.displayName(), old.world(), old.enabled(), cursor,
                        old.permission(), old.minRadius(), old.maxRadius(), old.centerX(), old.centerZ(),
                        old.cooldownSeconds(), old.warmupSeconds(), old.cost(), old.icon()));
                cursor++;
            }
        }
        return out;
    }

    private static void validateDestinationSlot(String id, int slot, int menuSize, int adminSize) {
        if (slot >= menuSize) {
            throw new IllegalArgumentException("features/rtp.yml: destination '" + id + "' slot " + slot
                    + " must be inside the main menu (0-" + (menuSize - 1) + ")");
        }
        if (slot >= adminSize) {
            throw new IllegalArgumentException("features/rtp.yml: destination '" + id + "' slot " + slot
                    + " must be inside the admin-menu (" + (adminSize - 1) + " max)");
        }
    }

    // ---- parsing helpers ---------------------------------------------------

    private static RtpIcon defaultFiller() {
        return new RtpIcon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
    }

    static RtpIcon parseIcon(ConfigurationSection parent, String path, RtpIcon fallback, String wherePrefix) {
        if (!parent.contains(path)) {
            return fallback;
        }
        ConfigurationSection s = optionalSection(parent, path);
        if (s == null) {
            throw new IllegalArgumentException(wherePrefix + path + " must be a section");
        }
        String p = wherePrefix + path + ".";
        Material material = parseMaterialOr(s, "material", fallback.material(), p);
        String name = s.contains("name") ? requireString(s.get("name"), p + "name") : fallback.name();
        List<String> lore = s.contains("lore") ? stringList(s.get("lore"), "lore", p) : fallback.lore();
        return new RtpIcon(material, name, lore);
    }

    private static Material parseMaterialOr(ConfigurationSection s, String key, Material fallback, String p) {
        if (!s.contains(key)) {
            return fallback;
        }
        return parseMaterial(s.get(key), p + key);
    }

    static Material parseMaterial(Object raw, String where) {
        if (!(raw instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException(where + " must be a material name such as STONE");
        }
        Material material = Material.matchMaterial(text.trim());
        if (material == null) {
            throw new IllegalArgumentException(where + " '" + text + "' is not a known material");
        }
        return material;
    }

    private static Set<Material> materials(Object raw, String key, String p, List<String> defaults) {
        List<?> list = raw == null ? defaults : requireList(raw, key, p);
        Set<Material> out = new LinkedHashSet<>();
        for (Object item : list) {
            out.add(parseMaterial(item, p + key + " entries"));
        }
        return out;
    }

    private static Set<String> biomes(Object raw, String key, String p, List<String> defaults) {
        List<?> list = raw == null ? defaults : requireList(raw, key, p);
        Set<String> out = new LinkedHashSet<>();
        for (Object item : list) {
            if (!(item instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException(p + key + " entries must be biome ids such as ocean");
            }
            String normalized = normalizeBiome(text);
            if (!BIOME_ID.matcher(normalized).matches()) {
                throw new IllegalArgumentException(p + key + " '" + text + "' is not a valid biome id");
            }
            out.add(normalized);
        }
        return out;
    }

    static String normalizeBiome(String raw) {
        String text = raw.trim().toLowerCase(Locale.ROOT);
        return text.contains(":") ? text : "minecraft:" + text;
    }

    private static List<String> lowerStringList(Object raw, String key, String p, boolean allowEmptyEntries) {
        if (raw == null) {
            return List.of();
        }
        List<?> list = requireList(raw, key, p);
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String text) || (!allowEmptyEntries && text.isBlank())) {
                throw new IllegalArgumentException(p + key + " entries must be text");
            }
            out.add(text.trim().toLowerCase(Locale.ROOT));
        }
        return List.copyOf(out);
    }

    private static List<String> stringList(Object raw, String key, String p) {
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(p + key + " must be a list of text lines");
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item == null) {
                throw new IllegalArgumentException(p + key + " entries must not be null");
            }
            out.add(String.valueOf(item));
        }
        return List.copyOf(out);
    }

    private static List<?> requireList(Object raw, String key, String p) {
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(p + key + " must be a list");
        }
        return list;
    }

    private static ConfigurationSection optionalSection(ConfigurationSection parent, String path) {
        if (parent == null || !parent.contains(path)) {
            return null;
        }
        Object raw = parent.get(path);
        if (raw instanceof ConfigurationSection section) {
            return section;
        }
        throw new IllegalArgumentException("features/rtp.yml: " + path + " must be a section");
    }

    private static boolean boolValue(ConfigurationSection s, String key, boolean fallback, String p) {
        if (!s.contains(key)) {
            return fallback;
        }
        Object raw = s.get(key);
        if (!(raw instanceof Boolean value)) {
            throw new IllegalArgumentException(p + key + " must be true or false");
        }
        return value;
    }

    private static int intValue(ConfigurationSection s, String key, int fallback, int min, int max, String p) {
        if (!s.contains(key)) {
            return fallback;
        }
        Object raw = s.get(key);
        int value;
        if (raw instanceof Number number) {
            double d = number.doubleValue();
            if (!Double.isFinite(d) || d != Math.rint(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(p + key + " must be a whole number");
            }
            value = (int) d;
        } else {
            throw new IllegalArgumentException(p + key + " must be a whole number");
        }
        if (value < min || value > max) {
            throw new IllegalArgumentException(p + key + " must be between " + min + " and " + max + ", got " + value);
        }
        return value;
    }

    private static int slot(ConfigurationSection s, String key, int fallback, int menuSize, String p) {
        int value = s.contains(key)
                ? intValue(s, key, fallback, 0, menuSize - 1, p)
                : fallback;
        if (value < 0 || value >= menuSize) {
            throw new IllegalArgumentException(p + "slot " + value + " must be inside the menu (0-"
                    + (menuSize - 1) + ")");
        }
        return value;
    }

    private static double doubleValue(ConfigurationSection s, String key, double fallback,
            double min, double max, String p) {
        if (!s.contains(key)) {
            return fallback;
        }
        double value = finiteDouble(s.get(key), p + key);
        if (value < min || value > max) {
            throw new IllegalArgumentException(p + key + " must be between " + min + " and " + max + ", got " + value);
        }
        return value;
    }

    private static double finiteDouble(Object raw, String where) {
        if (!(raw instanceof Number number)) {
            throw new IllegalArgumentException(where + " must be a number");
        }
        double value = number.doubleValue();
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(where + " must be a finite number");
        }
        return value;
    }

    private static double nonNegativeDouble(Object raw, String where) {
        double value = finiteDouble(raw, where);
        if (value < 0d) {
            throw new IllegalArgumentException(where + " must be 0 or more");
        }
        return value;
    }

    private static String requireString(Object raw, String where) {
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException(where + " must be text");
        }
        return text;
    }

    private static String requireText(Object raw, String where) {
        String text = requireString(raw, where);
        if (text.isBlank()) {
            throw new IllegalArgumentException(where + " must not be blank");
        }
        return text;
    }

    private static String capitalize(String id) {
        return id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }

    public static boolean isValidMenuSize(int size) {
        return size == 27 || size == 36 || size == 45 || size == 54;
    }
}
