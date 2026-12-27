package dev.sparklee.core.module.modules.auctionhouse;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Settings from {@code features/auctionhouse.yml}. The legacy v1 keys keep
 * their names and defaults; v2 adds per-currency rules, categories, blacklist,
 * GUI icons, webhooks, announcements, formatting and multi-server timings.
 * Missing keys get their commented default appended once, after the whole
 * file has validated so a broken config is never rewritten.
 */
public final class AuctionHouseConfig {

    public static final String MAX_PRICE_KEY = "max-price";
    public static final String MAX_LISTINGS_KEY = "max-listings-per-player";
    public static final String FEE_PERCENT_KEY = "listing-fee-percent";
    public static final String FEE_FLAT_KEY = "listing-fee-flat";
    public static final String DURATION_HOURS_KEY = "duration-hours";

    public static final double MAX_ALLOWED_PRICE = 1_000_000_000_000.0;
    public static final double DEFAULT_MAX_PRICE = 1_000_000_000.0;
    public static final int DEFAULT_MAX_LISTINGS = 10;
    public static final int MAX_ALLOWED_LISTINGS = 1_000;
    public static final double DEFAULT_FEE_PERCENT = 2.0;
    public static final double DEFAULT_FEE_FLAT = 0.0;
    public static final int DEFAULT_DURATION_HOURS = 48;
    public static final int MAX_ALLOWED_DURATION_HOURS = 8_760;
    public static final double DEFAULT_TAX_PERCENT = 0.0;

    private static final String PREFIX = "features/auctionhouse.yml: ";

    private static final Pattern BLANK_MAX_PRICE = Pattern.compile("(?m)^[ ]*['\"]?max-price['\"]?[ ]*:");
    private static final Pattern BLANK_MAX_LISTINGS = Pattern.compile("(?m)^[ ]*['\"]?max-listings-per-player['\"]?[ ]*:");
    private static final Pattern BLANK_FEE_PERCENT = Pattern.compile("(?m)^[ ]*['\"]?listing-fee-percent['\"]?[ ]*:");
    private static final Pattern BLANK_FEE_FLAT = Pattern.compile("(?m)^[ ]*['\"]?listing-fee-flat['\"]?[ ]*:");
    private static final Pattern BLANK_DURATION = Pattern.compile("(?m)^[ ]*['\"]?duration-hours['\"]?[ ]*:");

    private final double maxPrice;
    private final int maxListingsPerPlayer;
    private final double listingFeePercent;
    private final double listingFeeFlat;
    private final int durationHours;
    private final double taxPercent;
    private final int globalMaxListings;
    private final Map<String, Integer> listingLimits;
    private final String defaultCurrency;
    private final Map<String, CurrencySettings> currencies;
    private final boolean categoriesEnabled;
    private final Map<String, CategorySettings> categories;
    private final BlacklistSettings blacklist;
    private final WebhookSettings webhook;
    private final AnnouncementSettings announcements;
    private final Map<String, GuiIcon> guiIcons;
    private final FormattingSettings formatting;
    private final SyncSettings sync;

    /** Legacy v1 constructor: one shared 'money' currency, zero sale tax, no global limit. */
    public AuctionHouseConfig(
            double maxPrice,
            int maxListingsPerPlayer,
            double listingFeePercent,
            double listingFeeFlat,
            int durationHours) {
        this(maxPrice, maxListingsPerPlayer, listingFeePercent, listingFeeFlat, durationHours,
                DEFAULT_TAX_PERCENT, 0, Map.of(), "money",
                Map.of("money", new CurrencySettings("money", true, "shared", "Money", "", 2,
                        maxPrice, durationHours, listingFeePercent, listingFeeFlat, DEFAULT_TAX_PERCENT, 0.0)),
                true, defaultCategories(), BlacklistSettings.defaults(), WebhookSettings.defaults(),
                AnnouncementSettings.defaults(), defaultGuiIcons(), FormattingSettings.defaults(),
                SyncSettings.defaults());
    }

    public AuctionHouseConfig(
            double maxPrice,
            int maxListingsPerPlayer,
            double listingFeePercent,
            double listingFeeFlat,
            int durationHours,
            double taxPercent,
            int globalMaxListings,
            Map<String, Integer> listingLimits,
            String defaultCurrency,
            Map<String, CurrencySettings> currencies,
            boolean categoriesEnabled,
            Map<String, CategorySettings> categories,
            BlacklistSettings blacklist,
            WebhookSettings webhook,
            AnnouncementSettings announcements,
            Map<String, GuiIcon> guiIcons,
            FormattingSettings formatting,
            SyncSettings sync) {
        if (!isValidPriceLimit(maxPrice)) {
            throw new IllegalArgumentException(PREFIX + MAX_PRICE_KEY
                    + " must be a number greater than 0 and no greater than " + MAX_ALLOWED_PRICE);
        }
        if (maxListingsPerPlayer < 1 || maxListingsPerPlayer > MAX_ALLOWED_LISTINGS) {
            throw new IllegalArgumentException(PREFIX + MAX_LISTINGS_KEY
                    + " must be a whole number between 1 and " + MAX_ALLOWED_LISTINGS);
        }
        if (!Double.isFinite(listingFeePercent) || listingFeePercent < 0 || listingFeePercent > 100) {
            throw new IllegalArgumentException(PREFIX + FEE_PERCENT_KEY + " must be a number between 0 and 100");
        }
        if (!Double.isFinite(listingFeeFlat) || listingFeeFlat < 0 || listingFeeFlat > MAX_ALLOWED_PRICE) {
            throw new IllegalArgumentException(PREFIX + FEE_FLAT_KEY + " must be a number between 0 and " + MAX_ALLOWED_PRICE);
        }
        if (durationHours < 1 || durationHours > MAX_ALLOWED_DURATION_HOURS) {
            throw new IllegalArgumentException(PREFIX + DURATION_HOURS_KEY
                    + " must be a whole number of hours between 1 and " + MAX_ALLOWED_DURATION_HOURS);
        }
        if (!Double.isFinite(taxPercent) || taxPercent < 0 || taxPercent > 100) {
            throw new IllegalArgumentException(PREFIX + "tax-percent must be a number between 0 and 100");
        }
        if (globalMaxListings < 0 || globalMaxListings > 1_000_000) {
            throw new IllegalArgumentException(PREFIX + "global-max-listings must be a whole number of 0 or more");
        }
        this.maxPrice = maxPrice;
        this.maxListingsPerPlayer = maxListingsPerPlayer;
        this.listingFeePercent = listingFeePercent;
        this.listingFeeFlat = listingFeeFlat;
        this.durationHours = durationHours;
        this.taxPercent = taxPercent;
        this.globalMaxListings = globalMaxListings;
        this.listingLimits = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(listingLimits, "listingLimits")));
        for (Map.Entry<String, Integer> entry : this.listingLimits.entrySet()) {
            if (!entry.getKey().matches("[a-zA-Z0-9_.-]{1,64}")) {
                throw new IllegalArgumentException(PREFIX + "listing-limits has an invalid permission name: " + entry.getKey());
            }
            if (entry.getValue() == null || entry.getValue() < 1 || entry.getValue() > MAX_ALLOWED_LISTINGS) {
                throw new IllegalArgumentException(PREFIX + "listing-limits." + entry.getKey()
                        + " must be between 1 and " + MAX_ALLOWED_LISTINGS);
            }
        }
        this.currencies = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(currencies, "currencies")));
        if (this.currencies.isEmpty()) {
            throw new IllegalArgumentException(PREFIX + "currencies must define at least one currency");
        }
        Objects.requireNonNull(defaultCurrency, "defaultCurrency");
        String resolvedDefault = defaultCurrency.trim().toLowerCase(Locale.ROOT);
        CurrencySettings selected = this.currencies.get(resolvedDefault);
        if (selected == null || !selected.enabled()) {
            selected = this.currencies.values().stream().filter(CurrencySettings::enabled).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(PREFIX + "currencies must enable at least one currency"));
            resolvedDefault = selected.id();
        }
        this.defaultCurrency = resolvedDefault;
        this.categoriesEnabled = categoriesEnabled;
        this.categories = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(categories, "categories")));
        this.blacklist = Objects.requireNonNull(blacklist, "blacklist");
        this.webhook = Objects.requireNonNull(webhook, "webhook");
        this.announcements = Objects.requireNonNull(announcements, "announcements");
        this.guiIcons = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(guiIcons, "guiIcons")));
        this.formatting = Objects.requireNonNull(formatting, "formatting");
        this.sync = Objects.requireNonNull(sync, "sync");
        if (formatting.abbreviateThreshold() <= 0) {
            throw new IllegalArgumentException(PREFIX + "formatting.abbreviate-threshold must be greater than 0");
        }
        if (webhook.enabled()) {
            validateWebhookUrl(webhook.url());
        }
        if (webhook.timeoutSeconds() < 1 || webhook.timeoutSeconds() > 60) {
            throw new IllegalArgumentException(PREFIX + "webhooks.discord.timeout-seconds must be between 1 and 60");
        }
        if (announcements.throttleSeconds() < 0 || announcements.throttleSeconds() > 3_600) {
            throw new IllegalArgumentException(PREFIX + "announcements.action-bar.throttle-seconds must be between 0 and 3600");
        }
        if (sync.sweepSeconds() < 1 || sync.pollSeconds() < 1 || sync.pendingRecoverySeconds() < 0
                || sync.leaseSeconds() < 5) {
            throw new IllegalArgumentException(PREFIX + "sync timings must be positive (lease-seconds at least 5)");
        }
    }

    public double maxPrice() { return maxPrice; }
    public int maxListingsPerPlayer() { return maxListingsPerPlayer; }
    public double listingFeePercent() { return listingFeePercent; }
    public double listingFeeFlat() { return listingFeeFlat; }
    public int durationHours() { return durationHours; }
    public double taxPercent() { return taxPercent; }
    public int globalMaxListings() { return globalMaxListings; }
    public Map<String, Integer> listingLimits() { return listingLimits; }
    public String defaultCurrency() { return defaultCurrency; }
    public Map<String, CurrencySettings> currencies() { return currencies; }
    public boolean categoriesEnabled() { return categoriesEnabled; }
    public Map<String, CategorySettings> categories() { return categories; }
    public BlacklistSettings blacklist() { return blacklist; }
    public WebhookSettings webhook() { return webhook; }
    public AnnouncementSettings announcements() { return announcements; }
    public Map<String, GuiIcon> guiIcons() { return guiIcons; }
    public FormattingSettings formatting() { return formatting; }
    public SyncSettings sync() { return sync; }

    public boolean isValidPrice(double price) {
        return Double.isFinite(price) && price > 0 && price <= maxPrice;
    }

    public double feeFor(double price) {
        return CurrencySettings.roundMoney(listingFeeFlat + (price * listingFeePercent / 100.0));
    }

    public long durationMillis() {
        return durationHours * 3_600_000L;
    }

    /** Currency by id, or the configured default when {@code id} is null/blank/unknown. */
    public CurrencySettings currency(String id) {
        if (id != null && !id.isBlank()) {
            CurrencySettings found = currencies.get(id.trim().toLowerCase(Locale.ROOT));
            if (found != null) {
                return found;
            }
        }
        return currencies.get(defaultCurrency);
    }

    /** Returns the requested currency only when it exists and is enabled; never falls back. */
    public CurrencySettings enabledCurrency(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        CurrencySettings found = currencies.get(id.trim().toLowerCase(Locale.ROOT));
        return found != null && found.enabled() ? found : null;
    }

    public CurrencySettings defaultCurrencySettings() {
        return currencies.get(defaultCurrency);
    }

    public List<CurrencySettings> enabledCurrencies() {
        return currencies.values().stream().filter(CurrencySettings::enabled).toList();
    }

    public int listingLimitFor(java.util.function.Predicate<String> permissionCheck) {
        int best = maxListingsPerPlayer;
        for (Map.Entry<String, Integer> entry : listingLimits.entrySet()) {
            if (permissionCheck.test("sparklee.auctionhouse.limit." + entry.getKey())) {
                best = Math.max(best, entry.getValue());
            }
        }
        return best;
    }

    public GuiIcon guiIcon(String key, String fallbackMaterial) {
        return guiIcons.getOrDefault(key, GuiIcon.material(fallbackMaterial));
    }

    private static boolean isValidPriceLimit(double value) {
        return Double.isFinite(value) && value > 0 && value <= MAX_ALLOWED_PRICE;
    }

    public static Map<String, CategorySettings> defaultCategories() {
        Map<String, CategorySettings> map = new LinkedHashMap<>();
        map.put("all", new CategorySettings("all", true, "All", List.of(), GuiIcon.material("CHEST")));
        map.put("blocks", new CategorySettings("blocks", true, "Blocks", List.of(), GuiIcon.material("GRASS_BLOCK")));
        map.put("tools", new CategorySettings("tools", true, "Tools", List.of(), GuiIcon.material("IRON_PICKAXE")));
        map.put("weapons", new CategorySettings("weapons", true, "Weapons", List.of(), GuiIcon.material("IRON_SWORD")));
        map.put("armor", new CategorySettings("armor", true, "Armor", List.of(), GuiIcon.material("IRON_CHESTPLATE")));
        map.put("food", new CategorySettings("food", true, "Food", List.of(), GuiIcon.material("APPLE")));
        map.put("potions", new CategorySettings("potions", true, "Potions", List.of(), GuiIcon.material("POTION")));
        map.put("other", new CategorySettings("other", true, "Other", List.of(), GuiIcon.material("BARREL")));
        return map;
    }

    public static Map<String, GuiIcon> defaultGuiIcons() {
        Map<String, GuiIcon> icons = new LinkedHashMap<>();
        icons.put("previous", GuiIcon.material("ARROW"));
        icons.put("next", GuiIcon.material("ARROW"));
        icons.put("page", GuiIcon.material("PAPER"));
        icons.put("claims", GuiIcon.material("CHEST"));
        icons.put("categories", GuiIcon.material("BOOKSHELF"));
        icons.put("search", GuiIcon.material("COMPASS"));
        icons.put("sort", GuiIcon.material("HOPPER"));
        icons.put("currency", GuiIcon.material("EMERALD"));
        icons.put("my-items", GuiIcon.material("CHEST"));
        icons.put("stats", GuiIcon.material("PLAYER_HEAD"));
        icons.put("history", GuiIcon.material("WRITABLE_BOOK"));
        icons.put("logs", GuiIcon.material("PAPER"));
        icons.put("admin", GuiIcon.material("COMMAND_BLOCK"));
        icons.put("sell", GuiIcon.material("GOLD_INGOT"));
        icons.put("confirm", GuiIcon.material("LIME_WOOL"));
        icons.put("cancel", GuiIcon.material("RED_WOOL"));
        icons.put("back", GuiIcon.material("ARROW"));
        icons.put("claim-item", GuiIcon.material("CHEST"));
        icons.put("preview", GuiIcon.material("CHEST"));
        icons.put("filter", GuiIcon.material("HOPPER"));
        return Collections.unmodifiableMap(icons);
    }

    private static boolean missing(ConfigurationSection yaml, String key, String source, Pattern blank) {
        if (yaml.getKeys(false).contains(key)) {
            return false;
        }
        if (blank != null && blank.matcher(source).find()) {
            throw new IllegalArgumentException(PREFIX + key + " must have a value");
        }
        return true;
    }

    public static AuctionHouseConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        YamlConfiguration yaml = new YamlConfiguration();
        if (exists) {
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException(PREFIX + "not valid YAML: " + ex.getMessage(), ex);
            }
        }

        StringBuilder additions = new StringBuilder();
        double maxPrice = readLegacyNumber(yaml, source, additions, MAX_PRICE_KEY, BLANK_MAX_PRICE, DEFAULT_MAX_PRICE,
                false, 0, MAX_ALLOWED_PRICE);
        int maxListings = readLegacyWhole(yaml, source, additions, MAX_LISTINGS_KEY, BLANK_MAX_LISTINGS, DEFAULT_MAX_LISTINGS,
                1, MAX_ALLOWED_LISTINGS);
        double feePercent = readLegacyNumber(yaml, source, additions, FEE_PERCENT_KEY, BLANK_FEE_PERCENT,
                DEFAULT_FEE_PERCENT, false, 0, 100);
        double feeFlat = readLegacyNumber(yaml, source, additions, FEE_FLAT_KEY, BLANK_FEE_FLAT,
                DEFAULT_FEE_FLAT, false, 0, MAX_ALLOWED_PRICE);
        int durationHours = readLegacyWhole(yaml, source, additions, DURATION_HOURS_KEY, BLANK_DURATION,
                DEFAULT_DURATION_HOURS, 1, MAX_ALLOWED_DURATION_HOURS);

        double taxPercent;
        if (yaml.getKeys(false).contains("tax-percent")) {
            taxPercent = requireNumber(yaml.get("tax-percent"), "tax-percent", 0, 100);
        } else {
            taxPercent = DEFAULT_TAX_PERCENT;
            additions.append("# Sale tax deducted from the seller's proceeds (percent).\n")
                    .append("tax-percent: ").append(DEFAULT_TAX_PERCENT).append("\n");
        }
        int globalMax;
        if (yaml.getKeys(false).contains("global-max-listings")) {
            globalMax = requireWhole(yaml.get("global-max-listings"), "global-max-listings", 0, 1_000_000);
        } else {
            globalMax = 0;
            additions.append("# Server-wide cap on active listings, 0 means unlimited.\n")
                    .append("global-max-listings: 0\n");
        }

        Map<String, Integer> limits = new LinkedHashMap<>();
        if (yaml.getKeys(false).contains("listing-limits")) {
            ConfigurationSection section = requireSection(yaml, "listing-limits");
            for (String key : section.getKeys(false)) {
                limits.put(key, requireWhole(section.get(key), "listing-limits." + key, 1, MAX_ALLOWED_LISTINGS));
            }
        } else {
            additions.append("# Extra per-player listing limits by permission: sparklee.auctionhouse.limit.<name>.\n")
                    .append("listing-limits: {}\n");
        }

        Map<String, CurrencySettings> currencies;
        if (yaml.getKeys(false).contains("currencies")) {
            ConfigurationSection section = requireSection(yaml, "currencies");
            currencies = new LinkedHashMap<>();
            for (String id : section.getKeys(false)) {
                ConfigurationSection currency = section.getConfigurationSection(id);
                if (currency == null) {
                    throw new IllegalArgumentException(PREFIX + "currencies." + id + " must be a section");
                }
                currencies.put(normalizeId(id), parseCurrency(id, currency, maxPrice, feePercent, feeFlat, durationHours, taxPercent));
            }
        } else {
            CurrencySettings money = new CurrencySettings("money", true, "shared", "Money", "", 2,
                    maxPrice, durationHours, feePercent, feeFlat, taxPercent, 0.0);
            currencies = new LinkedHashMap<>();
            currencies.put("money", money);
            additions.append("# Currencies available for selling and buying. backend: shared uses the active economy provider;\n")
                    .append("# sparklee uses a built-in database ledger; placeholder is reported unavailable unless an\n")
                    .append("# atomic debit/credit bridge exists.\n")
                    .append("currencies:\n")
                    .append("  money:\n")
                    .append("    enabled: true\n")
                    .append("    backend: shared\n")
                    .append("    display-name: Money\n")
                    .append("    symbol: \"\"\n")
                    .append("    decimals: 2\n")
                    .append("    max-price: ").append(maxPrice).append("\n")
                    .append("    duration-hours: ").append(durationHours).append("\n")
                    .append("    listing-fee-percent: ").append(feePercent).append("\n")
                    .append("    listing-fee-flat: ").append(feeFlat).append("\n")
                    .append("    tax-percent: ").append(taxPercent).append("\n")
                    .append("    starting-balance: 0.0\n");
        }
        String requestedDefault = null;
        if (yaml.getKeys(false).contains("default-currency")) {
            Object raw = yaml.get("default-currency");
            if (!(raw instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException(PREFIX + "default-currency must be a currency id");
            }
            requestedDefault = text.trim().toLowerCase(Locale.ROOT);
            if (!currencies.containsKey(requestedDefault)) {
                throw new IllegalArgumentException(PREFIX + "default-currency '" + requestedDefault + "' is not defined in currencies");
            }
        }
        String defaultCurrency = requestedDefault != null ? requestedDefault
                : currencies.containsKey("money") ? "money"
                : currencies.values().stream().filter(CurrencySettings::enabled).map(CurrencySettings::id).findFirst()
                        .orElse(currencies.keySet().iterator().next());
        if (requestedDefault == null) {
            if (!yaml.getKeys(false).contains("default-currency")) {
                additions.append("# Currency selected first in menus.\n")
                        .append("default-currency: ").append(defaultCurrency).append("\n");
            }
        }

        boolean categoriesEnabled;
        Map<String, CategorySettings> defaultCategories = defaultCategories();
        Map<String, CategorySettings> categories;
        if (yaml.getKeys(false).contains("categories")) {
            ConfigurationSection section = requireSection(yaml, "categories");
            categoriesEnabled = section.getBoolean("enabled", true);
            if (section.isSet("enabled") && !(section.get("enabled") instanceof Boolean)) {
                throw new IllegalArgumentException(PREFIX + "categories.enabled must be true or false");
            }
            ConfigurationSection list = section.getConfigurationSection("list");
            if (list != null) {
                // An explicit list defines the enabled category set; 'all' always remains as the unfiltered view.
                categories = new LinkedHashMap<>();
                categories.put("all", defaultCategories.get("all"));
                for (String id : list.getKeys(false)) {
                    String normalized = normalizeId(id);
                    ConfigurationSection category = list.getConfigurationSection(id);
                    if (category == null) {
                        throw new IllegalArgumentException(PREFIX + "categories.list." + id + " must be a section");
                    }
                    CategorySettings previous = defaultCategories.get(normalized);
                    boolean enabled = category.getBoolean("enabled", previous == null || previous.enabled());
                    String displayName = category.getString("display-name", previous == null ? capitalize(normalized) : previous.displayName());
                    List<String> materials = stringList(category, "materials", previous == null ? List.of() : previous.materials(),
                            "categories.list." + id + ".materials");
                    Object iconValue = category.get("icon");
                    GuiIcon icon = iconValue == null
                            ? (previous == null ? GuiIcon.material("CHEST") : previous.icon())
                            : GuiIcon.parse(iconValue, PREFIX + "categories.list." + id + ".icon");
                    if (category.isSet("enabled") && !(category.get("enabled") instanceof Boolean)) {
                        throw new IllegalArgumentException(PREFIX + "categories.list." + id + ".enabled must be true or false");
                    }
                    categories.put(normalized, new CategorySettings(normalized, enabled, displayName, materials, icon));
                }
            } else {
                categories = new LinkedHashMap<>(defaultCategories);
            }
        } else {
            categories = new LinkedHashMap<>(defaultCategories);
            categoriesEnabled = true;
            additions.append("# Enable or disable configurable browse categories.\n")
                    .append("categories:\n")
                    .append("  enabled: true\n")
                    .append("  list:\n");
            for (CategorySettings category : categories.values()) {
                appendCategoryYaml(additions, category);
            }
        }

        BlacklistSettings blacklist;
        if (yaml.getKeys(false).contains("blacklist")) {
            ConfigurationSection section = requireSection(yaml, "blacklist");
            blacklist = new BlacklistSettings(
                    boolValue(section, "enabled", true, "blacklist.enabled"),
                    materialSet(section, "materials", BlacklistSettings.DEFAULT_MATERIALS, "blacklist.materials"),
                    stringList(section, "name-contains", List.of(), "blacklist.name-contains"),
                    stringList(section, "lore-contains", List.of(), "blacklist.lore-contains"),
                    materialSet(section, "enchantments", Set.of(), "blacklist.enchantments"),
                    stringList(section, "nbt-keys", BlacklistSettings.DEFAULT_NBT_KEYS, "blacklist.nbt-keys"),
                    boolValue(section, "block-container-contents", false, "blacklist.block-container-contents"),
                    boolValue(section, "check-container-contents", true, "blacklist.check-container-contents"));
        } else {
            blacklist = BlacklistSettings.defaults();
            additions.append("# Item blacklist rules applied when a player tries to list an item.\n")
                    .append("blacklist:\n")
                    .append("  enabled: true\n")
                    .append("  materials: [BEDROCK, BARRIER, COMMAND_BLOCK, CHAIN_COMMAND_BLOCK, REPEATING_COMMAND_BLOCK, STRUCTURE_BLOCK, STRUCTURE_VOID, JIGSAW, DEBUG_STICK, LIGHT]\n")
                    .append("  name-contains: []\n")
                    .append("  lore-contains: []\n")
                    .append("  enchantments: []\n")
                    .append("  nbt-keys: [spawnedEntity, command, BlockEntityTag]\n")
                    .append("  block-container-contents: false\n")
                    .append("  check-container-contents: true\n");
        }

        WebhookSettings webhook;
        if (yaml.getKeys(false).contains("webhooks")) {
            ConfigurationSection root = requireSection(yaml, "webhooks");
            ConfigurationSection discord = root.getConfigurationSection("discord");
            if (discord == null) {
                webhook = WebhookSettings.defaults();
            } else {
                boolean enabled = boolValue(discord, "enabled", false, "webhooks.discord.enabled");
                String url = stringValue(discord, "url", "", "webhooks.discord.url");
                boolean listings = boolValue(discord, "new-listing", true, "webhooks.discord.new-listing");
                boolean purchases = boolValue(discord, "purchase", true, "webhooks.discord.purchase");
                String username = stringValue(discord, "username", "Auction House", "webhooks.discord.username");
                String avatar = stringValue(discord, "avatar-url", "", "webhooks.discord.avatar-url");
                int timeout = discord.isSet("timeout-seconds")
                        ? requireWhole(discord.get("timeout-seconds"), "webhooks.discord.timeout-seconds", 1, 60) : 5;
                webhook = new WebhookSettings(enabled, url, listings, purchases, username, avatar, timeout);
            }
        } else {
            webhook = WebhookSettings.defaults();
            additions.append("# Discord webhook posts for new listings and purchases (disabled by default).\n")
                    .append("# The URL is never written to logs.\n")
                    .append("webhooks:\n")
                    .append("  discord:\n")
                    .append("    enabled: false\n")
                    .append("    url: \"\"\n")
                    .append("    new-listing: true\n")
                    .append("    purchase: true\n")
                    .append("    username: Auction House\n")
                    .append("    avatar-url: \"\"\n")
                    .append("    timeout-seconds: 5\n");
        }

        AnnouncementSettings announcements;
        if (yaml.getKeys(false).contains("announcements")) {
            ConfigurationSection root = requireSection(yaml, "announcements");
            ConfigurationSection bar = root.getConfigurationSection("action-bar");
            if (bar == null) {
                announcements = AnnouncementSettings.defaults();
            } else {
                announcements = new AnnouncementSettings(
                        boolValue(bar, "enabled", true, "announcements.action-bar.enabled"),
                        bar.isSet("throttle-seconds")
                                ? requireWhole(bar.get("throttle-seconds"), "announcements.action-bar.throttle-seconds", 0, 3_600)
                                : 5);
            }
        } else {
            announcements = AnnouncementSettings.defaults();
            additions.append("# Throttled action-bar announcements when listings are created or sold.\n")
                    .append("announcements:\n")
                    .append("  action-bar:\n")
                    .append("    enabled: true\n")
                    .append("    throttle-seconds: 5\n");
        }

        Map<String, GuiIcon> guiIcons = new LinkedHashMap<>(defaultGuiIcons());
        if (yaml.getKeys(false).contains("gui")) {
            ConfigurationSection gui = requireSection(yaml, "gui");
            ConfigurationSection icons = gui.getConfigurationSection("icons");
            if (icons != null) {
                for (String key : icons.getKeys(false)) {
                    guiIcons.put(key, GuiIcon.parse(icons.get(key), PREFIX + "gui.icons." + key));
                }
            }
        } else {
            additions.append("# Configurable GUI icons: a material name or a map with material/texture/owner.\n")
                    .append("gui:\n")
                    .append("  icons:\n");
            for (Map.Entry<String, GuiIcon> entry : guiIcons.entrySet()) {
                additions.append("    ").append(entry.getKey()).append(": ");
                appendIconYaml(additions, entry.getValue(), "    ");
            }
        }

        FormattingSettings formatting;
        if (yaml.getKeys(false).contains("formatting")) {
            ConfigurationSection section = requireSection(yaml, "formatting");
            formatting = new FormattingSettings(
                    boolValue(section, "abbreviate-numbers", true, "formatting.abbreviate-numbers"),
                    section.isSet("abbreviate-threshold")
                            ? requireNumber(section.get("abbreviate-threshold"), "formatting.abbreviate-threshold", 1, MAX_ALLOWED_PRICE)
                            : 1_000_000.0);
        } else {
            formatting = FormattingSettings.defaults();
            additions.append("# Compact large numbers in messages/GUIs, for example 1.5m.\n")
                    .append("formatting:\n")
                    .append("  abbreviate-numbers: true\n")
                    .append("  abbreviate-threshold: 1000000.0\n");
        }

        SyncSettings sync;
        if (yaml.getKeys(false).contains("sync")) {
            ConfigurationSection section = requireSection(yaml, "sync");
            sync = new SyncSettings(
                    section.isSet("sweep-seconds") ? requireWhole(section.get("sweep-seconds"), "sync.sweep-seconds", 1, 3_600) : 60,
                    section.isSet("poll-seconds") ? requireWhole(section.get("poll-seconds"), "sync.poll-seconds", 1, 3_600) : 15,
                    section.isSet("pending-recovery-seconds")
                            ? requireWhole(section.get("pending-recovery-seconds"), "sync.pending-recovery-seconds", 0, 3_600) : 60,
                    section.isSet("lease-seconds")
                            ? requireWhole(section.get("lease-seconds"), "sync.lease-seconds", 5, 3_600) : 120);
        } else {
            sync = SyncSettings.defaults();
            additions.append("# Periodic sweep, multi-server polling and crash-recovery lease timings (seconds).\n")
                    .append("sync:\n")
                    .append("  sweep-seconds: 60\n")
                    .append("  poll-seconds: 15\n")
                    .append("  pending-recovery-seconds: 60\n")
                    .append("  lease-seconds: 120\n");
        }

        AuctionHouseConfig config = new AuctionHouseConfig(
                maxPrice, maxListings, feePercent, feeFlat, durationHours, taxPercent, globalMax, limits,
                defaultCurrency, currencies, categoriesEnabled, categories, blacklist, webhook, announcements,
                guiIcons, formatting, sync);
        if (additions.length() > 0) {
            String prefix = exists ? "\n" : "";
            Files.writeString(configFile, prefix + additions, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return config;
    }

    private static double readLegacyNumber(
            YamlConfiguration yaml, String source, StringBuilder additions, String key, Pattern blank,
            double defaultValue, boolean whole, double min, double max) {
        if (yaml.getKeys(false).contains(key)) {
            Object value = yaml.get(key);
            if (!(value instanceof Number number)) {
                throw new IllegalArgumentException(PREFIX + key + " must be a number between " + min + " and " + max);
            }
            return requireNumber(value, key, min, max);
        }
        if (blank.matcher(source).find()) {
            throw new IllegalArgumentException(PREFIX + key + " must be a number between " + min + " and " + max);
        }
        additions.append(switch (key) {
            case MAX_PRICE_KEY -> "# Maximum price one listing may be sold for.\n";
            case FEE_PERCENT_KEY -> "# Listing fee: percentage of the sale price charged when listing.\n";
            case FEE_FLAT_KEY -> "# Listing fee: flat amount added to the percentage fee.\n";
            default -> "# " + key + "\n";
        });
        additions.append(key).append(": ").append(defaultValue).append("\n");
        return defaultValue;
    }

    private static int readLegacyWhole(
            YamlConfiguration yaml, String source, StringBuilder additions, String key, Pattern blank,
            int defaultValue, int min, int max) {
        if (yaml.getKeys(false).contains(key)) {
            return requireWhole(yaml.get(key), key, min, max);
        }
        if (blank.matcher(source).find()) {
            throw new IllegalArgumentException(PREFIX + key + " must be a whole number between " + min + " and " + max);
        }
        additions.append(switch (key) {
            case MAX_LISTINGS_KEY -> "# Maximum active listings a player may have at the same time.\n";
            case DURATION_HOURS_KEY -> "# How long a listing stays active before it expires and the item is returned (hours).\n";
            default -> "# " + key + "\n";
        });
        additions.append(key).append(": ").append(defaultValue).append("\n");
        return defaultValue;
    }

    private static CurrencySettings parseCurrency(
            String rawId, ConfigurationSection section, double baseMaxPrice, double baseFeePercent, double baseFeeFlat,
            int baseDuration, double baseTax) {
        String what = "currencies." + rawId;
        String id = normalizeId(rawId);
        boolean enabled = boolValue(section, "enabled", true, what + ".enabled");
        String backend = stringValue(section, "backend", "shared", what + ".backend").toLowerCase(Locale.ROOT);
        String displayName = stringValue(section, "display-name", capitalize(id), what + ".display-name");
        String symbol = stringValue(section, "symbol", "", what + ".symbol");
        int decimals = section.isSet("decimals") ? requireWhole(section.get("decimals"), what + ".decimals", 0, 8) : 2;
        double maxPrice = section.isSet("max-price")
                ? requireNumber(section.get("max-price"), what + ".max-price", 0, MAX_ALLOWED_PRICE)
                : baseMaxPrice;
        int duration = section.isSet("duration-hours")
                ? requireWhole(section.get("duration-hours"), what + ".duration-hours", 1, MAX_ALLOWED_DURATION_HOURS)
                : baseDuration;
        double feePercent = section.isSet("listing-fee-percent")
                ? requireNumber(section.get("listing-fee-percent"), what + ".listing-fee-percent", 0, 100)
                : baseFeePercent;
        double feeFlat = section.isSet("listing-fee-flat")
                ? requireNumber(section.get("listing-fee-flat"), what + ".listing-fee-flat", 0, MAX_ALLOWED_PRICE)
                : baseFeeFlat;
        double tax = section.isSet("tax-percent")
                ? requireNumber(section.get("tax-percent"), what + ".tax-percent", 0, 100)
                : baseTax;
        double starting = section.isSet("starting-balance")
                ? requireNumber(section.get("starting-balance"), what + ".starting-balance", 0, MAX_ALLOWED_PRICE)
                : 0.0;
        try {
            return new CurrencySettings(id, enabled, backend, displayName, symbol, decimals, maxPrice,
                    duration, feePercent, feeFlat, tax, starting);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(PREFIX + ex.getMessage(), ex);
        }
    }

    private static void appendCategoryYaml(StringBuilder out, CategorySettings category) {
        out.append("    ").append(category.id()).append(":\n")
                .append("      enabled: ").append(category.enabled()).append("\n")
                .append("      display-name: ").append(quote(category.displayName())).append("\n")
                .append("      icon: ");
        appendIconYaml(out, category.icon(), "      ");
        if (!category.materials().isEmpty()) {
            out.append("      materials: [").append(String.join(", ", category.materials())).append("]\n");
        }
    }

    private static void appendIconYaml(StringBuilder out, GuiIcon icon, String indent) {
        if (icon.texture().isEmpty() && icon.owner().isEmpty()) {
            out.append(icon.material()).append("\n");
            return;
        }
        out.append("\n").append(indent).append("  material: ").append(icon.material()).append("\n");
        if (!icon.texture().isEmpty()) {
            out.append(indent).append("  texture: ").append(quote(icon.texture())).append("\n");
        }
        if (!icon.owner().isEmpty()) {
            out.append(indent).append("  owner: ").append(quote(icon.owner())).append("\n");
        }
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static void validateWebhookUrl(String url) {
        try {
            URI uri = URI.create(url);
            if (uri.getScheme() == null || !(uri.getScheme().equalsIgnoreCase("http") || uri.getScheme().equalsIgnoreCase("https"))
                    || uri.getHost() == null) {
                throw new IllegalArgumentException("must be an http(s) URL");
            }
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException(PREFIX + "webhooks.discord.url is invalid (must be an http(s) URL)", ex);
        }
    }

    private static ConfigurationSection requireSection(ConfigurationSection parent, String key) {
        Object value = parent.get(key);
        if (!(value instanceof ConfigurationSection section)) {
            throw new IllegalArgumentException(PREFIX + key + " must be a section");
        }
        return section;
    }

    private static double requireNumber(Object value, String key, double min, double max) {
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException(PREFIX + key + " must be a number between " + min + " and " + max);
        }
        double result = number.doubleValue();
        if (!Double.isFinite(result) || result < min || result > max) {
            throw new IllegalArgumentException(PREFIX + key + " must be a number between " + min + " and " + max);
        }
        return result;
    }

    private static int requireWhole(Object value, String key, int min, int max) {
        if (value instanceof Number number) {
            double raw = number.doubleValue();
            if (Double.isFinite(raw) && raw == Math.rint(raw) && raw >= min && raw <= max) {
                return (int) raw;
            }
        }
        throw new IllegalArgumentException(String.format(Locale.ROOT,
                PREFIX + "%s must be a whole number between %d and %d", key, min, max));
    }

    private static boolean boolValue(ConfigurationSection section, String key, boolean fallback, String what) {
        if (!section.isSet(key)) {
            return fallback;
        }
        Object value = section.get(key);
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException(PREFIX + what + " must be true or false");
        }
        return flag;
    }

    private static String stringValue(ConfigurationSection section, String key, String fallback, String what) {
        if (!section.isSet(key)) {
            return fallback;
        }
        Object value = section.get(key);
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(PREFIX + what + " must be a text value");
        }
        return text.trim();
    }

    private static List<String> stringList(ConfigurationSection section, String key, List<String> fallback, String what) {
        if (!section.isSet(key)) {
            return fallback;
        }
        Object value = section.get(key);
        if (!(value instanceof List<?> raw)) {
            throw new IllegalArgumentException(PREFIX + what + " must be a list");
        }
        List<String> out = new ArrayList<>();
        for (Object item : raw) {
            if (item == null) {
                continue;
            }
            out.add(String.valueOf(item).trim());
        }
        return out;
    }

    private static Set<String> materialSet(ConfigurationSection section, String key, Set<String> fallback, String what) {
        Set<String> out = new LinkedHashSet<>();
        for (String item : stringList(section, key, new ArrayList<>(fallback), what)) {
            if (!item.isBlank()) {
                out.add(item.toUpperCase(Locale.ROOT));
            }
        }
        return out;
    }

    private static String normalizeId(String raw) {
        Objects.requireNonNull(raw, "id");
        String id = raw.trim().toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z][a-z0-9_-]{0,31}")) {
            throw new IllegalArgumentException(PREFIX + "invalid id '" + raw
                    + "' (use lowercase letters, digits, '_' or '-')");
        }
        return id;
    }

    private static String capitalize(String id) {
        if (id.isEmpty()) {
            return id;
        }
        return id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1);
    }
}
