package dev.sparklee.core.module.modules.shop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Settings from {@code features/shop.yml}. Missing keys use defaults; missing
 * top-level sections are appended with commented defaults on load. Invalid
 * values throw {@link IllegalArgumentException} before anything is written.
 */
public record ShopConfig(
        String defaultShop,
        String shopsFolder,
        MainMenuConfig mainMenu,
        int shopMenuSize,
        List<String> disabledWorlds,
        List<String> disabledGamemodes,
        SoundsConfig sounds,
        SellConfig sell,
        WorthConfig worth,
        AmountMenuConfig amountMenu,
        LogConfig transactionLog,
        boolean confirmPurchases,
        boolean confirmSales,
        NumberFormatConfig numberFormat) {

    private static final Pattern TOP_KEY = Pattern.compile("(?m)^['\"]?([A-Za-z0-9_-]+)['\"]?[ ]*:");
    private static final String HEADER = "# SparkleeCore shop settings. Missing sections are appended with defaults.\n";

    public static final String DEFAULT_TEMPLATE = """
            enabled: true
            # Shop opened by /shop with no arguments (must exist in shops/).
            default-shop: blocks
            # Folder under plugins/SparkleeCore/ holding shop YAML files.
            shops-folder: shops
            # Worlds and gamemodes where buying/selling is blocked (sparklee.shop.bypass ignores).
            disabled-worlds: []
            disabled-gamemodes: []
            # Require the confirm button in the amount selector (false executes on preset click).
            confirmations:
              purchases: true
              sales: true
            sounds:
              # Sound enum names, e.g. ENTITY_EXPERIENCE_ORB_PICKUP; unknown/absent is silent.
              buy: ENTITY_EXPERIENCE_ORB_PICKUP
              sell: ENTITY_PLAYER_LEVELUP
              error: BLOCK_NOTE_BLOCK_BASS
            main-menu:
              title: "&6Shop"
              size: 54
              layout:
                - "FFFFFFFFF"
                - "FIIIIIIIF"
                - "FIIIIIIIF"
                - "FIIIIIIIF"
                - "FIIIIIIIF"
                - "FFPBFNFFC"
              filler: { material: GRAY_STAINED_GLASS_PANE, name: " " }
              previous-page: { material: ARROW, name: "&aPrevious page" }
              next-page: { material: ARROW, name: "&aNext page" }
              back: { material: BARRIER, name: "&cBack" }
              close: { material: BARRIER, name: "&cClose" }
            shop-menu:
              # Default size for shop files that do not set their own size.
              size: 54
            amount-menu:
              title: "&6Choose amount"
              size: 27
              display-slot: 13
              confirm-slot: 11
              cancel-slot: 15
              confirm-icon: { material: LIME_DYE, name: "&aConfirm" }
              cancel-icon: { material: RED_DYE, name: "&cCancel" }
              plus-icon: { material: LIGHT_BLUE_STAINED_GLASS_PANE, name: "&b+" }
              minus-icon: { material: ORANGE_STAINED_GLASS_PANE, name: "&6-" }
              preset-icon: { material: PAPER, name: "&e<amount> bundles" }
              # Preset multiplier buttons: slot -> bundles (1, 8, 16, 32, 64).
              presets:
                0: 1
                1: 8
                2: 16
                3: 32
                4: 64
              # Plus/minus buttons add or remove one bundle.
              plus-slot: 26
              minus-slot: 18
              filler: { material: BLACK_STAINED_GLASS_PANE, name: " " }
            sell:
              enabled: true
              title: "&6Sell items"
              rows: 5
              # Slot range of the sell GUI storage area (must be in the top rows).
              confirm-slot: 44
              confirm-icon: { material: LIME_DYE, name: "&aConfirm sale" }
              cancel-icon: { material: RED_DYE, name: "&cCancel" }
              filler: { material: GRAY_STAINED_GLASS_PANE, name: " " }
              # If true, closing the sell GUI confirms and sells what fits; false returns items.
              auto-sell-on-close: false
            worth:
              title: "&6Worth &7- &e<total>"
              size: 54
              filler: { material: BLACK_STAINED_GLASS_PANE, name: " " }
            transaction-log:
              enabled: true
              path: logs/shop-transactions.log
              format: "{time} {type} {player} {item} x{amount} {total} {balance}"
            number-format:
              decimals: 2
              abbreviations: true
            """;

    private static final Map<String, String> SECTION_DEFAULTS = new LinkedHashMap<>();

    static {
        // Extracted per top-level section so old configs can receive appended defaults.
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
            Object value = yml.get(key);
            if (value instanceof ConfigurationSection section) {
                StringBuilder block = new StringBuilder();
                block.append(String.join("\n", section.getValues(false).isEmpty()
                        ? List.of() : List.of()));
                // Dump this key alone using Bukkit's YAML writer.
                YamlConfiguration single = new YamlConfiguration();
                single.set(key, section);
                block.setLength(0);
                block.append(single.saveToString());
                SECTION_DEFAULTS.put(key, block.toString());
            } else if (value instanceof List<?> list) {
                YamlConfiguration single = new YamlConfiguration();
                single.set(key, list);
                StringBuilder block = new StringBuilder(single.saveToString());
                SECTION_DEFAULTS.put(key, block.toString());
            } else {
                YamlConfiguration single = new YamlConfiguration();
                single.set(key, value);
                SECTION_DEFAULTS.put(key, single.saveToString());
            }
        }
    }

    public ShopConfig {
        defaultShop = defaultShop == null ? "" : defaultShop.trim().toLowerCase(Locale.ROOT);
        shopsFolder = shopsFolder == null || shopsFolder.isBlank() ? "shops" : shopsFolder.trim();
        if (shopsFolder.contains("..") || shopsFolder.startsWith("/") || shopsFolder.startsWith("\\")) {
            throw new IllegalArgumentException("features/shop.yml: shops-folder must stay inside the plugin folder");
        }
        Objects.requireNonNull(mainMenu, "mainMenu");
        if (!isValidMenuSize(shopMenuSize)) {
            throw new IllegalArgumentException("features/shop.yml: shop-menu.size must be 27, 36, 45 or 54");
        }
        disabledWorlds = disabledWorlds == null ? List.of() : List.copyOf(disabledWorlds);
        disabledGamemodes = disabledGamemodes == null ? List.of() : List.copyOf(disabledGamemodes);
        Objects.requireNonNull(sounds, "sounds");
        Objects.requireNonNull(sell, "sell");
        Objects.requireNonNull(worth, "worth");
        Objects.requireNonNull(amountMenu, "amountMenu");
        Objects.requireNonNull(transactionLog, "transactionLog");
        Objects.requireNonNull(numberFormat, "numberFormat");
    }

    public static ShopConfig defaults() {
        return loadFromYaml(new YamlConfiguration());
    }

    public static boolean isValidMenuSize(int size) {
        return size == 27 || size == 36 || size == 45 || size == 54;
    }

    /**
     * Reads config appending missing top-level default sections. Invalid YAML
     * or values throw without modifying the file.
     */
    public static ShopConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source;
        if (!exists) {
            Path parent = configFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            source = HEADER + DEFAULT_TEMPLATE;
            Files.writeString(configFile, source, StandardCharsets.UTF_8);
        } else {
            source = Files.readString(configFile, StandardCharsets.UTF_8);
            if (source.isBlank()) {
                source = HEADER + DEFAULT_TEMPLATE;
                Files.writeString(configFile, source, StandardCharsets.UTF_8);
            }
        }
        YamlConfiguration yaml = new YamlConfiguration();
        if (!source.isBlank()) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException("features/shop.yml is not valid YAML: " + ex.getMessage(), ex);
            }
        }
        ShopConfig config = loadFromYaml(yaml);

        java.util.Set<String> rawKeys = new java.util.HashSet<>();
        var matcher = TOP_KEY.matcher(source);
        while (matcher.find()) {
            rawKeys.add(matcher.group(1));
        }
        StringBuilder append = new StringBuilder();
        for (Map.Entry<String, String> entry : SECTION_DEFAULTS.entrySet()) {
            if (!rawKeys.contains(entry.getKey())) {
                append.append("# ").append(entry.getKey()).append(" defaults:\n").append(entry.getValue()).append('\n');
            }
        }
        if (!append.isEmpty()) {
            String prefix = exists && !source.isEmpty() && !source.endsWith("\n") ? "\n" : "";
            if (!exists || source.isEmpty()) {
                prefix = "";
            }
            Files.writeString(configFile, prefix + append, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return config;
    }

    static ShopConfig loadFromYaml(ConfigurationSection yaml) {
        String defaultShop = yaml.contains("default-shop") ? requireText(yaml.get("default-shop"), "default-shop") : "blocks";
        String folder = yaml.contains("shops-folder") ? requireText(yaml.get("shops-folder"), "shops-folder") : "shops";
        MainMenuConfig main = MainMenuConfig.parse(section(yaml, "main-menu"));
        int shopSize = yaml.contains("shop-menu.size") ? requireInt(yaml.get("shop-menu.size"), "shop-menu.size") : 54;
        List<String> worlds = stringList(yaml.get("disabled-worlds"), "disabled-worlds");
        List<String> modes = stringList(yaml.get("disabled-gamemodes"), "disabled-gamemodes");
        for (String mode : modes) {
            try {
                GameMode.valueOf(mode.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("features/shop.yml: disabled-gamemodes has unknown gamemode '" + mode + "'");
            }
        }
        SoundsConfig sounds = SoundsConfig.parse(section(yaml, "sounds"));
        SellConfig sell = SellConfig.parse(section(yaml, "sell"));
        WorthConfig worth = WorthConfig.parse(section(yaml, "worth"));
        AmountMenuConfig amount = AmountMenuConfig.parse(section(yaml, "amount-menu"));
        LogConfig log = LogConfig.parse(section(yaml, "transaction-log"));
        boolean confirmBuy = yaml.contains("confirmations.purchases")
                ? requireBool(yaml.get("confirmations.purchases"), "confirmations.purchases") : true;
        boolean confirmSell = yaml.contains("confirmations.sales")
                ? requireBool(yaml.get("confirmations.sales"), "confirmations.sales") : true;
        NumberFormatConfig number = NumberFormatConfig.parse(section(yaml, "number-format"));
        return new ShopConfig(defaultShop, folder, main, shopSize, worlds, modes, sounds, sell, worth, amount,
                log, confirmBuy, confirmSell, number);
    }

    // ---- sections ----------------------------------------------------------

    public record MainMenuConfig(String title, int size, MenuLayout layout,
            ShopIcon filler, ShopIcon previousPage, ShopIcon nextPage, ShopIcon back, ShopIcon close) {

        public MainMenuConfig {
            title = requireNonBlank(title, "main-menu.title");
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException("features/shop.yml: main-menu.size must be 27, 36, 45 or 54");
            }
            layout = layout == null ? MenuLayout.defaultShop(size) : layout;
            if (layout.size() != size) {
                throw new IllegalArgumentException("features/shop.yml: main-menu.layout size must match main-menu.size");
            }
            Objects.requireNonNull(filler, "filler");
            Objects.requireNonNull(previousPage, "previousPage");
            Objects.requireNonNull(nextPage, "nextPage");
            Objects.requireNonNull(back, "back");
            Objects.requireNonNull(close, "close");
        }

        static MainMenuConfig parse(ConfigurationSection s) {
            String title = s.contains("title") ? requireText(s.get("title"), "main-menu.title") : "&6Shop";
            int size = s.contains("size") ? requireInt(s.get("size"), "main-menu.size") : 54;
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException("features/shop.yml: main-menu.size must be 27, 36, 45 or 54");
            }
            MenuLayout layout = s.contains("layout")
                    ? MenuLayout.parse(s.get("layout"), size, "features/shop.yml: main-menu.layout")
                    : MenuLayout.defaultShop(size);
            return new MainMenuConfig(title, size, layout,
                    icon(s, "filler", Material.GRAY_STAINED_GLASS_PANE, "main-menu.filler"),
                    icon(s, "previous-page", Material.ARROW, "main-menu.previous-page"),
                    icon(s, "next-page", Material.ARROW, "main-menu.next-page"),
                    icon(s, "back", Material.BARRIER, "main-menu.back"),
                    icon(s, "close", Material.BARRIER, "main-menu.close"));
        }
    }

    public record SoundsConfig(String buy, String sell, String error) {
        static SoundsConfig parse(ConfigurationSection s) {
            return new SoundsConfig(sound(s, "buy"), sound(s, "sell"), sound(s, "error"));
        }

        private static String sound(ConfigurationSection s, String key) {
            if (!s.contains(key)) {
                return null;
            }
            Object value = s.get(key);
            if (value == null) {
                return null;
            }
            if (!(value instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException("features/shop.yml: sounds." + key + " must be a sound enum name");
            }
            // Resolution is deferred until a live server plays it; unknown names are silent.
            return text.trim().toUpperCase(Locale.ROOT);
        }
    }

    public record SellConfig(boolean enabled, String title, int rows, int confirmSlot,
            ShopIcon confirmIcon, ShopIcon cancelIcon, ShopIcon filler, boolean autoSellOnClose) {
        public SellConfig {
            title = requireNonBlank(title, "sell.title");
            if (rows < 3 || rows > 6) {
                throw new IllegalArgumentException("features/shop.yml: sell.rows must be between 3 and 6");
            }
            int size = rows * 9;
            if (confirmSlot < 0 || confirmSlot >= size) {
                throw new IllegalArgumentException("features/shop.yml: sell.confirm-slot must be inside the sell menu");
            }
            Objects.requireNonNull(confirmIcon, "confirmIcon");
            Objects.requireNonNull(cancelIcon, "cancelIcon");
            Objects.requireNonNull(filler, "filler");
        }

        public int size() {
            return rows * 9;
        }

        /** Storage area: top rows except the bottom row and confirm slot. */
        public int storageSlotCount() {
            return (rows - 1) * 9;
        }

        public boolean isStorageSlot(int slot) {
            return slot >= 0 && slot < storageSlotCount();
        }

        static SellConfig parse(ConfigurationSection s) {
            boolean enabled = !s.contains("enabled") || requireBool(s.get("enabled"), "sell.enabled");
            String title = s.contains("title") ? requireText(s.get("title"), "sell.title") : "&6Sell items";
            int rows = s.contains("rows") ? requireInt(s.get("rows"), "sell.rows") : 5;
            int confirm = s.contains("confirm-slot") ? requireInt(s.get("confirm-slot"), "sell.confirm-slot") : (rows - 1) * 9 + 8;
            return new SellConfig(enabled, title, rows, confirm,
                    icon(s, "confirm-icon", Material.LIME_DYE, "sell.confirm-icon"),
                    icon(s, "cancel-icon", Material.RED_DYE, "sell.cancel-icon"),
                    icon(s, "filler", Material.GRAY_STAINED_GLASS_PANE, "sell.filler"),
                    s.contains("auto-sell-on-close") && requireBool(s.get("auto-sell-on-close"), "sell.auto-sell-on-close"));
        }
    }

    public record WorthConfig(String title, int size, MenuLayout layout, ShopIcon filler) {
        public WorthConfig {
            title = requireNonBlank(title, "worth.title");
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException("features/shop.yml: worth.size must be 27, 36, 45 or 54");
            }
            layout = layout == null ? MenuLayout.defaultShop(size) : layout;
            if (layout.size() != size) {
                throw new IllegalArgumentException("features/shop.yml: worth.layout size must match worth.size");
            }
            Objects.requireNonNull(filler, "filler");
        }

        static WorthConfig parse(ConfigurationSection s) {
            String title = s.contains("title") ? requireText(s.get("title"), "worth.title") : "&6Worth";
            int size = s.contains("size") ? requireInt(s.get("size"), "worth.size") : 54;
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException("features/shop.yml: worth.size must be 27, 36, 45 or 54");
            }
            MenuLayout layout = s.contains("layout")
                    ? MenuLayout.parse(s.get("layout"), size, "features/shop.yml: worth.layout")
                    : MenuLayout.defaultShop(size);
            return new WorthConfig(title, size, layout,
                    icon(s, "filler", Material.BLACK_STAINED_GLASS_PANE, "worth.filler"));
        }
    }

    public record AmountMenuConfig(String title, int size, int displaySlot, int confirmSlot, int cancelSlot,
            ShopIcon confirmIcon, ShopIcon cancelIcon, ShopIcon plusIcon, ShopIcon minusIcon, ShopIcon presetIcon,
            Map<Integer, Integer> presets, int plusSlot, int minusSlot, ShopIcon filler) {
        public AmountMenuConfig {
            title = requireNonBlank(title, "amount-menu.title");
            if (!isValidMenuSize(size)) {
                throw new IllegalArgumentException("features/shop.yml: amount-menu.size must be 27, 36, 45 or 54");
            }
            if (displaySlot < 0 || displaySlot >= size || confirmSlot < 0 || confirmSlot >= size
                    || cancelSlot < 0 || cancelSlot >= size || plusSlot < 0 || plusSlot >= size
                    || minusSlot < 0 || minusSlot >= size) {
                throw new IllegalArgumentException("features/shop.yml: amount-menu slots must be inside the menu");
            }
            if (displaySlot == confirmSlot || displaySlot == cancelSlot || displaySlot == plusSlot
                    || displaySlot == minusSlot || confirmSlot == cancelSlot) {
                throw new IllegalArgumentException("features/shop.yml: amount-menu button slots must be distinct");
            }
            Objects.requireNonNull(confirmIcon, "confirmIcon");
            Objects.requireNonNull(cancelIcon, "cancelIcon");
            Objects.requireNonNull(plusIcon, "plusIcon");
            Objects.requireNonNull(minusIcon, "minusIcon");
            Objects.requireNonNull(presetIcon, "presetIcon");
            Objects.requireNonNull(filler, "filler");
            presets = presets == null ? Map.of() : Map.copyOf(presets);
            for (Map.Entry<Integer, Integer> entry : presets.entrySet()) {
                if (entry.getKey() < 0 || entry.getKey() >= size) {
                    throw new IllegalArgumentException("features/shop.yml: amount-menu preset slot out of range: " + entry.getKey());
                }
                if (entry.getValue() == null || entry.getValue() < 1) {
                    throw new IllegalArgumentException("features/shop.yml: amount-menu preset amount must be at least 1");
                }
            }
        }

        static AmountMenuConfig parse(ConfigurationSection s) {
            String title = s.contains("title") ? requireText(s.get("title"), "amount-menu.title") : "&6Choose amount";
            int size = s.contains("size") ? requireInt(s.get("size"), "amount-menu.size") : 27;
            int display = s.contains("display-slot") ? requireInt(s.get("display-slot"), "amount-menu.display-slot") : 13;
            int confirm = s.contains("confirm-slot") ? requireInt(s.get("confirm-slot"), "amount-menu.confirm-slot") : 11;
            int cancel = s.contains("cancel-slot") ? requireInt(s.get("cancel-slot"), "amount-menu.cancel-slot") : 15;
            int plus = s.contains("plus-slot") ? requireInt(s.get("plus-slot"), "amount-menu.plus-slot") : 26;
            int minus = s.contains("minus-slot") ? requireInt(s.get("minus-slot"), "amount-menu.minus-slot") : 18;
            Map<Integer, Integer> presets = new LinkedHashMap<>();
            ConfigurationSection presetSection = s.getConfigurationSection("presets");
            if (presetSection != null) {
                for (String slotKey : presetSection.getKeys(false)) {
                    int slot;
                    try {
                        slot = Integer.parseInt(slotKey.trim());
                    } catch (NumberFormatException ex) {
                        throw new IllegalArgumentException("features/shop.yml: amount-menu.presets key '" + slotKey + "' must be a slot number");
                    }
                    int amount = requireInt(presetSection.get(slotKey), "amount-menu.presets." + slotKey);
                    presets.put(slot, amount);
                }
            } else if (!s.isConfigurationSection("presets") && s.contains("presets")) {
                throw new IllegalArgumentException("features/shop.yml: amount-menu.presets must be a section of slot: amount");
            }
            if (presets.isEmpty()) {
                presets.put(0, 1);
                presets.put(1, 8);
                presets.put(2, 16);
                presets.put(3, 32);
                presets.put(4, 64);
            }
            return new AmountMenuConfig(title, size, display, confirm, cancel,
                    icon(s, "confirm-icon", Material.LIME_DYE, "amount-menu.confirm-icon"),
                    icon(s, "cancel-icon", Material.RED_DYE, "amount-menu.cancel-icon"),
                    icon(s, "plus-icon", Material.LIGHT_BLUE_STAINED_GLASS_PANE, "amount-menu.plus-icon"),
                    icon(s, "minus-icon", Material.ORANGE_STAINED_GLASS_PANE, "amount-menu.minus-icon"),
                    icon(s, "preset-icon", Material.PAPER, "amount-menu.preset-icon"),
                    presets, plus, minus,
                    icon(s, "filler", Material.BLACK_STAINED_GLASS_PANE, "amount-menu.filler"));
        }
    }

    public record LogConfig(boolean enabled, String path, String format) {
        public LogConfig {
            path = path == null || path.isBlank() ? "logs/shop-transactions.log" : path.trim();
            if (path.contains("..") || path.startsWith("/") || path.startsWith("\\")) {
                throw new IllegalArgumentException("features/shop.yml: transaction-log.path must stay inside the plugin folder");
            }
            format = format == null || format.isBlank() ? "{time} {type} {player} {item} x{amount} {total} {balance}" : format;
        }

        static LogConfig parse(ConfigurationSection s) {
            boolean enabled = !s.contains("enabled") || requireBool(s.get("enabled"), "transaction-log.enabled");
            String path = s.contains("path") ? requireText(s.get("path"), "transaction-log.path") : "logs/shop-transactions.log";
            String format = s.contains("format") ? requireText(s.get("format"), "transaction-log.format")
                    : "{time} {type} {player} {item} x{amount} {total} {balance}";
            return new LogConfig(enabled, path, format);
        }
    }

    public record NumberFormatConfig(int decimals, boolean abbreviations) {
        public NumberFormatConfig {
            if (decimals < 0 || decimals > 6) {
                throw new IllegalArgumentException("features/shop.yml: number-format.decimals must be between 0 and 6");
            }
        }

        static NumberFormatConfig parse(ConfigurationSection s) {
            int decimals = s.contains("decimals") ? requireInt(s.get("decimals"), "number-format.decimals") : 2;
            boolean abbrev = !s.contains("abbreviations") || requireBool(s.get("abbreviations"), "number-format.abbreviations");
            return new NumberFormatConfig(decimals, abbrev);
        }
    }

    // ---- shared parsing helpers -------------------------------------------

    static ConfigurationSection section(ConfigurationSection parent, String key) {
        Object value = parent.get(key);
        if (value == null) {
            return new YamlConfiguration();
        }
        if (!(value instanceof ConfigurationSection section)) {
            throw new IllegalArgumentException("features/shop.yml: " + key + " must be a section");
        }
        return section;
    }

    static ShopIcon icon(ConfigurationSection parent, String key, Material fallback, String where) {
        if (!parent.contains(key)) {
            return ShopIcon.of(fallback);
        }
        Object raw = parent.get(key);
        if (raw instanceof String text) {
            Material material = requireMaterial(text, "features/shop.yml: " + where);
            return ShopIcon.of(material);
        }
        if (!(raw instanceof ConfigurationSection s)) {
            throw new IllegalArgumentException("features/shop.yml: " + where + " must be a material or section");
        }
        Material material = s.contains("material")
                ? requireMaterial(requireText(s.get("material"), where + ".material"), "features/shop.yml: " + where)
                : fallback;
        String name = s.contains("name") ? requireString(s.get("name"), where + ".name") : null;
        List<String> lore = stringList(s.get("lore"), where + ".lore");
        for (String keyName : s.getKeys(false)) {
            if (!keyName.equals("material") && !keyName.equals("name") && !keyName.equals("lore")) {
                throw new IllegalArgumentException("features/shop.yml: unknown key " + where + "." + keyName);
            }
        }
        return new ShopIcon(material, name, lore);
    }

    static Material requireMaterial(String raw, String where) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(where + " material must not be blank");
        }
        Material material = Material.matchMaterial(raw.trim(), false);
        if (material == null || material.isLegacy() || ShopIcon.isAir(material)) {
            throw new IllegalArgumentException(where + " '" + raw + "' is not a valid item material");
        }
        return material;
    }

    static String requireText(Object value, String where) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("features/shop.yml: " + where + " must not be blank");
        }
        return text;
    }

    static String requireString(Object value, String where) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("features/shop.yml: " + where + " must be text");
        }
        return text;
    }

    static String requireNonBlank(String value, String where) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("features/shop.yml: " + where + " must not be blank");
        }
        return value;
    }

    static int requireInt(Object value, String where) {
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException("features/shop.yml: " + where + " must be a whole number");
        }
        double d = number.doubleValue();
        if (d != Math.rint(d) || Double.isInfinite(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("features/shop.yml: " + where + " must be a whole number");
        }
        return (int) d;
    }

    static boolean requireBool(Object value, String where) {
        if (!(value instanceof Boolean bool)) {
            throw new IllegalArgumentException("features/shop.yml: " + where + " must be true or false");
        }
        return bool;
    }

    static List<String> stringList(Object raw, String where) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("features/shop.yml: " + where + " must be a list");
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object value : list) {
            if (!(value instanceof String s)) {
                throw new IllegalArgumentException("features/shop.yml: " + where + " entries must be text");
            }
            out.add(s.trim());
        }
        return List.copyOf(out);
    }

    /** All configured top-level defaults, exposed for tests. */
    static java.util.Set<String> defaultTopLevelKeys() {
        return java.util.Set.copyOf(SECTION_DEFAULTS.keySet());
    }
}
