package dev.sparklee.core.module.modules.kits;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Loads and validates all {@code *.yml} menu files from the configured menus
 * folder (default {@code plugins/SparkleeCore/kits/}). On first use the folder
 * and a default {@code main.yml} are generated. Invalid menu files fail with a
 * clear path-prefixed reason, which fails only the kits module on enable and
 * keeps the previous state on reload.
 */
public final class KitsMenusLoader {

    public static final String DEFAULT_MAIN = """
            # Kit menu files live in plugins/SparkleeCore/kits/ (settings.menus-folder).
            # Every .yml file in that folder is one menu; extra menus make categories.
            # Items can be kit entries (kit: <id>) or buttons with actions:
            #   open-menu, prev-page, next-page, page, run-command, close, claim-kit, preview-kit.
            title: "&6Kits"
            size: 54
            filler:
              material: GRAY_STAINED_GLASS_PANE
              name: " "
            content-slots: [10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43]
            kits:
              category: ""
            items:
              - slot: 48
                material: ARROW
                name: "&ePrevious page"
                action: prev-page
              - slot: 49
                material: COMPASS
                name: "&ePage <page>/<pages>"
                action: none
              - slot: 50
                material: ARROW
                name: "&eNext page"
                action: next-page
            # More example static buttons (uncomment and edit):
            #   - slot: 45
            #     material: CHEST
            #     name: "&6Open VIP kits"
            #     action: open-menu
            #     menu: vip
            #   - slot: 50
            #     material: BARRIER
            #     name: "&cClose"
            #     action: close
            #   - slot: 51
            #     material: PAPER
            #     name: "&eRun a command"
            #     action: run-command
            #     run-as: player
            #     commands: ["say <player> opened the kit menu"]
            #   - slot: 52
            #     kit: starter
            #     action: preview-kit
            """;

    private static final Pattern MENU_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,47}");
    private static final Pattern PERMISSION_NODE = Pattern.compile("[A-Za-z0-9_.:-]+");
    private static final java.util.Set<String> MENU_KEYS = java.util.Set.of(
            "id", "title", "size", "filler", "content-slots", "kits", "items");
    private static final java.util.Set<String> FILLER_KEYS = java.util.Set.of("material", "name", "lore");
    private static final java.util.Set<String> KITS_KEYS = java.util.Set.of("category", "slots");
    private static final java.util.Set<String> ITEM_KEYS = java.util.Set.of(
            "slot", "kit", "material", "name", "lore", "action", "menu", "page", "commands", "run-as",
            "permission");

    private KitsMenusLoader() {
    }

    public static Path folder(Path pluginFolder, KitsConfig config) {
        return pluginFolder.resolve(config.settings().menusFolder());
    }

    /** Loads all menu files, generating the folder/default main menu when {@code createDefaults} is set. */
    public static KitMenus load(Path pluginFolder, KitsConfig config, boolean createDefaults) throws IOException {
        Path folder = folder(pluginFolder, config);
        String mainId = config.settings().mainMenu();
        if (!Files.isDirectory(folder)) {
            if (!createDefaults) {
                throw new IllegalArgumentException("kits menus folder " + folder + " does not exist");
            }
            Files.createDirectories(folder);
        }
        Path mainFile = folder.resolve(mainId + ".yml");
        if (!Files.exists(mainFile) && createDefaults) {
            try (Stream<Path> existing = Files.list(folder)) {
                boolean empty = existing.noneMatch(Files::isRegularFile);
                if (empty || mainId.equals("main")) {
                    Files.writeString(mainFile, DEFAULT_MAIN, StandardCharsets.UTF_8);
                }
            }
        }
        List<Path> files;
        try (Stream<Path> stream = Files.list(folder)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".yml"))
                    .sorted()
                    .toList();
        }
        if (files.isEmpty()) {
            throw new IllegalArgumentException("kits menus folder " + folder + " has no .yml menu files");
        }
        Map<String, KitMenuDefinition> raw = new LinkedHashMap<>();
        Map<String, List<KitMenuItem>> itemRefs = new LinkedHashMap<>();
        for (Path file : files) {
            String fileName = file.getFileName().toString();
            String defaultId = fileName.substring(0, fileName.length() - 4).toLowerCase(Locale.ROOT);
            String prefix = config.settings().menusFolder() + "/" + fileName + ": ";
            KitMenuDefinition menu = parseMenu(file, defaultId, prefix, config);
            if (raw.putIfAbsent(menu.id(), menu) != null) {
                throw new IllegalArgumentException(prefix + "duplicate menu id '" + menu.id() + "'");
            }
            itemRefs.put(menu.id(), menu.items());
        }
        // Validate cross-menu references after every file was read.
        for (Map.Entry<String, List<KitMenuItem>> entry : itemRefs.entrySet()) {
            String menuId = entry.getKey();
            for (KitMenuItem item : entry.getValue()) {
                if (item.action() == KitMenuItem.Action.OPEN_MENU) {
                    if (item.targetMenu() == null || !raw.containsKey(item.targetMenu())) {
                        throw new IllegalArgumentException(config.settings().menusFolder() + "/" + menuId
                                + ": item target menu '" + item.targetMenu() + "' is not defined");
                    }
                }
                if (item.action() == KitMenuItem.Action.PAGE && item.targetMenu() != null
                        && !raw.containsKey(item.targetMenu())) {
                    throw new IllegalArgumentException(config.settings().menusFolder() + "/" + menuId
                            + ": item target menu '" + item.targetMenu() + "' is not defined");
                }
            }
        }
        try {
            return new KitMenus(raw, mainId);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("kits menus: " + ex.getMessage(), ex);
        }
    }

    private static KitMenuDefinition parseMenu(Path file, String defaultId, String prefix, KitsConfig config)
            throws IOException {
        String source = Files.readString(file, StandardCharsets.UTF_8);
        Object loaded;
        if (source.isBlank()) {
            loaded = null;
        } else {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            try {
                loaded = new Yaml(new SafeConstructor(options)).load(source);
            } catch (YAMLException | ClassCastException ex) {
                throw new IllegalArgumentException(prefix + "not valid YAML: " + ex.getMessage(), ex);
            }
        }
        if (!(loaded instanceof Map<?, ?>)) {
            throw new IllegalArgumentException(prefix + "menu file must be a section with title and size");
        }
        Map<String, Object> root = asMap(loaded, prefix, "menu");
        rejectUnknown(root, MENU_KEYS, prefix, "menu");
        String id = defaultId;
        if (root.containsKey("id")) {
            if (!(root.get("id") instanceof String text) || !MENU_ID.matcher(text.trim().toLowerCase(Locale.ROOT)).matches()) {
                throw new IllegalArgumentException(prefix + "id must be a lowercase menu id");
            }
            id = text.trim().toLowerCase(Locale.ROOT);
            if (!id.equals(defaultId)) {
                throw new IllegalArgumentException(prefix + "id '" + id + "' must match file name '" + defaultId + "'");
            }
        }
        Object titleValue = root.get("title");
        if (!(titleValue instanceof String title) || title.isBlank()) {
            throw new IllegalArgumentException(prefix + "title must be non-blank text");
        }
        int size = 54;
        if (root.containsKey("size")) {
            Object value = root.get("size");
            if (!(value instanceof Number number) || number.doubleValue() != Math.rint(number.doubleValue())) {
                throw new IllegalArgumentException(prefix + "size must be 9, 18, 27, 36, 45 or 54");
            }
            size = number.intValue();
        }
        if (size < 9 || size > 54 || size % 9 != 0) {
            throw new IllegalArgumentException(prefix + "size must be 9, 18, 27, 36, 45 or 54");
        }
        KitDisplay filler = null;
        if (root.containsKey("filler") && root.get("filler") != null) {
            filler = parseFiller(root.get("filler"), prefix);
        }
        List<Integer> contentSlots = new ArrayList<>();
        String category = "";
        if (root.containsKey("content-slots")) {
            contentSlots.addAll(parseSlots(root.get("content-slots"), prefix + "content-slots", size));
        }
        if (root.containsKey("kits") && root.get("kits") != null) {
            Map<String, Object> kits = asMap(root.get("kits"), prefix, "kits");
            rejectUnknown(kits, KITS_KEYS, prefix, "kits");
            if (kits.containsKey("category")) {
                Object value = kits.get("category");
                if (value == null) {
                    category = "";
                } else if (value instanceof String text) {
                    category = text.trim().toLowerCase(Locale.ROOT);
                } else {
                    throw new IllegalArgumentException(prefix + "kits.category must be text");
                }
            }
            if (kits.containsKey("slots")) {
                if (root.containsKey("content-slots")) {
                    throw new IllegalArgumentException(prefix + "use either content-slots or kits.slots, not both");
                }
                contentSlots.addAll(parseSlots(kits.get("slots"), prefix + "kits.slots", size));
            }
        }
        if (root.containsKey("kits") && contentSlots.isEmpty() && !root.containsKey("content-slots")) {
            // A listed kit category without explicit slots uses the whole chest.
            for (int slot = 0; slot < size; slot++) {
                contentSlots.add(slot);
            }
        }
        List<KitMenuItem> items = new ArrayList<>();
        if (root.containsKey("items") && root.get("items") != null) {
            Object rawItems = root.get("items");
            if (!(rawItems instanceof List<?> list)) {
                throw new IllegalArgumentException(prefix + "items must be a list of sections");
            }
            for (int i = 0; i < list.size(); i++) {
                String itemWhere = "item " + (i + 1);
                if (!(list.get(i) instanceof Map<?, ?>)) {
                    throw new IllegalArgumentException(prefix + itemWhere + " must be a section");
                }
                Map<String, Object> item = asMap(list.get(i), prefix, itemWhere);
                rejectUnknown(item, ITEM_KEYS, prefix, itemWhere);
                Integer slot = item.containsKey("slot")
                        ? requireWhole(item.get("slot"), prefix + itemWhere + " slot", 0, size - 1) : null;
                String kitId = null;
                if (item.containsKey("kit")) {
                    Object kitValue = item.get("kit");
                    if (!(kitValue instanceof String text) || config.find(text).isEmpty()) {
                        throw new IllegalArgumentException(prefix + itemWhere + " references unknown kit '"
                                + kitValue + "'");
                    }
                    kitId = config.find(text).orElseThrow().id();
                    if (item.containsKey("material") || item.containsKey("name") || item.containsKey("lore")) {
                        throw new IllegalArgumentException(prefix + itemWhere
                                + " uses kit display settings and must not set material/name/lore");
                    }
                }
                String actionKey = item.containsKey("action") && item.get("action") != null
                        ? String.valueOf(item.get("action")) : null;
                KitMenuItem.Action action;
                if (actionKey == null) {
                    action = kitId != null ? KitMenuItem.Action.KIT : KitMenuItem.Action.NONE;
                } else {
                    action = KitMenuItem.Action.fromKey(actionKey);
                    if (action == null) {
                        throw new IllegalArgumentException(prefix + itemWhere + " has unknown action '"
                                + actionKey + "'");
                    }
                }
                KitIcon icon = null;
                if (kitId == null) {
                    if (!item.containsKey("material")) {
                        throw new IllegalArgumentException(prefix + itemWhere + " needs a material");
                    }
                    Material material = requireMaterial(item.get("material"), prefix + itemWhere);
                    String name = null;
                    if (item.containsKey("name") && item.get("name") != null) {
                        if (!(item.get("name") instanceof String text) || text.isBlank()) {
                            throw new IllegalArgumentException(prefix + itemWhere + " name must be non-blank text");
                        }
                        name = text;
                    }
                    List<String> lore = item.containsKey("lore") && item.get("lore") != null
                            ? textList(item.get("lore"), prefix + itemWhere + " lore") : List.of();
                    icon = new KitIcon(material, name, lore);
                    if (slot == null) {
                        throw new IllegalArgumentException(prefix + itemWhere + " needs a slot");
                    }
                }
                String targetMenu = null;
                if (item.containsKey("menu") && item.get("menu") != null) {
                    if (!(item.get("menu") instanceof String text) || text.isBlank()) {
                        throw new IllegalArgumentException(prefix + itemWhere + " menu must be a menu id");
                    }
                    targetMenu = text.trim().toLowerCase(Locale.ROOT);
                }
                Integer targetPage = null;
                if (item.containsKey("page") && item.get("page") != null) {
                    targetPage = requireWhole(item.get("page"), prefix + itemWhere + " page", 0, 100_000);
                }
                List<String> commands = List.of();
                if (item.containsKey("commands") && item.get("commands") != null) {
                    Object rawCommands = item.get("commands");
                    if (!(rawCommands instanceof List<?> commandList)) {
                        throw new IllegalArgumentException(prefix + itemWhere + " commands must be a list");
                    }
                    List<String> parsed = new ArrayList<>();
                    for (int c = 0; c < commandList.size(); c++) {
                        Object value = commandList.get(c);
                        if (!(value instanceof String text) || text.isBlank()) {
                            throw new IllegalArgumentException(prefix + itemWhere + " command " + (c + 1)
                                    + " must be non-blank text");
                        }
                        String command = text.trim();
                        if (command.startsWith("/")) {
                            command = command.substring(1).trim();
                        }
                        if (command.isEmpty() || command.chars().anyMatch(Character::isISOControl)) {
                            throw new IllegalArgumentException(prefix + itemWhere + " command " + (c + 1)
                                    + " must be a single non-blank line");
                        }
                        parsed.add(command);
                    }
                    commands = List.copyOf(parsed);
                }
                boolean runAsPlayer = true;
                if (item.containsKey("run-as") && item.get("run-as") != null) {
                    String runAs = String.valueOf(item.get("run-as")).trim().toLowerCase(Locale.ROOT);
                    if (runAs.equals("console")) {
                        runAsPlayer = false;
                    } else if (!runAs.equals("player")) {
                        throw new IllegalArgumentException(prefix + itemWhere + " run-as must be player or console");
                    }
                }
                String permission = "";
                if (item.containsKey("permission") && item.get("permission") != null) {
                    if (!(item.get("permission") instanceof String text)
                            || !PERMISSION_NODE.matcher(text.trim()).matches()) {
                        throw new IllegalArgumentException(prefix + itemWhere + " permission must be a permission node");
                    }
                    permission = text.trim();
                }
                validateAction(prefix, itemWhere, action, kitId, targetMenu, targetPage, commands);
                if (action == KitMenuItem.Action.RUN_COMMAND && commands.isEmpty()) {
                    throw new IllegalArgumentException(prefix + itemWhere + " run-command needs commands");
                }
                items.add(new KitMenuItem(slot, kitId, icon, action, targetMenu, targetPage, commands,
                        runAsPlayer, permission));
            }
        }
        try {
            return new KitMenuDefinition(id, title, size, filler, contentSlots, category, items);
        } catch (IllegalArgumentException ex) {
            String message = ex.getMessage() == null ? "invalid menu" : ex.getMessage();
            if (message.startsWith(prefix)) {
                throw ex;
            }
            throw new IllegalArgumentException(prefix + message, ex);
        }
    }

    private static void validateAction(
            String prefix,
            String where,
            KitMenuItem.Action action,
            String kitId,
            String targetMenu,
            Integer targetPage,
            List<String> commands) {
        switch (action) {
            case CLAIM, PREVIEW -> {
                if (kitId == null) {
                    throw new IllegalArgumentException(prefix + where + " " + action.name().toLowerCase(Locale.ROOT)
                            + " action needs a kit");
                }
            }
            case OPEN_MENU -> {
                if (targetMenu == null) {
                    throw new IllegalArgumentException(prefix + where + " open-menu action needs a menu");
                }
            }
            case PAGE -> {
                if (targetPage == null) {
                    throw new IllegalArgumentException(prefix + where + " page action needs a page number");
                }
            }
            case RUN_COMMAND -> {
                if (commands.isEmpty()) {
                    throw new IllegalArgumentException(prefix + where + " run-command action needs commands");
                }
            }
            default -> {
            }
        }
    }

    private static KitDisplay parseFiller(Object raw, String prefix) {
        if (raw instanceof String text) {
            return new KitDisplay(requireMaterial(text, prefix + "filler"), null, List.of(), null);
        }
        if (!(raw instanceof Map<?, ?>)) {
            throw new IllegalArgumentException(prefix + "filler must be a material or a section");
        }
        Map<String, Object> map;
        try {
            map = asMap(raw, prefix, "filler");
        } catch (IllegalArgumentException ex) {
            throw ex;
        }
        rejectUnknown(map, FILLER_KEYS, prefix, "filler");
        Material material = map.containsKey("material")
                ? requireMaterial(map.get("material"), prefix + "filler")
                : Material.GRAY_STAINED_GLASS_PANE;
        String name = null;
        if (map.containsKey("name") && map.get("name") != null) {
            if (!(map.get("name") instanceof String text)) {
                throw new IllegalArgumentException(prefix + "filler name must be text");
            }
            name = text;
        }
        List<String> lore = map.containsKey("lore") && map.get("lore") != null
                ? textList(map.get("lore"), prefix + "filler lore") : List.of();
        return new KitDisplay(material, name, lore, null);
    }

    private static List<Integer> parseSlots(Object raw, String where, int size) {
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(where + " must be a list of slot numbers");
        }
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Object value = list.get(i);
            int slot = requireWhole(value, where + " slot " + (i + 1), 0, size - 1);
            out.add(slot);
        }
        return out;
    }

    private static List<String> textList(Object raw, String where) {
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(where + " must be a list of text lines");
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof String text)) {
                throw new IllegalArgumentException(where + " line " + (i + 1) + " must be text");
            }
            out.add(text);
        }
        return List.copyOf(out);
    }

    private static Map<String, Object> asMap(Object raw, String prefix, String where) {
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException(prefix + where + " has a non-text key '" + entry.getKey() + "'");
                }
                out.put(key, entry.getValue());
            }
            return out;
        }
        if (raw instanceof ConfigurationSection section) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (String key : section.getKeys(false)) {
                out.put(key, section.get(key));
            }
            return out;
        }
        throw new IllegalArgumentException(prefix + where + " must be a section");
    }

    private static void rejectUnknown(Map<String, Object> map, java.util.Set<String> allowed,
            String prefix, String where) {
        for (String key : map.keySet()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException(prefix + "unknown option '" + key + "' in " + where);
            }
        }
    }

    private static int requireWhole(Object value, String what, int min, int max) {
        if (value instanceof Number number) {
            double raw = number.doubleValue();
            if (Double.isFinite(raw) && raw == Math.rint(raw) && raw >= min && raw <= max) {
                return (int) raw;
            }
        }
        throw new IllegalArgumentException(what + " must be a whole number between " + min + " and " + max);
    }

    private static Material requireMaterial(Object value, String where) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(where + " material must be a material name");
        }
        Material material = Material.matchMaterial(text.trim(), false);
        if (material == null || material.isLegacy() || material.name().equals("AIR")
                || material.name().endsWith("_AIR")) {
            throw new IllegalArgumentException(where + " material '" + text + "' is not a valid item material");
        }
        return material;
    }
}
