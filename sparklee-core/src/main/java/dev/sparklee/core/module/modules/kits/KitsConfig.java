package dev.sparklee.core.module.modules.kits;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Kit definitions from {@code features/kits.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code kits}, {@code settings} and
 * {@code defaults}. Missing {@code kits} gets a short commented schema/default
 * appended once, so no kit grants items until an owner configures one.
 *
 * <p>v1 files (only {@code enabled} and {@code kits} with the historical kit
 * keys) keep loading unchanged with the historical defaults.
 */
public record KitsConfig(Map<String, KitDefinition> kits, KitsSettings settings, KitDefaults defaults) {

    /** One chest menu, so at most 54 kits (explicit slots included). */
    public static final int MAX_KITS = 54;
    public static final long MAX_COOLDOWN_SECONDS = 315_360_000L;
    public static final String PERMISSION_PREFIX = "sparklee.kits.";

    private static final String PREFIX = "features/kits.yml: ";
    private static final Pattern KIT_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Pattern PERMISSION_NODE = Pattern.compile("[A-Za-z0-9_.:-]+");
    private static final Pattern FOLDER_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,47}");
    private static final Pattern ENCHANTMENT_KEY = Pattern.compile("[a-z0-9_]+");
    private static final Pattern KITS_KEY = Pattern.compile("(?m)^[ ]*['\"]?kits['\"]?[ ]*:");
    private static final Pattern COMPARISON = Pattern.compile("^(.+?)\\s*(>=|<=|==|!=|=|>|<)\\s*(.+?)$");
    private static final Pattern PLACEHOLDER_TOKEN = Pattern.compile("^(%[^%\\s]+%|<[^<>\\s]+>)$");

    public static final List<String> RESERVED_IDS = List.of(
            "reset", "list", "claim", "create", "edit", "give", "delete", "preview", "reload", "help");

    private static final Set<String> TOP_KEYS = Set.of("enabled", "kits", "settings", "defaults");
    private static final Set<String> KIT_KEYS = Set.of(
            "name", "icon", "items", "commands", "cooldown-seconds", "one-time", "permission", "order", "slot",
            "category", "auto-armor", "auto-offhand", "drop-on-full", "price", "requirements",
            "one-time-requirements", "actions", "display");
    private static final Set<String> SETTINGS_KEYS = Set.of(
            "short-commands", "first-join-kit", "drop-on-full", "menus-folder", "main-menu");
    private static final Set<String> DEFAULTS_KEYS = Set.of(
            "cooldown-seconds", "one-time", "permission", "auto-armor", "auto-offhand", "drop-on-full",
            "price", "requirements", "one-time-requirements", "actions", "display");
    private static final Set<String> ICON_KEYS = Set.of("material", "name", "lore");
    private static final Set<String> DISPLAY_KEYS = Set.of("material", "name", "lore", "status");
    private static final Set<String> ITEM_KEYS = Set.of(
            "material", "amount", "name", "lore", "enchantments", "damage", "unbreakable", "custom-model-data",
            "offhand", "item");
    private static final Set<String> REQUIREMENT_KEYS = Set.of(
            "type", "expression", "placeholder", "operator", "value", "expected", "one-time", "message",
            "error", "amount", "price");
    private static final Set<String> ACTIONS_KEYS = Set.of("claim", "error");
    private static final Set<String> ACTION_KEYS = Set.of(
            "type", "command", "text", "sound", "volume", "pitch", "title", "subtitle");

    /**
     * Vanilla enchantment keys accepted in config. Unknown keys fail config
     * validation here with a clear reason; the server registry is checked
     * again when the item is built on enable.
     */
    private static final Set<String> ENCHANTMENTS = Set.of(
            "protection", "fire_protection", "feather_falling", "blast_protection", "projectile_protection",
            "respiration", "aqua_affinity", "thorns", "depth_strider", "frost_walker", "binding_curse",
            "soul_speed", "swift_sneak", "sharpness", "smite", "bane_of_arthropods", "knockback", "fire_aspect",
            "looting", "sweeping", "sweeping_edge", "efficiency", "silk_touch", "unbreaking", "fortune",
            "power", "punch", "flame", "infinity", "luck_of_the_sea", "lure", "loyalty", "impaling", "riptide",
            "channeling", "multishot", "quick_charge", "piercing", "mending", "vanishing_curse", "density",
            "breach", "wind_burst", "lunge");

    private static final String DEFAULTS =
            "# Kits are configured by id under 'kits'. No kit is enabled by default.\n"
            + "# Example (short form, uncomment and edit):\n"
            + "# kits:\n"
            + "#   starter:\n"
            + "#     name: \"Starter kit\"\n"
            + "#     icon: { material: CHEST, name: \"&6Starter kit\" }\n"
            + "#     items:\n"
            + "#       - { material: STONE_SWORD, amount: 1, name: \"&aStarter sword\",\n"
            + "#           lore: [\"&7A small head start\"], enchantments: { sharpness: 1 } }\n"
            + "#     cooldown-seconds: 3600      # 0 = no cooldown (default)\n"
            + "#     one-time: true              # default false\n"
            + "#     permission: \"sparklee.kits.starter\"   # empty = base sparklee.kits.use only\n"
            + "#     commands: [\"say <player> claimed the starter kit\"]\n"
            + "#     order: 1                    # lower shows first; slot is 0-53 (optional)\n"
            + "#     category: default\n"
            + "#     auto-armor: false           # equip armor items from the kit\n"
            + "#     auto-offhand: false         # equip items marked offhand: true\n"
            + "#     drop-on-full: false         # true: claim and drop leftovers at the player's feet\n"
            + "#     price: 0.0                  # charged through the shared economy service\n"
            + "#     requirements: [\"%player_level% >= 10\"]   # PlaceholderAPI comparisons\n"
            + "#     one-time-requirements: [\"%player_level% >= 10\"]\n"
            + "#     actions:\n"
            + "#       claim: [{ type: message, text: \"&aYou claimed <kit>, <player>!\" }]\n"
            + "#       error: [{ type: sound, sound: ENTITY_VILLAGER_NO }]\n"
            + "#     display:\n"
            + "#       default: { material: CHEST, name: \"&6<kit>\", status: \"&aAvailable\" }\n"
            + "#       no-permission: { material: BARRIER, status: \"&cNo permission\" }\n"
            + "#       cooldown: { material: CLOCK, status: \"&cCooldown: <time>\" }\n"
            + "#       one-time-claimed: { material: HOPPER, status: \"&8Already claimed\" }\n"
            + "#       one-time-requirements: { material: BARRIER, status: \"&cRequirements not met\" }\n"
            + "# Item options: amount (1-64), name, lore, enchantments, damage, unbreakable, custom-model-data,\n"
            + "#   offhand. /kit create stores full item data under 'item:' and /kit edit edits kit properties.\n"
            + "kits: {}\n"
            + "settings:\n"
            + "  short-commands: true          # /kit <kit> claims directly; /kit claim <kit> always works\n"
            + "  first-join-kit: \"\"            # kit id given once to first-time joining players\n"
            + "  drop-on-full: false           # default when a kit does not set drop-on-full\n"
            + "  menus-folder: kits            # folder under plugins/SparkleeCore holding menu files\n"
            + "  main-menu: main               # menu opened by /kit and /kits\n"
            + "defaults:\n"
            + "  cooldown-seconds: 0\n"
            + "  one-time: false\n"
            + "  permission: \"sparklee.kits.<kit>\"\n"
            + "  auto-armor: false\n"
            + "  auto-offhand: false\n"
            + "  drop-on-full: false\n"
            + "  price: 0.0\n";

    public KitsConfig {
        Objects.requireNonNull(kits, "kits");
        settings = settings == null ? KitsSettings.builtIn() : settings;
        defaults = defaults == null ? KitDefaults.builtIn() : defaults;
        if (kits.size() > MAX_KITS) {
            throw new IllegalArgumentException("at most " + MAX_KITS + " kits fit in the chest menu");
        }
        LinkedHashMap<String, KitDefinition> copy = new LinkedHashMap<>();
        Map<Integer, String> usedSlots = new LinkedHashMap<>();
        for (Map.Entry<String, KitDefinition> entry : kits.entrySet()) {
            String id = Objects.requireNonNull(entry.getKey(), "kit id");
            KitDefinition definition = Objects.requireNonNull(entry.getValue(), "kit " + id);
            if (!id.equals(definition.id())) {
                throw new IllegalArgumentException(
                        "kit '" + id + "' does not match its definition id '" + definition.id() + "'");
            }
            if (definition.slot() != null) {
                String existing = usedSlots.putIfAbsent(definition.slot(), id);
                if (existing != null) {
                    throw new IllegalArgumentException(
                            "kits '" + existing + "' and '" + id + "' share slot " + definition.slot());
                }
            }
            copy.put(id, definition);
        }
        kits = Collections.unmodifiableMap(copy);
    }

    /** Historical constructor with built-in settings and defaults. */
    public KitsConfig(Map<String, KitDefinition> kits) {
        this(kits, KitsSettings.builtIn(), KitDefaults.builtIn());
    }

    /** Looks up a kit by id, ignoring case and surrounding spaces. */
    public Optional<KitDefinition> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(kits.get(id.trim().toLowerCase(Locale.ROOT)));
    }

    /** Kits sorted for the menu and lists: order ascending, then id. */
    public List<KitDefinition> ordered() {
        List<KitDefinition> out = new ArrayList<>(kits.values());
        out.sort(Comparator.comparingInt(KitDefinition::order).thenComparing(KitDefinition::id));
        return List.copyOf(out);
    }

    /** Resolved legacy menu slot per kit: explicit slots first, the rest fill remaining slots in order. */
    public Map<String, Integer> slots() {
        List<KitDefinition> list = ordered();
        boolean[] used = new boolean[MAX_KITS];
        int[] assigned = new int[list.size()];
        for (int i = 0; i < list.size(); i++) {
            KitDefinition kit = list.get(i);
            if (kit.slot() != null) {
                used[kit.slot()] = true;
                assigned[i] = kit.slot();
            }
        }
        int next = 0;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).slot() != null) {
                continue;
            }
            while (next < MAX_KITS && used[next]) {
                next++;
            }
            if (next >= MAX_KITS) {
                throw new IllegalStateException("too many kits for the " + MAX_KITS + "-slot menu");
            }
            used[next] = true;
            assigned[i] = next;
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            out.put(list.get(i).id(), assigned[i]);
        }
        return Collections.unmodifiableMap(out);
    }

    /** Whether any configured kit needs an economy provider for its price. */
    public Optional<KitDefinition> firstPricedKit() {
        for (KitDefinition kit : ordered()) {
            if (kit.price() > 0d) {
                return Optional.of(kit);
            }
        }
        return Optional.empty();
    }

    /** Effective drop-on-full default: {@code defaults.drop-on-full}, else {@code settings.drop-on-full}. */
    public boolean defaultDropOnFull() {
        Boolean fromDefaults = defaults.dropOnFull();
        return fromDefaults != null ? fromDefaults : settings.dropOnFull();
    }

    /** Validates a permission node typed in the edit GUI; empty or '-' clears it. */
    public static String normalizePermissionInput(String input) {
        if (input == null) {
            return "";
        }
        String trimmed = input.trim();
        if (trimmed.isEmpty() || trimmed.equals("-") || trimmed.equalsIgnoreCase("none")) {
            return "";
        }
        if (!PERMISSION_NODE.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("permission '" + input
                    + "' must be a permission node like sparklee.kits.starter or empty");
        }
        return trimmed;
    }

    /**
     * Reads the kit definitions, appending the commented default schema when
     * the {@code kits} key is absent.
     *
     * @throws IllegalArgumentException when the YAML is invalid or any kit option is invalid
     */
    public static KitsConfig loadOrCreate(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        boolean exists = Files.exists(configFile);
        String source = exists ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        Map<String, Object> root = parseRoot(source);
        for (String key : root.keySet()) {
            if (!TOP_KEYS.contains(key)) {
                throw new IllegalArgumentException(PREFIX + "unknown key '" + key
                        + "' (expected 'enabled', 'kits', 'settings' and 'defaults')");
            }
        }
        KitsSettings settings = root.containsKey("settings")
                ? parseSettings(root.get("settings"))
                : KitsSettings.builtIn();
        KitDefaults defaults = root.containsKey("defaults")
                ? parseDefaults(root.get("defaults"))
                : KitDefaults.builtIn();
        boolean hasKitsKey = root.containsKey("kits") || KITS_KEY.matcher(source).find();
        Object raw = root.get("kits");
        Map<String, KitDefinition> parsed = raw == null ? new LinkedHashMap<>() : parseKits(raw, defaults);
        KitsConfig config;
        try {
            config = new KitsConfig(parsed, settings, defaults);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(PREFIX + ex.getMessage(), ex);
        }
        if (!hasKitsKey) {
            String prefix = exists ? (source.endsWith("\n") ? "\n" : "\n\n") : "";
            Files.writeString(configFile, prefix + DEFAULTS, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return config;
    }

    /** Parses raw YAML text into a root map, rejecting duplicate keys and non-section roots. */
    public static Map<String, Object> parseRoot(String source) {
        Object loaded;
        if (source != null && !source.isBlank()) {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            try {
                loaded = new Yaml(new SafeConstructor(options)).load(source);
            } catch (YAMLException | ClassCastException ex) {
                throw new IllegalArgumentException(PREFIX + "not valid YAML: " + ex.getMessage(), ex);
            }
        } else {
            loaded = null;
        }
        if (loaded == null) {
            return new LinkedHashMap<>();
        }
        if (loaded instanceof Map<?, ?>) {
            return asMap(loaded, "top level");
        }
        throw new IllegalArgumentException(PREFIX + "top level must be a section with 'enabled' and 'kits'");
    }

    // ---- parsing --------------------------------------------------------

    private static KitsSettings parseSettings(Object raw) {
        if (raw == null) {
            return KitsSettings.builtIn();
        }
        Map<String, Object> map = asMap(raw, "settings");
        rejectUnknown(map, SETTINGS_KEYS, "settings");
        KitsSettings base = KitsSettings.builtIn();
        boolean shortCommands = map.containsKey("short-commands")
                ? requireBoolean(map.get("short-commands"), "settings short-commands")
                : base.shortCommands();
        String firstJoinKit = base.firstJoinKit();
        if (map.containsKey("first-join-kit")) {
            Object value = map.get("first-join-kit");
            if (value == null) {
                firstJoinKit = "";
            } else if (value instanceof String text) {
                String trimmed = text.trim().toLowerCase(Locale.ROOT);
                if (!trimmed.isEmpty() && !KIT_ID.matcher(trimmed).matches()) {
                    throw new IllegalArgumentException(
                            PREFIX + "settings first-join-kit must be a kit id or empty");
                }
                firstJoinKit = trimmed;
            } else {
                throw new IllegalArgumentException(PREFIX + "settings first-join-kit must be a kit id or empty");
            }
        }
        boolean dropOnFull = map.containsKey("drop-on-full")
                ? requireBoolean(map.get("drop-on-full"), "settings drop-on-full")
                : base.dropOnFull();
        String menusFolder = base.menusFolder();
        if (map.containsKey("menus-folder")) {
            Object value = map.get("menus-folder");
            if (!(value instanceof String text) || !FOLDER_NAME.matcher(text.trim()).matches()) {
                throw new IllegalArgumentException(PREFIX
                        + "settings menus-folder must be a simple folder name like 'kits'");
            }
            menusFolder = text.trim();
        }
        String mainMenu = base.mainMenu();
        if (map.containsKey("main-menu")) {
            Object value = map.get("main-menu");
            if (!(value instanceof String text) || !KIT_ID.matcher(text.trim().toLowerCase(Locale.ROOT)).matches()) {
                throw new IllegalArgumentException(PREFIX + "settings main-menu must be a menu id");
            }
            mainMenu = text.trim().toLowerCase(Locale.ROOT);
        }
        return new KitsSettings(shortCommands, firstJoinKit, dropOnFull, menusFolder, mainMenu);
    }

    private static KitDefaults parseDefaults(Object raw) {
        if (raw == null) {
            return KitDefaults.builtIn();
        }
        Map<String, Object> map = asMap(raw, "defaults");
        rejectUnknown(map, DEFAULTS_KEYS, "defaults");
        String where = "defaults";
        long cooldownSeconds = map.containsKey("cooldown-seconds")
                ? requireWhole(map.get("cooldown-seconds"), where + " cooldown-seconds",
                0, (int) MAX_COOLDOWN_SECONDS)
                : 0L;
        boolean oneTime = map.containsKey("one-time")
                ? requireBoolean(map.get("one-time"), where + " one-time")
                : false;
        String permissionTemplate = PERMISSION_PREFIX + KitDefaults.KIT_TOKEN;
        if (map.containsKey("permission")) {
            permissionTemplate = parsePermissionTemplate(map.get("permission"), where, permissionTemplate);
        }
        boolean autoArmor = map.containsKey("auto-armor")
                ? requireBoolean(map.get("auto-armor"), where + " auto-armor")
                : false;
        boolean autoOffhand = map.containsKey("auto-offhand")
                ? requireBoolean(map.get("auto-offhand"), where + " auto-offhand")
                : false;
        Boolean dropOnFull = map.containsKey("drop-on-full")
                ? requireBoolean(map.get("drop-on-full"), where + " drop-on-full")
                : null;
        double price = map.containsKey("price") ? requireMoney(map.get("price"), where + " price") : 0d;
        List<KitRequirement> requirements = new ArrayList<>();
        double extraPrice = 0d;
        if (map.containsKey("requirements")) {
            RequirementList parsed = parseRequirements(map.get("requirements"), where);
            requirements.addAll(parsed.requirements());
            extraPrice += parsed.price();
        }
        if (map.containsKey("one-time-requirements")) {
            RequirementList parsed = parseRequirements(map.get("one-time-requirements"), where);
            for (KitRequirement requirement : parsed.requirements()) {
                requirements.add(requirement.oneTime()
                        ? requirement
                        : new KitRequirement(requirement.expression(), requirement.operator(),
                        requirement.expected(), true, requirement.message(), requirement.raw()));
            }
            extraPrice += parsed.price();
        }
        List<KitAction> claimActions = List.of();
        List<KitAction> errorActions = List.of();
        if (map.containsKey("actions")) {
            ActionLists parsed = parseActions(map.get("actions"), where);
            claimActions = parsed.claim();
            errorActions = parsed.error();
        }
        Map<KitDisplayState, KitDisplay> displays = Map.of();
        if (map.containsKey("display")) {
            displays = parseDisplays(map.get("display"), where, Map.of());
        }
        double totalPrice = price + extraPrice;
        if (!Double.isFinite(totalPrice)) {
            throw new IllegalArgumentException(PREFIX + where + " price is too large");
        }
        try {
            return new KitDefaults(cooldownSeconds, oneTime, permissionTemplate, autoArmor, autoOffhand,
                    dropOnFull, totalPrice, requirements, claimActions, errorActions, displays);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(PREFIX + ex.getMessage(), ex);
        }
    }

    private static String parsePermissionTemplate(Object value, String where, String fallback) {
        if (value == null) {
            return "";
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(PREFIX + where + " permission must be a permission node or empty");
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String example = trimmed.replace(KitDefaults.KIT_TOKEN, "kit");
        if (!PERMISSION_NODE.matcher(example).matches()) {
            throw new IllegalArgumentException(PREFIX + where + " permission '" + text
                    + "' must be a permission node like sparklee.kits.<kit> or empty");
        }
        return trimmed;
    }

    private static Map<String, KitDefinition> parseKits(Object raw, KitDefaults defaults) {
        Map<String, Object> map = asMap(raw, "kits");
        Map<String, KitDefinition> kits = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String id = entry.getKey();
            if (!KIT_ID.matcher(id).matches()) {
                throw new IllegalArgumentException(PREFIX + "kit id '" + id
                        + "' must use lowercase letters, digits, '_' or '-' (1-32 characters)");
            }
            if (RESERVED_IDS.contains(id)) {
                throw new IllegalArgumentException(
                        PREFIX + "kit id '" + id + "' is reserved for /kit subcommands");
            }
            if (entry.getValue() == null) {
                throw new IllegalArgumentException(
                        PREFIX + "kit '" + id + "' must be a section with name, icon, items and cooldown-seconds");
            }
            Map<String, Object> kit = asMap(entry.getValue(), "kit '" + id + "'");
            rejectUnknown(kit, KIT_KEYS, "kit '" + id + "'");
            String where = "kit '" + id + "'";

            String name = requireText(kit, "name", where);
            KitIcon icon = parseIcon(kit.get("icon"), where);
            if (!kit.containsKey("items")) {
                throw new IllegalArgumentException(PREFIX + where + " needs an items list");
            }
            List<KitItem> items = parseItems(kit.get("items"), where);

            List<String> commands = List.of();
            if (kit.containsKey("commands")) {
                commands = parseCommands(kit.get("commands"), where);
            }

            long cooldownSeconds = kit.containsKey("cooldown-seconds")
                    ? requireWhole(kit.get("cooldown-seconds"), where + " cooldown-seconds",
                    0, (int) MAX_COOLDOWN_SECONDS)
                    : defaults.cooldownSeconds();

            boolean oneTime = kit.containsKey("one-time")
                    ? requireBoolean(kit.get("one-time"), where + " one-time")
                    : defaults.oneTime();

            String permission;
            if (kit.containsKey("permission")) {
                permission = parseKitPermission(kit.get("permission"), where, id);
            } else {
                permission = defaults.resolvePermission(id);
            }

            int order = 0;
            if (kit.containsKey("order")) {
                order = requireWhole(kit.get("order"), where + " order", -1_000_000, 1_000_000);
            }

            Integer slot = null;
            if (kit.containsKey("slot")) {
                slot = requireWhole(kit.get("slot"), where + " slot", 0, MAX_KITS - 1);
            }

            String category = "default";
            if (kit.containsKey("category")) {
                Object value = kit.get("category");
                if (!(value instanceof String text) || text.isBlank()) {
                    throw new IllegalArgumentException(PREFIX + where + " category must be text");
                }
                category = text.trim().toLowerCase(Locale.ROOT);
            }

            boolean autoArmor = kit.containsKey("auto-armor")
                    ? requireBoolean(kit.get("auto-armor"), where + " auto-armor")
                    : defaults.autoArmor();
            boolean autoOffhand = kit.containsKey("auto-offhand")
                    ? requireBoolean(kit.get("auto-offhand"), where + " auto-offhand")
                    : defaults.autoOffhand();
            Boolean dropOnFull = kit.containsKey("drop-on-full")
                    ? Boolean.valueOf(requireBoolean(kit.get("drop-on-full"), where + " drop-on-full"))
                    : defaults.dropOnFull();
            double price = defaults.price();
            if (kit.containsKey("price")) {
                price = requireMoney(kit.get("price"), where + " price");
            }
            List<KitRequirement> requirements = new ArrayList<>();
            double extraPrice = 0d;
            if (kit.containsKey("requirements")) {
                RequirementList parsed = parseRequirements(kit.get("requirements"), where);
                requirements.addAll(parsed.requirements());
                extraPrice += parsed.price();
            } else if (!defaults.requirements().isEmpty()) {
                requirements.addAll(defaults.requirements());
            }
            if (kit.containsKey("one-time-requirements")) {
                RequirementList parsed = parseRequirements(kit.get("one-time-requirements"), where);
                for (KitRequirement requirement : parsed.requirements()) {
                    requirements.add(requirement.oneTime()
                            ? requirement
                            : new KitRequirement(requirement.expression(), requirement.operator(),
                            requirement.expected(), true, requirement.message(), requirement.raw()));
                }
                extraPrice += parsed.price();
            }
            double totalPrice = price + extraPrice;
            if (!Double.isFinite(totalPrice)) {
                throw new IllegalArgumentException(PREFIX + where + " price is too large");
            }

            List<KitAction> claimActions = defaults.claimActions();
            List<KitAction> errorActions = defaults.errorActions();
            if (kit.containsKey("actions")) {
                ActionLists parsed = parseActions(kit.get("actions"), where);
                claimActions = kitHasActionKey(kit.get("actions"), "claim")
                        ? parsed.claim() : defaults.claimActions();
                errorActions = kitHasActionKey(kit.get("actions"), "error")
                        ? parsed.error() : defaults.errorActions();
            }

            Map<KitDisplayState, KitDisplay> displays = new EnumMap<>(KitDisplayState.class);
            if (!defaults.displays().isEmpty()) {
                displays.putAll(defaults.displays());
            }
            if (kit.containsKey("display")) {
                displays.putAll(parseDisplays(kit.get("display"), where, Map.of()));
            }

            try {
                kits.put(id, new KitDefinition(
                        id, name, icon, items, commands, cooldownSeconds, oneTime, permission, order, slot,
                        category, autoArmor, autoOffhand, dropOnFull, totalPrice, requirements,
                        claimActions, errorActions, displays));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(PREFIX + ex.getMessage(), ex);
            }
        }
        return kits;
    }

    private static boolean kitHasActionKey(Object raw, String key) {
        if (!(raw instanceof Map<?, ?> map)) {
            return false;
        }
        for (Object candidate : map.keySet()) {
            if (key.equals(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static String parseKitPermission(Object value, String where, String id) {
        if (value == null) {
            return "";
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return "";
            }
            if (!PERMISSION_NODE.matcher(trimmed).matches()) {
                throw new IllegalArgumentException(PREFIX + where + " permission '" + text
                        + "' must be a permission node like sparklee.kits." + id + " or empty");
            }
            return trimmed;
        }
        throw new IllegalArgumentException(PREFIX + where + " permission must be a permission node or empty");
    }

    private static KitIcon parseIcon(Object raw, String kitWhere) {
        String where = kitWhere + " icon";
        if (raw == null) {
            throw new IllegalArgumentException(
                    PREFIX + where + " is required (material, optional name and lore)");
        }
        if (raw instanceof String text) {
            return new KitIcon(requireMaterial(text, where), null, List.of());
        }
        Map<String, Object> icon = asMap(raw, where);
        rejectUnknown(icon, ICON_KEYS, where);
        if (!icon.containsKey("material")) {
            throw new IllegalArgumentException(PREFIX + where + " needs a material");
        }
        Material material = requireMaterial(icon.get("material"), where);
        String name = null;
        if (icon.containsKey("name")) {
            name = requireText(icon, "name", where);
        }
        List<String> lore = List.of();
        if (icon.containsKey("lore")) {
            lore = requireTextList(icon.get("lore"), where + " lore", true);
        }
        return new KitIcon(material, name, lore);
    }

    private static List<KitItem> parseItems(Object raw, String kitWhere) {
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(
                    PREFIX + kitWhere + " items must be a non-empty list of item sections");
        }
        if (list.isEmpty()) {
            throw new IllegalArgumentException(PREFIX + kitWhere + " items must not be empty");
        }
        List<KitItem> items = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            String where = kitWhere + " item " + (i + 1);
            Object value = list.get(i);
            if (value == null) {
                throw new IllegalArgumentException(PREFIX + where + " must be a section with a material");
            }
            Map<String, Object> item = asMap(value, where);
            rejectUnknown(item, ITEM_KEYS, where);
            if (!item.containsKey("material")) {
                throw new IllegalArgumentException(PREFIX + where + " needs a material");
            }
            Material material = requireMaterial(item.get("material"), where);

            int amount = 1;
            if (item.containsKey("amount")) {
                amount = requireWhole(item.get("amount"), where + " amount", 1, 64);
            }
            String name = null;
            if (item.containsKey("name")) {
                name = requireText(item, "name", where);
            }
            List<String> lore = List.of();
            if (item.containsKey("lore")) {
                lore = requireTextList(item.get("lore"), where + " lore", true);
            }
            Map<String, Integer> enchantments = Map.of();
            if (item.containsKey("enchantments")) {
                enchantments = parseEnchantments(item.get("enchantments"), where);
            }
            Integer damage = null;
            if (item.containsKey("damage")) {
                damage = requireWhole(item.get("damage"), where + " damage", 0, 1_000_000);
            }
            boolean unbreakable = false;
            if (item.containsKey("unbreakable")) {
                unbreakable = requireBoolean(item.get("unbreakable"), where + " unbreakable");
            }
            Integer customModelData = null;
            if (item.containsKey("custom-model-data")) {
                customModelData = requireWhole(item.get("custom-model-data"),
                        where + " custom-model-data", 0, Integer.MAX_VALUE);
            }
            boolean offhand = false;
            if (item.containsKey("offhand")) {
                offhand = requireBoolean(item.get("offhand"), where + " offhand");
            }
            Map<String, Object> itemData = null;
            if (item.containsKey("item")) {
                Object stored = item.get("item");
                if (!(stored instanceof Map<?, ?>)) {
                    throw new IllegalArgumentException(PREFIX + where + " item data must be a section");
                }
                try {
                    Map<String, Object> copy = asMap(stored, where + " item");
                    KitItemSerialization.deserialize(copy);
                    itemData = copy;
                } catch (IllegalArgumentException ex) {
                    String message = ex.getMessage() == null ? "invalid item data" : ex.getMessage();
                    if (message.startsWith(PREFIX)) {
                        throw ex;
                    }
                    throw new IllegalArgumentException(PREFIX + where + " " + message, ex);
                }
            }
            items.add(new KitItem(material, amount, name, lore, enchantments, damage, unbreakable,
                    customModelData, offhand, itemData));
        }
        return List.copyOf(items);
    }

    private static Map<String, Integer> parseEnchantments(Object raw, String where) {
        if (raw == null) {
            return Map.of();
        }
        Map<String, Object> map = asMap(raw, where + " enchantments");
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String key = entry.getKey().trim().toLowerCase(Locale.ROOT);
            if (key.startsWith("minecraft:")) {
                key = key.substring("minecraft:".length());
            }
            if (!ENCHANTMENT_KEY.matcher(key).matches() || !ENCHANTMENTS.contains(key)) {
                throw new IllegalArgumentException(
                        PREFIX + where + " has unknown enchantment '" + entry.getKey() + "'");
            }
            int level = requireWhole(entry.getValue(), where + " enchantments." + key, 1, 255);
            if (out.put(key, level) != null) {
                throw new IllegalArgumentException(
                        PREFIX + where + " lists enchantment '" + key + "' more than once");
            }
        }
        return out;
    }

    private static List<String> parseCommands(Object raw, String where) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(
                    PREFIX + where + " commands must be a list of console commands");
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Object value = list.get(i);
            String itemWhere = where + " command " + (i + 1);
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException(PREFIX + itemWhere + " must be text");
            }
            String command = text.trim();
            if (command.startsWith("/")) {
                command = command.substring(1).trim();
            }
            if (command.isEmpty()) {
                throw new IllegalArgumentException(PREFIX + itemWhere + " must not be blank");
            }
            if (command.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException(PREFIX + itemWhere + " must be a single line");
            }
            out.add(command);
        }
        return List.copyOf(out);
    }

    private record RequirementList(List<KitRequirement> requirements, double price) {
    }

    private static RequirementList parseRequirements(Object raw, String where) {
        if (raw == null) {
            return new RequirementList(List.of(), 0d);
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(
                    PREFIX + where + " requirements must be a list of comparisons or sections");
        }
        List<KitRequirement> out = new ArrayList<>();
        double price = 0d;
        for (int i = 0; i < list.size(); i++) {
            Object value = list.get(i);
            String itemWhere = where + " requirement " + (i + 1);
            if (value instanceof String text) {
                String trimmed = text.trim();
                String lower = trimmed.toLowerCase(Locale.ROOT);
                if (lower.startsWith("price:") || lower.startsWith("price ")) {
                    String amount = trimmed.substring(trimmed.indexOf(' ') + 1).trim();
                    if (lower.startsWith("price:")) {
                        amount = trimmed.substring("price:".length()).trim();
                    }
                    price += requireMoney(amount, itemWhere + " price");
                } else {
                    out.add(parseRequirementExpression(trimmed, itemWhere));
                }
            } else if (value instanceof Map<?, ?>) {
                Map<String, Object> map = asMap(value, itemWhere);
                rejectUnknown(map, REQUIREMENT_KEYS, itemWhere);
                String type = "placeholder";
                if (map.containsKey("type")) {
                    Object typeValue = map.get("type");
                    if (!(typeValue instanceof String typeText) || typeText.isBlank()) {
                        throw new IllegalArgumentException(PREFIX + itemWhere + " type must be text");
                    }
                    type = typeText.trim().toLowerCase(Locale.ROOT);
                }
                if (type.equals("price") || type.equals("money") || type.equals("economy")) {
                    Object amountValue = map.containsKey("amount") ? map.get("amount") : map.get("price");
                    if (amountValue == null) {
                        throw new IllegalArgumentException(PREFIX + itemWhere + " price requirement needs an amount");
                    }
                    price += requireMoney(amountValue, itemWhere + " amount");
                    continue;
                }
                if (!type.equals("placeholder")) {
                    throw new IllegalArgumentException(PREFIX + itemWhere
                            + " type must be 'placeholder' or 'price'");
                }
                Object expressionValue = map.containsKey("expression")
                        ? map.get("expression") : map.get("placeholder");
                if (!(expressionValue instanceof String expressionText) || expressionText.isBlank()) {
                    throw new IllegalArgumentException(PREFIX + itemWhere
                            + " needs an expression such as '%player_level% >= 10'");
                }
                String expression = expressionText.trim();
                String operator = null;
                String expected = null;
                if (map.containsKey("operator") || map.containsKey("value") || map.containsKey("expected")) {
                    Object operatorValue = map.get("operator");
                    if (!(operatorValue instanceof String operatorText) || operatorText.isBlank()) {
                        throw new IllegalArgumentException(PREFIX + itemWhere + " needs an operator");
                    }
                    operator = KitRequirement.normalizeOperator(operatorText);
                    Object expectedValue = map.containsKey("value") ? map.get("value") : map.get("expected");
                    if (expectedValue == null) {
                        throw new IllegalArgumentException(PREFIX + itemWhere + " needs a value");
                    }
                    expected = String.valueOf(expectedValue).trim();
                    validatePlaceholderToken(expression, itemWhere);
                } else {
                    Matcher matcher = COMPARISON.matcher(expression);
                    if (!matcher.matches()) {
                        throw new IllegalArgumentException(PREFIX + itemWhere
                                + " requirement '" + expression + "' must look like '%placeholder% >= value'");
                    }
                    expression = matcher.group(1).trim();
                    operator = matcher.group(2);
                    expected = matcher.group(3).trim();
                    validatePlaceholderToken(expression, itemWhere);
                }
                boolean oneTime = map.containsKey("one-time")
                        && requireBoolean(map.get("one-time"), itemWhere + " one-time");
                String message = null;
                if (map.containsKey("message") || map.containsKey("error")) {
                    Object messageValue = map.containsKey("message") ? map.get("message") : map.get("error");
                    if (messageValue != null) {
                        if (!(messageValue instanceof String messageText)) {
                            throw new IllegalArgumentException(PREFIX + itemWhere + " message must be text");
                        }
                        message = messageText.isBlank() ? null : messageText;
                    }
                }
                String rawText = KitRequirement.describe(expression, operator, expected);
                try {
                    out.add(new KitRequirement(expression, operator, expected, oneTime, message, rawText));
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException(PREFIX + itemWhere + ": " + ex.getMessage(), ex);
                }
            } else {
                throw new IllegalArgumentException(PREFIX + itemWhere + " must be text or a section");
            }
        }
        return new RequirementList(List.copyOf(out), price);
    }

    /** Parses a single requirement expression as typed in the edit GUI prompt. */
    static KitRequirement parseRequirementExpression(String input, String where) {
        if (input == null) {
            throw new IllegalArgumentException(PREFIX + where + " requirement must not be blank");
        }
        String text = input.trim();
        boolean oneTime = false;
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.startsWith("[one-time]")) {
            oneTime = true;
            text = text.substring("[one-time]".length()).trim();
        }
        Matcher matcher = COMPARISON.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(PREFIX + where
                    + " requirement '" + input + "' must look like '%player_level% >= 10'"
                    + " (prefix [one-time] for a one-time requirement)");
        }
        String expression = matcher.group(1).trim();
        String operator = matcher.group(2);
        String expected = matcher.group(3).trim();
        validatePlaceholderToken(expression, where);
        try {
            return new KitRequirement(expression, operator, expected, oneTime, null, text);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(PREFIX + where + ": " + ex.getMessage(), ex);
        }
    }

    private static void validatePlaceholderToken(String expression, String where) {
        if (!PLACEHOLDER_TOKEN.matcher(expression).matches()) {
            throw new IllegalArgumentException(PREFIX + where
                    + " requirement placeholder '" + expression + "' must look like %player_level%");
        }
    }

    private record ActionLists(List<KitAction> claim, List<KitAction> error) {
    }

    private static ActionLists parseActions(Object raw, String where) {
        if (raw == null) {
            return new ActionLists(List.of(), List.of());
        }
        Map<String, Object> map = asMap(raw, where + " actions");
        rejectUnknown(map, ACTIONS_KEYS, where + " actions");
        List<KitAction> claim = map.containsKey("claim")
                ? parseActionList(map.get("claim"), where + " claim") : List.of();
        List<KitAction> error = map.containsKey("error")
                ? parseActionList(map.get("error"), where + " error") : List.of();
        return new ActionLists(claim, error);
    }

    private static List<KitAction> parseActionList(Object raw, String where) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(PREFIX + where + " actions must be a list of sections");
        }
        List<KitAction> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Object value = list.get(i);
            String itemWhere = where + " action " + (i + 1);
            if (!(value instanceof Map<?, ?>)) {
                throw new IllegalArgumentException(PREFIX + itemWhere + " must be a section with a type");
            }
            Map<String, Object> map = asMap(value, itemWhere);
            rejectUnknown(map, ACTION_KEYS, itemWhere);
            Object typeValue = map.get("type");
            if (!(typeValue instanceof String typeText) || typeText.isBlank()) {
                throw new IllegalArgumentException(PREFIX + itemWhere + " needs a type");
            }
            KitAction.Type type = KitAction.Type.fromKey(typeText);
            if (type == null) {
                throw new IllegalArgumentException(PREFIX + itemWhere + " has unknown action type '" + typeText
                        + "' (expected console, player, message, sound, title or actionbar)");
            }
            out.add(parseActionMap(type, map, itemWhere));
        }
        return List.copyOf(out);
    }

    private static KitAction parseActionMap(KitAction.Type type, Map<String, Object> map, String where) {
        try {
            switch (type) {
                case CONSOLE, PLAYER -> {
                    String command = actionText(map, "command", where, true);
                    if (command.startsWith("/")) {
                        command = command.substring(1).trim();
                    }
                    if (command.isEmpty()) {
                        throw new IllegalArgumentException("command must not be blank");
                    }
                    if (command.chars().anyMatch(Character::isISOControl)) {
                        throw new IllegalArgumentException("command must be a single line");
                    }
                    return KitAction.command(type == KitAction.Type.CONSOLE, command);
                }
                case MESSAGE, ACTIONBAR -> {
                    String text = actionText(map, "text", where, true);
                    if (text.chars().anyMatch(Character::isISOControl)) {
                        throw new IllegalArgumentException("text must be a single line");
                    }
                    return type == KitAction.Type.MESSAGE ? KitAction.message(text) : KitAction.actionBar(text);
                }
                case SOUND -> {
                    String sound = actionText(map, "sound", where, true);
                    if (sound.chars().anyMatch(Character::isISOControl)) {
                        throw new IllegalArgumentException("sound must be a single line");
                    }
                    float volume = map.containsKey("volume")
                            ? requireFloat(map.get("volume"), where + " volume", 0f, 10f) : 1f;
                    float pitch = map.containsKey("pitch")
                            ? requireFloat(map.get("pitch"), where + " pitch", 0.5f, 2f) : 1f;
                    return KitAction.sound(sound, volume, pitch);
                }
                case TITLE -> {
                    String title = actionText(map, "title", where, true);
                    String subtitle = "";
                    if (map.containsKey("subtitle")) {
                        Object value = map.get("subtitle");
                        if (value != null && !(value instanceof String)) {
                            throw new IllegalArgumentException("subtitle must be text");
                        }
                        subtitle = value == null ? "" : (String) value;
                    }
                    if (title.chars().anyMatch(Character::isISOControl)
                            || subtitle.chars().anyMatch(Character::isISOControl)) {
                        throw new IllegalArgumentException("title must be a single line");
                    }
                    return KitAction.title(title, subtitle);
                }
                default -> throw new IllegalArgumentException("unsupported action type");
            }
        } catch (IllegalArgumentException ex) {
            if (ex.getMessage() != null && ex.getMessage().startsWith(PREFIX)) {
                throw ex;
            }
            throw new IllegalArgumentException(PREFIX + where + ": " + ex.getMessage(), ex);
        }
    }

    private static String actionText(Map<String, Object> map, String key, String where, boolean required) {
        Object value = map.get(key);
        if (value == null) {
            if (required) {
                throw new IllegalArgumentException("needs '" + key + "'");
            }
            return null;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(key + " must be text");
        }
        if (text.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return text.trim();
    }

    /** Parses a single action line from the edit GUI prompt: {@code <claim|error> <type> <value>}. */
    static KitAction parseActionInput(String kind, String typeText, String value, String where) {
        if (kind == null || !(kind.equalsIgnoreCase("claim") || kind.equalsIgnoreCase("error"))) {
            throw new IllegalArgumentException(PREFIX + where + " action target must be 'claim' or 'error'");
        }
        KitAction.Type type = KitAction.Type.fromKey(typeText);
        if (type == null) {
            throw new IllegalArgumentException(PREFIX + where + " unknown action type '" + typeText + "'");
        }
        String text = value == null ? "" : value.trim();
        if (text.isEmpty() || text.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(PREFIX + where + " action value must be a non-blank single line");
        }
        try {
            return switch (type) {
                case CONSOLE, PLAYER -> {
                    String command = text.startsWith("/") ? text.substring(1).trim() : text;
                    if (command.isEmpty()) {
                        throw new IllegalArgumentException("command must not be blank");
                    }
                    yield KitAction.command(type == KitAction.Type.CONSOLE, command);
                }
                case MESSAGE -> KitAction.message(text);
                case ACTIONBAR -> KitAction.actionBar(text);
                case SOUND -> {
                    String[] parts = text.split("\\s+");
                    String sound = parts[0];
                    float volume = parts.length > 1 ? parseFloatToken(parts[1], "volume", where) : 1f;
                    float pitch = parts.length > 2 ? parseFloatToken(parts[2], "pitch", where) : 1f;
                    if (parts.length > 3) {
                        throw new IllegalArgumentException("sound input accepts sound [volume] [pitch]");
                    }
                    yield KitAction.sound(sound, volume, pitch);
                }
                case TITLE -> {
                    int split = text.indexOf('|');
                    if (split < 0) {
                        yield KitAction.title(text, "");
                    }
                    String title = text.substring(0, split).trim();
                    String subtitle = text.substring(split + 1).trim();
                    if (title.isEmpty()) {
                        throw new IllegalArgumentException("title must not be blank before '|'");
                    }
                    yield KitAction.title(title, subtitle);
                }
            };
        } catch (IllegalArgumentException ex) {
            if (ex.getMessage() != null && ex.getMessage().startsWith(PREFIX)) {
                throw ex;
            }
            throw new IllegalArgumentException(PREFIX + where + ": " + ex.getMessage(), ex);
        }
    }

    private static float parseFloatToken(String token, String what, String where) {
        try {
            return Float.parseFloat(token);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(PREFIX + where + " sound " + what + " must be a number");
        }
    }

    private static Map<KitDisplayState, KitDisplay> parseDisplays(
            Object raw, String where, Map<KitDisplayState, KitDisplay> base) {
        Map<String, Object> map = asMap(raw, where + " display");
        Map<KitDisplayState, KitDisplay> out = new EnumMap<>(KitDisplayState.class);
        if (base != null) {
            out.putAll(base);
        }
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            KitDisplayState state = KitDisplayState.fromKey(entry.getKey());
            if (state == null) {
                throw new IllegalArgumentException(PREFIX + where + " unknown display state '" + entry.getKey()
                        + "' (expected default, no-permission, cooldown, one-time-claimed,"
                        + " one-time-requirements)");
            }
            String stateWhere = where + " display." + state.configKey();
            Object value = entry.getValue();
            if (value == null) {
                throw new IllegalArgumentException(PREFIX + stateWhere + " must be a material or a section");
            }
            if (value instanceof String text) {
                out.put(state, new KitDisplay(requireMaterial(text, stateWhere), null, List.of(), null));
                continue;
            }
            Map<String, Object> section = asMap(value, stateWhere);
            rejectUnknown(section, DISPLAY_KEYS, stateWhere);
            if (!section.containsKey("material")) {
                throw new IllegalArgumentException(PREFIX + stateWhere + " needs a material");
            }
            Material material = requireMaterial(section.get("material"), stateWhere);
            String name = meansAbsent(section, "name") ? null : requireText(section, "name", stateWhere);
            List<String> lore = meansAbsent(section, "lore")
                    ? List.of() : requireTextList(section.get("lore"), stateWhere + " lore", true);
            String status = null;
            if (section.containsKey("status") && section.get("status") != null) {
                if (!(section.get("status") instanceof String text)) {
                    throw new IllegalArgumentException(PREFIX + stateWhere + " status must be text");
                }
                status = text;
            }
            out.put(state, new KitDisplay(material, name, lore, status));
        }
        return out;
    }

    private static boolean meansAbsent(Map<String, Object> map, String key) {
        return !map.containsKey(key) || map.get(key) == null;
    }

    // ---- edit helpers ----------------------------------------------------

    /** Validates a kit id typed as a command argument. */
    public static boolean validKitId(String id) {
        return id != null && KIT_ID.matcher(id).matches() && !RESERVED_IDS.contains(id);
    }

    /** Validates a kit id for creation even when it resembles a non-reserved subcommand? */
    public static boolean validNewKitId(String id) {
        return id != null && KIT_ID.matcher(id).matches() && !RESERVED_IDS.contains(id);
    }

    // ---- helpers --------------------------------------------------------

    private static Map<String, Object> asMap(Object raw, String where) {
        if (raw instanceof ConfigurationSection section) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (String key : section.getKeys(false)) {
                out.put(key, section.get(key));
            }
            return out;
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException(
                            PREFIX + where + " has a non-text key '" + entry.getKey() + "'");
                }
                out.put(key, entry.getValue());
            }
            return out;
        }
        throw new IllegalArgumentException(PREFIX + where + " must be a section");
    }

    private static void rejectUnknown(Map<String, Object> map, Set<String> allowed, String where) {
        for (String key : map.keySet()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException(
                        PREFIX + "unknown option '" + key + "' in " + where);
            }
        }
    }

    private static String requireText(Map<String, Object> map, String key, String where) {
        Object value = map.get(key);
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(PREFIX + where + " " + key + " must be text");
        }
        if (text.isBlank()) {
            throw new IllegalArgumentException(PREFIX + where + " " + key + " must not be blank");
        }
        return text;
    }

    private static Material requireMaterial(Object value, String where) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(PREFIX + where + " material must be a material name");
        }
        Material material = Material.matchMaterial(text.trim(), false);
        // Air checks and isItem() consult the server item registry; enum-level
        // checks keep config validation headless. BukkitKitItemFactory performs
        // the final isItem() check on the server when the module enables.
        if (material == null || material.isLegacy() || isAir(material)) {
            throw new IllegalArgumentException(
                    PREFIX + where + " material '" + text + "' is not a valid item material");
        }
        return material;
    }

    private static boolean isAir(Material material) {
        return material.name().equals("AIR") || material.name().endsWith("_AIR");
    }

    private static List<String> requireTextList(Object raw, String where, boolean allowBlank) {
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(PREFIX + where + " must be a list of text lines");
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Object value = list.get(i);
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException(PREFIX + where + " line " + (i + 1) + " must be text");
            }
            if (!allowBlank && text.isBlank()) {
                throw new IllegalArgumentException(PREFIX + where + " line " + (i + 1) + " must not be blank");
            }
            out.add(text);
        }
        return List.copyOf(out);
    }

    private static int requireWhole(Object value, String what, int min, int max) {
        if (value instanceof Number number) {
            double raw = number.doubleValue();
            if (Double.isFinite(raw) && raw == Math.rint(raw) && raw >= min && raw <= max) {
                return (int) raw;
            }
        }
        throw new IllegalArgumentException(String.format(Locale.ROOT,
                PREFIX + "%s must be a whole number between %d and %d", what, min, max));
    }

    private static double requireMoney(Object value, String what) {
        double amount;
        if (value instanceof Number number) {
            amount = number.doubleValue();
        } else if (value instanceof String text) {
            try {
                amount = Double.parseDouble(text.trim());
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException(PREFIX + what + " must be a number zero or greater");
            }
        } else {
            throw new IllegalArgumentException(PREFIX + what + " must be a number zero or greater");
        }
        if (!Double.isFinite(amount) || amount < 0d || amount > 1_000_000_000_000d) {
            throw new IllegalArgumentException(PREFIX + what + " must be a number between 0 and 1000000000000");
        }
        return amount;
    }

    private static float requireFloat(Object value, String what, float min, float max) {
        double raw;
        if (value instanceof Number number) {
            raw = number.doubleValue();
        } else {
            throw new IllegalArgumentException(PREFIX + what + " must be a number between " + min + " and " + max);
        }
        if (!Double.isFinite(raw) || raw < min || raw > max) {
            throw new IllegalArgumentException(PREFIX + what + " must be a number between " + min + " and " + max);
        }
        return (float) raw;
    }

    private static boolean requireBoolean(Object value, String what) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        throw new IllegalArgumentException(PREFIX + what + " must be true or false");
    }
}
