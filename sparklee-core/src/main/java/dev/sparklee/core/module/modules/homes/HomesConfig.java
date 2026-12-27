package dev.sparklee.core.module.modules.homes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Settings from {@code features/homes.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code max-homes} and the {@code menu}
 * section for the {@code /homes} chest menu.
 *
 * <p>The core creates the file with just {@code enabled: true}. On first
 * enable the module appends its default keys with comments, so the owner can
 * see and edit them without losing the toggle comment. Old files that only
 * have {@code max-homes} get the commented {@code menu} defaults appended;
 * a partially written {@code menu} section keeps its own values and uses the
 * defaults for keys it leaves out.
 */
public record HomesConfig(int maxHomes, MenuConfig menu) {

    public static final String MAX_HOMES_KEY = "max-homes";
    public static final String MENU_KEY = "menu";
    public static final int DEFAULT_MAX_HOMES = 3;

    /** A top-level max-homes key on its own line, whether quoted or not. */
    private static final Pattern BLANK_KEY =
            Pattern.compile("(?m)^['\"]?max-homes['\"]?[ ]*:");

    /** A top-level menu key on its own line, whether quoted or not. */
    private static final Pattern MENU_LINE =
            Pattern.compile("(?m)^['\"]?menu['\"]?[ ]*:");

    private static final String MAX_HOMES_DEFAULTS =
            "# Maximum number of homes each player may save.\n"
            + MAX_HOMES_KEY + ": " + DEFAULT_MAX_HOMES + "\n";

    private static final String MENU_DEFAULTS = "# Player menu opened by /homes (4 rows x 9 columns, chest style).\n"
            + "# Materials use Bukkit material names. Colors in the title use MiniMessage or & codes.\n"
            + MENU_KEY + ":\n"
            + "  title: \"" + MenuConfig.DEFAULT_TITLE + "\"\n"
            + "  # Gray panes around the edge.\n"
            + "  filler: " + MenuConfig.DEFAULT_FILLER.name() + "\n"
            + "  # White banner (saves the current position as \"home\") and the dye under it.\n"
            + "  new-home: " + MenuConfig.DEFAULT_NEW_HOME.name() + "\n"
            + "  new-home-indicator: " + MenuConfig.DEFAULT_NEW_HOME_INDICATOR.name() + "\n"
            + "  # Blue bed + blue dye: the primary home (\"home\", else the first by name).\n"
            + "  primary-bed: " + MenuConfig.DEFAULT_PRIMARY_BED.name() + "\n"
            + "  primary-dye: " + MenuConfig.DEFAULT_PRIMARY_DYE.name() + "\n"
            + "  # Pale bed + gray dye: other saved homes and empty slots.\n"
            + "  bed: " + MenuConfig.DEFAULT_BED.name() + "\n"
            + "  other-dye: " + MenuConfig.DEFAULT_OTHER_DYE.name() + "\n"
            + "  # Page arrows in the bottom row when max-homes is above 5.\n"
            + "  previous-page: " + MenuConfig.DEFAULT_PREVIOUS_PAGE.name() + "\n"
            + "  next-page: " + MenuConfig.DEFAULT_NEXT_PAGE.name() + "\n";

    /**
     * Material and title settings for the {@code /homes} menu. Every material
     * is validated when the config loads, so a bad icon fails only this module
     * with a clear reason instead of breaking on the first menu open.
     */
    public record MenuConfig(
            String title,
            Material filler,
            Material newHome,
            Material newHomeIndicator,
            Material primaryBed,
            Material primaryDye,
            Material bed,
            Material otherDye,
            Material previousPage,
            Material nextPage) {

        public static final String DEFAULT_TITLE = "HOMES";
        public static final Material DEFAULT_FILLER = Material.GRAY_STAINED_GLASS_PANE;
        public static final Material DEFAULT_NEW_HOME = Material.WHITE_BANNER;
        public static final Material DEFAULT_NEW_HOME_INDICATOR = Material.BLUE_DYE;
        public static final Material DEFAULT_PRIMARY_BED = Material.BLUE_BED;
        public static final Material DEFAULT_PRIMARY_DYE = Material.BLUE_DYE;
        public static final Material DEFAULT_BED = Material.WHITE_BED;
        public static final Material DEFAULT_OTHER_DYE = Material.GRAY_DYE;
        public static final Material DEFAULT_PREVIOUS_PAGE = Material.ARROW;
        public static final Material DEFAULT_NEXT_PAGE = Material.ARROW;

        public MenuConfig {
            if (title == null || title.isBlank()) {
                throw new IllegalArgumentException("features/homes.yml: menu.title must not be blank");
            }
            Objects.requireNonNull(filler, "filler");
            Objects.requireNonNull(newHome, "newHome");
            Objects.requireNonNull(newHomeIndicator, "newHomeIndicator");
            Objects.requireNonNull(primaryBed, "primaryBed");
            Objects.requireNonNull(primaryDye, "primaryDye");
            Objects.requireNonNull(bed, "bed");
            Objects.requireNonNull(otherDye, "otherDye");
            Objects.requireNonNull(previousPage, "previousPage");
            Objects.requireNonNull(nextPage, "nextPage");
        }

        /** The mockup defaults: gray glass filler, white banner, blue primary, pale other beds. */
        public static MenuConfig defaults() {
            return new MenuConfig(
                    DEFAULT_TITLE, DEFAULT_FILLER, DEFAULT_NEW_HOME, DEFAULT_NEW_HOME_INDICATOR,
                    DEFAULT_PRIMARY_BED, DEFAULT_PRIMARY_DYE, DEFAULT_BED, DEFAULT_OTHER_DYE,
                    DEFAULT_PREVIOUS_PAGE, DEFAULT_NEXT_PAGE);
        }
    }

    public HomesConfig {
        if (maxHomes < 1) {
            throw new IllegalArgumentException("features/homes.yml: max-homes must be at least 1");
        }
        Objects.requireNonNull(menu, "menu");
    }

    /** Menu defaults and the given home limit. */
    public HomesConfig(int maxHomes) {
        this(maxHomes, MenuConfig.defaults());
    }

    /**
     * Reads {@code max-homes} and {@code menu}, appending the commented
     * defaults for keys that are absent. Nothing is written when the YAML or
     * a present value is invalid.
     *
     * @throws IllegalArgumentException when the YAML is invalid, max-homes is
     *         not a positive whole number, or a menu setting has a bad value
     */
    public static HomesConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(
                        "features/homes.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }

        // Bukkit drops keys whose value is empty (for example "max-homes:"),
        // so checking only yaml.get() would append a duplicate key. Look at
        // the raw text too: a blank value is present but invalid, not missing.
        boolean hasMax = yaml.getKeys(false).contains(MAX_HOMES_KEY);
        boolean hasMenu = yaml.getKeys(false).contains(MENU_KEY);
        boolean rawMax = BLANK_KEY.matcher(source).find();
        boolean rawMenuLine = MENU_LINE.matcher(source).find();
        if (!hasMax && rawMax) {
            throw new IllegalArgumentException(
                    "features/homes.yml: max-homes must be a positive whole number");
        }

        int maxHomes = DEFAULT_MAX_HOMES;
        if (hasMax) {
            Object value = yaml.get(MAX_HOMES_KEY);
            if (!(value instanceof Integer)) {
                throw new IllegalArgumentException(
                        "features/homes.yml: max-homes must be a positive whole number");
            }
            maxHomes = (Integer) value;
        }

        Object menuValue = yaml.get(MENU_KEY);
        MenuConfig menu;
        if (menuValue == null) {
            // Missing section, or a blank "menu:" line: use defaults.
            menu = MenuConfig.defaults();
        } else if (menuValue instanceof ConfigurationSection section) {
            menu = readMenu(section);
        } else {
            throw new IllegalArgumentException(
                    "features/homes.yml: menu must be a section holding the menu settings");
        }

        // Validate everything before writing anything, so a broken file is
        // never modified by a failed load.
        HomesConfig config = new HomesConfig(maxHomes, menu);

        StringBuilder append = new StringBuilder();
        if (!hasMax) {
            append.append(MAX_HOMES_DEFAULTS);
        }
        if (!hasMenu && !rawMenuLine) {
            if (!append.isEmpty()) {
                append.append('\n');
            }
            append.append(MENU_DEFAULTS);
        }
        if (!append.isEmpty()) {
            String prefix = exists ? "\n" : "";
            Files.writeString(configFile, prefix + append, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return config;
    }

    private static MenuConfig readMenu(ConfigurationSection section) {
        return new MenuConfig(
                readTitle(section),
                readMaterial(section, "filler", MenuConfig.DEFAULT_FILLER),
                readMaterial(section, "new-home", MenuConfig.DEFAULT_NEW_HOME),
                readMaterial(section, "new-home-indicator", MenuConfig.DEFAULT_NEW_HOME_INDICATOR),
                readMaterial(section, "primary-bed", MenuConfig.DEFAULT_PRIMARY_BED),
                readMaterial(section, "primary-dye", MenuConfig.DEFAULT_PRIMARY_DYE),
                readMaterial(section, "bed", MenuConfig.DEFAULT_BED),
                readMaterial(section, "other-dye", MenuConfig.DEFAULT_OTHER_DYE),
                readMaterial(section, "previous-page", MenuConfig.DEFAULT_PREVIOUS_PAGE),
                readMaterial(section, "next-page", MenuConfig.DEFAULT_NEXT_PAGE));
    }

    private static String readTitle(ConfigurationSection section) {
        if (!section.contains("title")) {
            return MenuConfig.DEFAULT_TITLE;
        }
        Object value = section.get("title");
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(
                    "features/homes.yml: menu.title must be non-blank text");
        }
        return text;
    }

    private static Material readMaterial(ConfigurationSection section, String key, Material fallback) {
        if (!section.contains(key)) {
            return fallback;
        }
        Object value = section.get(key);
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(
                    "features/homes.yml: menu." + key + " must be a material name");
        }
        Material material = Material.matchMaterial(text.trim(), false);
        // Air checks consult the server item registry, so enum-level checks
        // keep config validation headless. The module repeats the isItem()
        // check against the live server when it enables.
        if (material == null || material.isLegacy() || isAir(material)) {
            throw new IllegalArgumentException("features/homes.yml: menu." + key + " '" + text
                    + "' is not a valid item material");
        }
        return material;
    }

    private static boolean isAir(Material material) {
        return material.name().equals("AIR") || material.name().endsWith("_AIR");
    }
}
