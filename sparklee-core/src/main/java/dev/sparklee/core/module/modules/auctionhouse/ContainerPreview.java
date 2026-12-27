package dev.sparklee.core.module.modules.auctionhouse;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

/** Encodes/decodes a container preview as Base64 YAML; only plain strings cross threads. */
public final class ContainerPreview {

    private static final String KEY = "items";

    private ContainerPreview() {
    }

    public static String encode(List<ItemStack> items) {
        List<ItemStack> stored = new ArrayList<>();
        if (items != null) {
            for (ItemStack item : items) {
                if (item != null && !item.isEmpty() && item.getAmount() > 0) {
                    stored.add(item);
                }
            }
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set(KEY, stored);
        return Base64.getEncoder().encodeToString(yaml.saveToString().getBytes(StandardCharsets.UTF_8));
    }

    public static List<ItemStack> decode(String data) {
        if (data == null || data.isBlank()) {
            return List.of();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            byte[] bytes = Base64.getDecoder().decode(data);
            yaml.loadFromString(new String(bytes, StandardCharsets.UTF_8));
        } catch (InvalidConfigurationException | RuntimeException ex) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>();
        List<?> raw = yaml.getList(KEY);
        if (raw != null) {
            for (Object value : raw) {
                if (value instanceof ItemStack stack && stack != null && !stack.isEmpty() && stack.getAmount() > 0) {
                    out.add(stack);
                }
            }
        }
        return List.copyOf(out);
    }
}
