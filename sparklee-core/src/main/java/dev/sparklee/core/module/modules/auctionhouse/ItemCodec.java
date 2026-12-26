package dev.sparklee.core.module.modules.auctionhouse;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

/**
 * Serializes an {@link ItemStack} as Bukkit YAML wrapped in Base64.
 *
 * <p>Bukkit's YAML serializer keeps the full item data (amount, display name,
 * lore, enchantments, meta) so the decoded stack is the exact listed item.
 * Only the Base64 text crosses threads or touches the database.
 */
public final class ItemCodec {

    private static final String KEY = "item";

    private ItemCodec() {
    }

    /**
     * Encodes a non-empty item stack.
     *
     * @throws IllegalArgumentException for null, empty or invalid stacks
     */
    public static String encode(ItemStack item) {
        if (item == null) {
            throw new IllegalArgumentException("cannot list a null item");
        }
        if (item.isEmpty() || item.getAmount() <= 0) {
            throw new IllegalArgumentException("cannot list an empty item");
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set(KEY, item);
            String text = yaml.saveToString();
            return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("cannot serialize item: " + ex.getMessage(), ex);
        }
    }

    /**
     * Decodes Base64 Bukkit YAML back to an item stack.
     *
     * @throws IllegalArgumentException when the data is corrupt or not a non-empty item
     */
    public static ItemStack decode(String data) {
        Objects.requireNonNull(data, "data");
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("item data is not valid Base64", ex);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(new String(bytes, StandardCharsets.UTF_8));
        } catch (InvalidConfigurationException | RuntimeException ex) {
            throw new IllegalArgumentException("item data is not valid Bukkit YAML: " + ex.getMessage(), ex);
        }
        try {
            ItemStack item = yaml.getItemStack(KEY);
            if (item == null || item.isEmpty() || item.getAmount() <= 0) {
                throw new IllegalArgumentException("item data does not contain a non-empty item");
            }
            return item;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("cannot deserialize item: " + ex.getMessage(), ex);
        }
    }
}
