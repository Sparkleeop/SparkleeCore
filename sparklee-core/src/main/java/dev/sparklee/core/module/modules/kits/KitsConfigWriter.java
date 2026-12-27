package dev.sparklee.core.module.modules.kits;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

/**
 * Serializes the full kits configuration back to {@code features/kits.yml}
 * atomically: the YAML is written to a temporary file in the same folder,
 * flushed, then moved over the target with an atomic replace when the file
 * system supports it. On any failure the temporary file is removed and the
 * previous configuration stays untouched.
 */
public final class KitsConfigWriter {

    private KitsConfigWriter() {
    }

    /** Writes {@code config}, preserving top-level keys from the existing file. */
    public static void write(Path configFile, KitsConfig config) throws IOException {
        Path parent = configFile.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        if (Files.exists(configFile)) {
            String source = Files.readString(configFile, StandardCharsets.UTF_8);
            if (!source.isBlank()) {
                Map<String, Object> existing;
                try {
                    existing = KitsConfig.parseRoot(source);
                } catch (IllegalArgumentException ex) {
                    throw new IOException("existing " + configFile.getFileName() + " is not valid: "
                            + ex.getMessage(), ex);
                }
                for (Map.Entry<String, Object> entry : existing.entrySet()) {
                    if (!entry.getKey().equals("kits")) {
                        root.put(entry.getKey(), entry.getValue());
                    }
                }
            }
        }
        Map<String, Object> kits = new LinkedHashMap<>();
        for (KitDefinition kit : config.kits().values()) {
            kits.put(kit.id(), kitToMap(kit));
        }
        root.put("kits", kits);

        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setIndicatorIndent(0);
        options.setPrettyFlow(true);
        options.setSplitLines(false);
        options.setAllowUnicode(true);
        String dump = new Yaml(options).dump(root);

        Path temp = Files.createTempFile(parent, configFile.getFileName().toString() + ".", ".tmp");
        try {
            byte[] bytes = dump.getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(temp,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            try {
                Files.move(temp, configFile,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, configFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Full YAML map for one kit, matching the schema read by {@link KitsConfig}. */
    public static Map<String, Object> kitToMap(KitDefinition kit) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", kit.name());
        Map<String, Object> icon = new LinkedHashMap<>();
        icon.put("material", kit.icon().material().name());
        if (kit.icon().name() != null) {
            icon.put("name", kit.icon().name());
        }
        if (!kit.icon().lore().isEmpty()) {
            icon.put("lore", new ArrayList<>(kit.icon().lore()));
        }
        out.put("icon", icon);

        List<Map<String, Object>> items = new ArrayList<>();
        for (KitItem item : kit.items()) {
            items.add(itemToMap(item));
        }
        out.put("items", items);
        if (!kit.commands().isEmpty()) {
            out.put("commands", new ArrayList<>(kit.commands()));
        }
        out.put("cooldown-seconds", kit.cooldownSeconds());
        out.put("one-time", kit.oneTime());
        out.put("permission", kit.permission());
        if (kit.order() != 0) {
            out.put("order", kit.order());
        }
        if (kit.slot() != null) {
            out.put("slot", kit.slot());
        }
        if (!kit.category().equals("default")) {
            out.put("category", kit.category());
        }
        if (kit.autoArmor()) {
            out.put("auto-armor", true);
        }
        if (kit.autoOffhand()) {
            out.put("auto-offhand", true);
        }
        if (kit.dropOnFull() != null) {
            out.put("drop-on-full", kit.dropOnFull());
        }
        if (kit.price() > 0d) {
            out.put("price", kit.price());
        }
        List<Map<String, Object>> requirements = new ArrayList<>();
        for (KitRequirement requirement : kit.requirements()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("type", "placeholder");
            entry.put("expression", requirement.expression());
            entry.put("operator", requirement.operator());
            entry.put("value", requirement.expected());
            if (requirement.oneTime()) {
                entry.put("one-time", true);
            }
            if (requirement.message() != null) {
                entry.put("message", requirement.message());
            }
            requirements.add(entry);
        }
        out.put("requirements", requirements);
        Map<String, Object> actions = new LinkedHashMap<>();
        actions.put("claim", actionList(kit.claimActions()));
        actions.put("error", actionList(kit.errorActions()));
        out.put("actions", actions);
        if (!kit.displays().isEmpty()) {
            Map<String, Object> displays = new LinkedHashMap<>();
            for (Map.Entry<KitDisplayState, KitDisplay> entry : kit.displays().entrySet()) {
                KitDisplay display = entry.getValue();
                Map<String, Object> state = new LinkedHashMap<>();
                state.put("material", display.material().name());
                if (display.name() != null) {
                    state.put("name", display.name());
                }
                if (!display.lore().isEmpty()) {
                    state.put("lore", new ArrayList<>(display.lore()));
                }
                if (display.status() != null) {
                    state.put("status", display.status());
                }
                displays.put(entry.getKey().configKey(), state);
            }
            out.put("display", displays);
        }
        return out;
    }

    private static Map<String, Object> itemToMap(KitItem item) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("material", item.material().name());
        out.put("amount", item.amount());
        if (item.name() != null) {
            out.put("name", item.name());
        }
        if (!item.lore().isEmpty()) {
            out.put("lore", new ArrayList<>(item.lore()));
        }
        if (!item.enchantments().isEmpty()) {
            out.put("enchantments", new LinkedHashMap<>(item.enchantments()));
        }
        if (item.damage() != null) {
            out.put("damage", item.damage());
        }
        if (item.unbreakable()) {
            out.put("unbreakable", true);
        }
        if (item.customModelData() != null) {
            out.put("custom-model-data", item.customModelData());
        }
        if (item.offhand()) {
            out.put("offhand", true);
        }
        if (item.hasCapturedItem()) {
            out.put("item", plain(item.itemData()));
        }
        return out;
    }

    private static List<Map<String, Object>> actionList(List<KitAction> actions) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (KitAction action : actions) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("type", action.type().configKey());
            switch (action.type()) {
                case CONSOLE, PLAYER -> entry.put("command", action.value());
                case MESSAGE, ACTIONBAR -> entry.put("text", action.value());
                case SOUND -> {
                    entry.put("sound", action.value());
                    entry.put("volume", action.volume());
                    entry.put("pitch", action.pitch());
                }
                case TITLE -> {
                    entry.put("title", action.value());
                    if (!action.subtitle().isEmpty()) {
                        entry.put("subtitle", action.subtitle());
                    }
                }
            }
            out.add(entry);
        }
        return out;
    }

    /** Converts nested maps/lists into plain YAML-friendly containers with string keys. */
    static Object plain(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), plain(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object element : list) {
                copy.add(plain(element));
            }
            return copy;
        }
        if (value instanceof byte[] bytes) {
            List<Object> copy = new ArrayList<>(bytes.length);
            for (byte b : bytes) {
                copy.add((int) b);
            }
            return copy;
        }
        if (value instanceof Object[] array) {
            List<Object> copy = new ArrayList<>(array.length);
            for (Object element : array) {
                copy.add(plain(element));
            }
            return copy;
        }
        return value;
    }
}
