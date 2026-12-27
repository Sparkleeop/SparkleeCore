package dev.sparklee.core.module.modules.shop;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** Loads and strictly validates {@code shops/*.yml}, generating bundled defaults on first use. */
public final class ShopLoader {

    public static final List<String> DEFAULT_SHOPS = List.of("blocks", "food", "farming", "ores", "redstone", "tools");
    private static final Set<String> SHOP_KEYS = Set.of(
            "id", "title", "icon", "slot", "size", "permission", "disabled-worlds", "disabled-gamemodes",
            "layout", "filler", "items");
    private static final Set<String> ITEM_KEYS = Set.of(
            "id", "page", "slot", "display", "product", "buy-price", "sell-price", "permission",
            "commands", "buy-cap", "sell-cap");
    private static final Set<String> SPEC_KEYS = Set.of(
            "material", "amount", "name", "lore", "enchantments", "damage", "unbreakable",
            "custom-model-data", "color");
    private static final Set<String> ICON_KEYS = Set.of("material", "name", "lore");

    private ShopLoader() {
    }

    /** Loads the shop folder, extracting defaults when the folder is missing or holds no shops. */
    public static ShopRegistry load(Path pluginFolder, ShopConfig config) throws IOException {
        Path folder = pluginFolder.resolve(config.shopsFolder()).normalize();
        if (!folder.startsWith(pluginFolder.normalize())) {
            throw new IllegalArgumentException("features/shop.yml: shops-folder escapes the plugin folder");
        }
        Files.createDirectories(folder);
        List<Path> files = listShopFiles(folder);
        if (files.isEmpty()) {
            for (String id : DEFAULT_SHOPS) {
                Path target = folder.resolve(id + ".yml");
                if (!Files.exists(target)) {
                    extractDefault(id, target);
                }
            }
            files = listShopFiles(folder);
        }
        List<ShopDefinition> shops = new ArrayList<>();
        int order = 0;
        for (Path file : files) {
            String fileName = file.getFileName().toString();
            String id = fileName.substring(0, fileName.length() - 4).toLowerCase(Locale.ROOT);
            if (!id.matches("[a-z0-9][a-z0-9_-]{0,31}")) {
                throw new IllegalArgumentException("shop file " + fileName
                        + ": name must use lowercase letters, digits, _ or - (max 32)");
            }
            String source = Files.readString(file, StandardCharsets.UTF_8);
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.loadFromString(source);
            } catch (InvalidConfigurationException | org.yaml.snakeyaml.error.YAMLException ex) {
                throw new IllegalArgumentException("shop file " + fileName + " is not valid YAML: " + ex.getMessage(), ex);
            }
            shops.add(parse(id, order++, yaml.getValues(false), config));
        }
        return new ShopRegistry(shops);
    }

    private static List<Path> listShopFiles(Path folder) throws IOException {
        try (Stream<Path> stream = Files.list(folder)) {
            return stream.filter(p -> Files.isRegularFile(p)
                            && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".yml"))
                    .sorted().toList();
        }
    }

    private static void extractDefault(String id, Path target) throws IOException {
        String resource = "/shops/" + id + ".yml";
        try (InputStream in = ShopLoader.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("bundled default shop resource " + resource + " is missing");
            }
            Files.write(target, in.readAllBytes());
        }
    }

    /** Parses one shop document; every error names the shop and offending key. */
    public static ShopDefinition parse(String id, int order, Map<String, Object> yaml, ShopConfig config) {
        String where = "shop '" + id + "'";
        rejectUnknown(yaml, SHOP_KEYS, where);
        if (yaml.containsKey("id")) {
            String declared = requireText(yaml.get("id"), where + " id").trim().toLowerCase(Locale.ROOT);
            if (!declared.equals(id)) {
                throw new IllegalArgumentException(where + ": declared id '" + declared + "' does not match file name");
            }
        }
        String title = yaml.containsKey("title") ? requireText(yaml.get("title"), where + " title") : "&6" + pretty(id);
        ShopIcon icon = parseIcon(yaml.get("icon"), Material.CHEST, where + " icon");
        Integer mainSlot = yaml.containsKey("slot") ? requireInt(yaml.get("slot"), where + " slot") : null;
        if (mainSlot != null && (mainSlot < 0 || mainSlot >= 54)) {
            throw new IllegalArgumentException(where + " slot must be between 0 and 53");
        }
        int size = yaml.containsKey("size") ? requireInt(yaml.get("size"), where + " size") : config.shopMenuSize();
        if (!ShopConfig.isValidMenuSize(size)) {
            throw new IllegalArgumentException(where + " size must be 27, 36, 45 or 54, was " + size);
        }
        String permission = yaml.containsKey("permission") ? requireText(yaml.get("permission"), where + " permission").trim() : "";
        Set<String> worlds = new LinkedHashSet<>(stringList(yaml.get("disabled-worlds"), where + " disabled-worlds"));
        Set<String> modes = new LinkedHashSet<>();
        for (String mode : stringList(yaml.get("disabled-gamemodes"), where + " disabled-gamemodes")) {
            try {
                modes.add(GameMode.valueOf(mode.trim().toUpperCase(Locale.ROOT)).name());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(where + ": unknown gamemode '" + mode + "'");
            }
        }
        MenuLayout layout = yaml.containsKey("layout")
                ? MenuLayout.parse(yaml.get("layout"), size, where + " layout")
                : MenuLayout.defaultShop(size);
        ShopIcon filler = parseIcon(yaml.get("filler"), Material.GRAY_STAINED_GLASS_PANE, where + " filler");

        Object itemsRaw = yaml.get("items");
        if (!(itemsRaw instanceof List<?> rawItems) || rawItems.isEmpty()) {
            throw new IllegalArgumentException(where + " items must be a non-empty list");
        }
        List<ShopItem> items = new ArrayList<>();
        int index = 0;
        for (Object raw : rawItems) {
            Map<String, Object> itemMap = asMap(raw, where + " items[" + index + "]");
            items.add(parseItem(id, itemMap, layout, index, where));
            index++;
        }
        Set<String> seenIds = new LinkedHashSet<>();
        Set<String> seenSlots = new LinkedHashSet<>();
        for (ShopItem item : items) {
            if (!seenIds.add(item.id())) {
                throw new IllegalArgumentException(where + " lists item '" + item.id() + "' twice");
            }
            if (!seenSlots.add(item.page() + ":" + item.slot())) {
                throw new IllegalArgumentException(where + " has two items in page " + item.page() + " slot " + item.slot());
            }
        }
        return new ShopDefinition(id, order, title, icon, mainSlot, size, permission, worlds, modes, layout, filler, items);
    }

    private static ShopItem parseItem(String shopId, Map<String, Object> s, MenuLayout layout, int index, String where) {
        String label = where + " items[" + index + "]";
        rejectUnknown(s, ITEM_KEYS, label);
        String id = s.containsKey("id") ? requireText(s.get("id"), label + " id").trim().toLowerCase(Locale.ROOT) : "item-" + index;
        if (!id.matches("[a-z0-9][a-z0-9_-]{0,31}")) {
            throw new IllegalArgumentException(label + " id '" + id + "' must use lowercase letters, digits, _ or -");
        }
        int page = s.containsKey("page") ? requireInt(s.get("page"), label + " page") : 1;
        if (page < 1) {
            throw new IllegalArgumentException(where + " item '" + id + "' page must be at least 1");
        }
        if (!s.containsKey("slot")) {
            throw new IllegalArgumentException(where + " item '" + id + "' needs a slot");
        }
        int slot = requireInt(s.get("slot"), label + " slot");
        if (slot < 0 || slot >= layout.size() || !layout.isItemSlot(slot)) {
            throw new IllegalArgumentException(where + " item '" + id + "' slot " + slot + " is not an item slot in the layout");
        }
        ItemSpec display = s.containsKey("display") ? parseSpec(s.get("display"), label + " display") : null;
        ItemSpec product;
        if (s.containsKey("product")) {
            product = parseSpec(s.get("product"), label + " product");
        } else if (display != null) {
            product = new ItemSpec(display.material(), display.amount(), null, List.of(),
                    Map.of(), null, false, display.customModelData(), null);
        } else {
            throw new IllegalArgumentException(where + " item '" + id + "' needs display and/or product");
        }
        if (display == null) {
            display = new ItemSpec(product.material(), product.amount(), null, List.of(),
                    Map.of(), null, false, product.customModelData(), null);
        }
        Double buy = s.containsKey("buy-price") ? ShopNumbers.parsePrice(s.get("buy-price"), where + " item '" + id + "' buy-price") : null;
        Double sell = s.containsKey("sell-price") ? ShopNumbers.parsePrice(s.get("sell-price"), where + " item '" + id + "' sell-price") : null;
        if (buy == null && sell == null) {
            throw new IllegalArgumentException(where + " item '" + id + "' needs buy-price and/or sell-price");
        }
        String permission = s.containsKey("permission") ? requireText(s.get("permission"), label + " permission").trim() : "";
        List<String> commands = stringList(s.get("commands"), label + " commands");
        for (String command : commands) {
            if (command.isBlank()) {
                throw new IllegalArgumentException(label + " commands must not contain blank lines");
            }
        }
        Integer buyCap = s.containsKey("buy-cap") ? requireInt(s.get("buy-cap"), label + " buy-cap") : null;
        Integer sellCap = s.containsKey("sell-cap") ? requireInt(s.get("sell-cap"), label + " sell-cap") : null;
        if (buyCap != null && buyCap < 1) {
            throw new IllegalArgumentException(label + " buy-cap must be at least 1");
        }
        if (sellCap != null && sellCap < 1) {
            throw new IllegalArgumentException(label + " sell-cap must be at least 1");
        }
        try {
            return new ShopItem(id, page, slot, display, product, buy, sell, permission, commands, buyCap, sellCap);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(where + ": " + ex.getMessage(), ex);
        }
    }

    private static ItemSpec parseSpec(Object raw, String where) {
        if (raw == null) {
            throw new IllegalArgumentException(where + " is required");
        }
        if (raw instanceof String text) {
            return ItemSpec.simple(requireMaterial(text, where), 1);
        }
        Map<String, Object> s = asMap(raw, where);
        rejectUnknown(s, SPEC_KEYS, where);
        Material material = requireMaterial(requireText(s.get("material"), where + " material"), where);
        int amount = s.containsKey("amount") ? requireInt(s.get("amount"), where + " amount") : 1;
        if (amount < 1 || amount > 64) {
            throw new IllegalArgumentException(where + " amount must be 1..64");
        }
        String name = s.containsKey("name") ? requireText(s.get("name"), where + " name") : null;
        List<String> lore = stringList(s.get("lore"), where + " lore");
        Map<String, Integer> enchants = new LinkedHashMap<>();
        if (s.containsKey("enchantments")) {
            Map<String, Object> e = asMap(s.get("enchantments"), where + " enchantments");
            for (Map.Entry<String, Object> entry : e.entrySet()) {
                String normalized = entry.getKey().trim().toLowerCase(Locale.ROOT);
                int level = requireInt(entry.getValue(), where + " enchantment " + entry.getKey());
                if (level < 1 || level > 255) {
                    throw new IllegalArgumentException(where + " enchantment " + entry.getKey() + " level must be 1..255");
                }
                if (normalized.isBlank() || normalized.contains(" ")) {
                    throw new IllegalArgumentException(where + " has invalid enchantment key '" + entry.getKey() + "'");
                }
                enchants.put(normalized, level);
            }
        }
        Integer damage = s.containsKey("damage") ? requireInt(s.get("damage"), where + " damage") : null;
        boolean unbreakable = s.containsKey("unbreakable") && requireBool(s.get("unbreakable"), where + " unbreakable");
        Integer custom = s.containsKey("custom-model-data") ? requireInt(s.get("custom-model-data"), where + " custom-model-data") : null;
        Integer color = s.containsKey("color") ? parseColor(s.get("color"), where + " color") : null;
        try {
            return new ItemSpec(material, amount, name, lore, enchants, damage, unbreakable, custom, color);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(where + ": " + ex.getMessage(), ex);
        }
    }

    private static Integer parseColor(Object raw, String where) {
        if (raw instanceof String text) {
            String hex = text.trim();
            if (hex.startsWith("#")) {
                hex = hex.substring(1);
            }
            if (hex.length() != 6) {
                throw new IllegalArgumentException(where + " must be #RRGGBB");
            }
            try {
                return Integer.parseInt(hex, 16);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException(where + " must be #RRGGBB");
            }
        }
        Integer rgb = raw instanceof Number n ? n.intValue() : null;
        if (rgb == null || rgb < 0 || rgb > 0xFFFFFF) {
            throw new IllegalArgumentException(where + " must be #RRGGBB");
        }
        return rgb;
    }

    private static ShopIcon parseIcon(Object raw, Material fallback, String where) {
        if (raw == null) {
            return ShopIcon.of(fallback);
        }
        if (raw instanceof String text) {
            return ShopIcon.of(requireMaterial(text, where));
        }
        Map<String, Object> s = asMap(raw, where);
        rejectUnknown(s, ICON_KEYS, where);
        Material material = s.containsKey("material")
                ? requireMaterial(requireText(s.get("material"), where + " material"), where)
                : fallback;
        String name = s.containsKey("name") ? requireString(s.get("name"), where + " name") : null;
        List<String> lore = stringList(s.get("lore"), where + " lore");
        return new ShopIcon(material, name, lore);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object raw, String where) {
        if (raw instanceof ConfigurationSection section) {
            return section.getValues(false);
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(where + " must be a section");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            out.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return out;
    }

    private static void rejectUnknown(Map<String, Object> section, Set<String> allowed, String where) {
        for (String key : section.keySet()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException(where + " has unknown key '" + key + "'");
            }
        }
    }

    private static String requireText(Object value, String where) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException(where + " must not be blank");
        }
        return text;
    }

    private static String requireString(Object value, String where) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(where + " must be text");
        }
        return text;
    }

    private static int requireInt(Object value, String where) {
        if (!(value instanceof Number n)) {
            throw new IllegalArgumentException(where + " must be a whole number");
        }
        double d = n.doubleValue();
        if (!Double.isFinite(d) || d != Math.rint(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(where + " must be a whole number");
        }
        return (int) d;
    }

    private static boolean requireBool(Object value, String where) {
        if (!(value instanceof Boolean b)) {
            throw new IllegalArgumentException(where + " must be true or false");
        }
        return b;
    }

    private static List<String> stringList(Object raw, String where) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(where + " must be a list");
        }
        List<String> out = new ArrayList<>();
        for (Object value : list) {
            if (!(value instanceof String s)) {
                throw new IllegalArgumentException(where + " entries must be text");
            }
            out.add(s);
        }
        return List.copyOf(out);
    }

    private static Material requireMaterial(String raw, String where) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(where + " material must not be blank");
        }
        Material material = Material.matchMaterial(raw.trim(), false);
        if (material == null || material.isLegacy() || ShopIcon.isAir(material)) {
            throw new IllegalArgumentException(where + " '" + raw + "' is not a valid item material");
        }
        return material;
    }

    private static String pretty(String id) {
        return id.replace('_', ' ').replace('-', ' ');
    }
}
