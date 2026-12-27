package dev.sparklee.core.module.modules.kits;

import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.inventory.ItemStack;

/**
 * Serializes a full {@link ItemStack} into a plain map (including the
 * {@code ==} configuration-serialization type key) so captured kit items keep
 * all metadata: enchantments, display name, lore, unbreakable flag, custom
 * model data, persistent data / NBT, attributes, trim and so on. Works with
 * any registered configuration-serializable item class, including the test
 * stub used by headless unit tests.
 */
public final class KitItemSerialization {

    private KitItemSerialization() {
    }

    public static Map<String, Object> serialize(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            throw new IllegalArgumentException("captured item must not be empty");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("==", alias(stack));
        Map<String, Object> serialized = stack.serialize();
        if (serialized != null) {
            out.putAll(serialized);
        }
        return out;
    }

    public static ItemStack deserialize(Map<?, ?> raw) {
        if (raw == null) {
            throw new IllegalArgumentException("item data must be a section");
        }
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("item data has a non-text key '" + entry.getKey() + "'");
            }
            map.put(key, entry.getValue());
        }
        Object marker = map.get(ConfigurationSerialization.SERIALIZED_TYPE_KEY);
        if (!(marker instanceof String alias) || alias.isBlank()) {
            throw new IllegalArgumentException("item data is missing its serialized type ('==')");
        }
        // YAML loading leaves nested configuration sections as plain maps; turn
        // them back into serialized objects before restoring the item stack.
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!ConfigurationSerialization.SERIALIZED_TYPE_KEY.equals(entry.getKey())) {
                entry.setValue(normalizeNested(entry.getValue()));
            }
        }
        try {
            Object restored = ConfigurationSerialization.deserializeObject(map);
            if (restored instanceof ItemStack stack) {
                return stack;
            }
            throw new IllegalArgumentException("item data did not deserialize to an item stack");
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (RuntimeException | LinkageError ex) {
            throw new IllegalArgumentException("item data could not be deserialized: " + ex.getMessage(), ex);
        }
    }

    public static ItemStack restore(Map<String, Object> itemData) {
        return deserialize(itemData).clone();
    }

    private static Object normalizeNested(Object value) {
        if (value instanceof Map<?, ?> nested) {
            if (nested.get(ConfigurationSerialization.SERIALIZED_TYPE_KEY) instanceof String alias
                    && !alias.isBlank()) {
                Map<String, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : nested.entrySet()) {
                    copy.put(String.valueOf(entry.getKey()), normalizeNested(entry.getValue()));
                }
                return ConfigurationSerialization.deserializeObject(copy);
            }
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : nested.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), normalizeNested(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof java.util.List<?> list) {
            java.util.List<Object> copy = new java.util.ArrayList<>(list.size());
            for (Object element : list) {
                copy.add(normalizeNested(element));
            }
            return copy;
        }
        return value;
    }

    private static String alias(ItemStack stack) {
        Class<?> type = stack.getClass();
        if (type == ItemStack.class || type.getName().startsWith("org.bukkit.craftbukkit")
                || type.getName().startsWith("io.papermc.paper")) {
            String alias = ConfigurationSerialization.getAlias(ItemStack.class);
            return alias == null ? ItemStack.class.getName() : alias;
        }
        if (stack instanceof org.bukkit.configuration.serialization.ConfigurationSerializable serializable) {
            @SuppressWarnings("unchecked")
            Class<? extends org.bukkit.configuration.serialization.ConfigurationSerializable> registered =
                    (Class<? extends org.bukkit.configuration.serialization.ConfigurationSerializable>)
                            serializable.getClass();
            String alias = ConfigurationSerialization.getAlias(registered);
            if (alias != null) {
                return alias;
            }
            return registered.getName();
        }
        String alias = ConfigurationSerialization.getAlias(ItemStack.class);
        return alias == null ? ItemStack.class.getName() : alias;
    }
}
