package dev.sparklee.core.module.modules.kits;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Kit definitions from {@code features/kits.yml}. The core owns the top-level
 * {@code enabled} key; this module owns {@code kits}. Missing {@code kits}
 * gets a short commented schema/default appended once, so no kit grants items
 * until an owner configures one.
 */
public record KitsConfig(Map<String, KitDefinition> kits) {

    /** One chest menu, so at most 54 kits (explicit slots included). */
    public static final int MAX_KITS = 54;
    public static final long MAX_COOLDOWN_SECONDS = 315_360_000L;
    public static final String PERMISSION_PREFIX = "sparklee.kits.";

    private static final String PREFIX = "features/kits.yml: ";
    private static final Pattern KIT_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Pattern PERMISSION_NODE = Pattern.compile("[A-Za-z0-9_.:-]+");
    private static final Pattern ENCHANTMENT_KEY = Pattern.compile("[a-z0-9_]+");
    private static final Pattern KITS_KEY = Pattern.compile("(?m)^[ ]*['\"]?kits['\"]?[ ]*:");

    private static final Set<String> TOP_KEYS = Set.of("enabled", "kits");
    private static final Set<String> KIT_KEYS = Set.of(
            "name", "icon", "items", "commands", "cooldown-seconds", "one-time", "permission", "order", "slot");
    private static final Set<String> ICON_KEYS = Set.of("material", "name", "lore");
    private static final Set<String> ITEM_KEYS = Set.of(
            "material", "amount", "name", "lore", "enchantments", "damage", "unbreakable", "custom-model-data");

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
            + "# Item options: amount (1-64), name, lore, enchantments, damage, unbreakable, custom-model-data.\n"
            + "kits: {}\n";

    public KitsConfig {
        Objects.requireNonNull(kits, "kits");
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

    /** Resolved menu slot per kit: explicit slots first, the rest fill remaining slots in order. */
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
        // Parse with SnakeYAML directly so explicit empty values such as
        // "permission:" or "somekit:" are not silently dropped by Bukkit's
        // YamlConfiguration before validation can see them.
        Object loaded;
        if (!source.isBlank()) {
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
        Map<String, Object> root;
        if (loaded == null) {
            root = Map.of();
        } else if (loaded instanceof Map<?, ?>) {
            root = asMap(loaded, "top level");
        } else {
            throw new IllegalArgumentException(PREFIX + "top level must be a section with 'enabled' and 'kits'");
        }

        for (String key : root.keySet()) {
            if (!TOP_KEYS.contains(key)) {
                throw new IllegalArgumentException(
                        PREFIX + "unknown key '" + key + "' (expected 'enabled' and 'kits')");
            }
        }

        boolean hasKitsKey = root.containsKey("kits") || KITS_KEY.matcher(source).find();
        Object raw = root.get("kits");
        Map<String, KitDefinition> parsed = raw == null ? new LinkedHashMap<>() : parseKits(raw);
        KitsConfig config;
        try {
            config = new KitsConfig(parsed);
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

    // ---- parsing --------------------------------------------------------

    private static Map<String, KitDefinition> parseKits(Object raw) {
        Map<String, Object> map = asMap(raw, "kits");
        Map<String, KitDefinition> kits = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String id = entry.getKey();
            if (!KIT_ID.matcher(id).matches()) {
                throw new IllegalArgumentException(PREFIX + "kit id '" + id
                        + "' must use lowercase letters, digits, '_' or '-' (1-32 characters)");
            }
            if (id.equals("reset") || id.equals("list")) {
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

            long cooldownSeconds = 0;
            if (kit.containsKey("cooldown-seconds")) {
                cooldownSeconds = requireWhole(kit.get("cooldown-seconds"),
                        where + " cooldown-seconds", 0, (int) MAX_COOLDOWN_SECONDS);
            }

            boolean oneTime = false;
            if (kit.containsKey("one-time")) {
                oneTime = requireBoolean(kit.get("one-time"), where + " one-time");
            }

            String permission = PERMISSION_PREFIX + id;
            if (kit.containsKey("permission")) {
                Object value = kit.get("permission");
                if (value == null) {
                    permission = "";
                } else if (value instanceof String text) {
                    String trimmed = text.trim();
                    if (trimmed.isEmpty()) {
                        permission = "";
                    } else if (!PERMISSION_NODE.matcher(trimmed).matches()) {
                        throw new IllegalArgumentException(PREFIX + where + " permission '" + text
                                + "' must be a permission node like sparklee.kits." + id + " or empty");
                    } else {
                        permission = trimmed;
                    }
                } else {
                    throw new IllegalArgumentException(
                            PREFIX + where + " permission must be a permission node or empty");
                }
            }

            int order = 0;
            if (kit.containsKey("order")) {
                order = requireWhole(kit.get("order"), where + " order", -1_000_000, 1_000_000);
            }

            Integer slot = null;
            if (kit.containsKey("slot")) {
                slot = requireWhole(kit.get("slot"), where + " slot", 0, MAX_KITS - 1);
            }

            try {
                kits.put(id, new KitDefinition(
                        id, name, icon, items, commands, cooldownSeconds, oneTime, permission, order, slot));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(PREFIX + ex.getMessage(), ex);
            }
        }
        return kits;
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
            items.add(new KitItem(material, amount, name, lore, enchantments, damage, unbreakable, customModelData));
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

    private static boolean requireBoolean(Object value, String what) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        throw new IllegalArgumentException(PREFIX + what + " must be true or false");
    }
}
