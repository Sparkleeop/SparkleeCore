package dev.sparklee.core.module.modules.auctionhouse;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Plain item metadata extracted on the player's entity thread: material,
 * display name, lore, enchantments, rarity, category and optional container
 * preview. Never retains live ItemStack/ItemMeta references.
 */
public record AuctionItemInfo(
        String material,
        String name,
        List<String> lore,
        Set<String> enchantments,
        List<ItemStack> previewItems,
        String category,
        int rarity) {

    public AuctionItemInfo {
        material = material == null ? "" : material;
        name = name == null ? "" : name;
        lore = lore == null ? List.of() : List.copyOf(lore);
        enchantments = enchantments == null ? Set.of() : Set.copyOf(enchantments);
        previewItems = previewItems == null ? List.of() : List.copyOf(previewItems);
        category = category == null ? AuctionListing.DEFAULT_CATEGORY : category;
    }

    public String previewData() {
        return previewItems.isEmpty() ? null : ContainerPreview.encode(previewItems);
    }

    /** Lowercase searchable index covering name, lore, material and enchantments. */
    public String searchText() {
        StringBuilder text = new StringBuilder();
        text.append(material.toLowerCase(Locale.ROOT)).append(' ')
                .append(name.toLowerCase(Locale.ROOT));
        for (String line : lore) {
            text.append(' ').append(line.toLowerCase(Locale.ROOT));
        }
        for (String enchant : enchantments) {
            text.append(' ').append(enchant.toLowerCase(Locale.ROOT));
        }
        return text.toString().trim();
    }

    /** Extracts metadata defensively; StubItem/headless items without meta are still accepted. */
    public static AuctionItemInfo inspect(
            ItemStack item, AuctionHouseConfig config, RawItem raw) {
        String material = "";
        String name = "";
        List<String> lore = new ArrayList<>();
        Set<String> enchants = new LinkedHashSet<>();
        try {
            if (item.getType() != null) {
                material = item.getType().name();
            }
        } catch (Throwable ignored) {
        }
        try {
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                if (material.isEmpty()) {
                    try {
                        if (meta instanceof BlockStateMeta bsm) {
                            BlockState state = bsm.getBlockState();
                            if (state != null && state.getType() != null) {
                                material = state.getType().name();
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    if (meta.hasDisplayName()) {
                        Component display = meta.displayName();
                        if (display != null) {
                            name = PlainTextComponentSerializer.plainText().serialize(display);
                        }
                    }
                } catch (Throwable ignored) {
                }
                try {
                    List<Component> components = meta.lore();
                    if (components != null) {
                        for (Component line : components) {
                            if (line != null) {
                                lore.add(PlainTextComponentSerializer.plainText().serialize(line));
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                try {
                    for (var entry : meta.getEnchants().entrySet()) {
                        enchants.add(enchantKey(entry.getKey()));
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        List<ItemStack> preview = new ArrayList<>();
        try {
            ItemMeta meta = item.getItemMeta();
            if (meta instanceof BlockStateMeta bsm && bsm.hasBlockState()) {
                BlockState state = bsm.getBlockState();
                if (state instanceof Container container) {
                    ItemStack[] contents = container.getInventory().getContents();
                    if (contents != null) {
                        for (ItemStack slot : contents) {
                            if (slot != null && !slot.isEmpty() && slot.getAmount() > 0) {
                                preview.add(slot.clone());
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // A non-container or unsupported block state simply has no preview.
        }
        String category = classify(material, config);
        int rarity = rarity(material, enchants);
        return new AuctionItemInfo(material, name, lore, enchants, preview, category, rarity);
    }

    public static AuctionItemInfo inspect(ItemStack item, AuctionHouseConfig config) {
        return inspect(item, config, null);
    }

    /** Raw serialized item text used for configured NBT key checks. */
    public record RawItem(String serialized) {
        public static RawItem of(String itemData) {
            try {
                byte[] bytes = Base64.getDecoder().decode(itemData);
                return new RawItem(new String(bytes, StandardCharsets.UTF_8));
            } catch (RuntimeException ex) {
                return new RawItem(itemData == null ? "" : itemData);
            }
        }
    }

    private static String enchantKey(Enchantment enchantment) {
        if (enchantment == null) {
            return "";
        }
        try {
            return enchantment.getKey().getKey().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return String.valueOf(enchantment).toLowerCase(Locale.ROOT);
        }
    }

    static String classify(String material, AuctionHouseConfig config) {
        if (material == null || material.isBlank()) {
            return AuctionListing.DEFAULT_CATEGORY;
        }
        String mat = material.toUpperCase(Locale.ROOT);
        if (config != null) {
            for (CategorySettings category : config.categories().values()) {
                if (!category.enabled() || category.id().equals("all") || category.id().equals("other")) {
                    continue;
                }
                if (category.materials().contains(mat)) {
                    return category.id();
                }
            }
        }
        if (mat.contains("SWORD") || mat.contains("BOW") || mat.contains("CROSSBOW") || mat.contains("TRIDENT")
                || mat.contains("MACE") || mat.contains("ARROW") || mat.contains("SHIELD")) {
            return "weapons";
        }
        if (mat.contains("HELMET") || mat.contains("CHESTPLATE") || mat.contains("LEGGINGS") || mat.contains("BOOTS")
                || mat.equals("ELYTRA") || mat.contains("SHIELD")) {
            return "armor";
        }
        if (mat.contains("PICKAXE") || mat.contains("_AXE") || mat.contains("SHOVEL") || mat.contains("_HOE")
                || mat.contains("SHEARS") || mat.contains("FISHING_ROD") || mat.contains("FLINT_AND_STEEL")
                || mat.contains("BRUSH")) {
            return "tools";
        }
        if (mat.contains("POTION") || mat.contains("EXPERIENCE_BOTTLE") || mat.contains("DRAGON_BREATH")) {
            return "potions";
        }
        if (mat.equals("APPLE") || mat.equals("BREAD") || mat.contains("COOKED_") || mat.contains("RAW_")
                || mat.endsWith("_STEW") || mat.endsWith("_SOUP") || mat.equals("CAKE") || mat.equals("COOKIE")
                || mat.contains("MELON") || mat.contains("CARROT") || mat.contains("POTATO")
                || mat.contains("BEETROOT") || mat.contains("BERRY") || mat.contains("HONEY")
                || mat.contains("CHORUS") || mat.contains("MUTTON") || mat.contains("PORK")
                || mat.contains("CHICKEN") || mat.contains("COD") || mat.contains("SALMON")
                || mat.contains("TROPICAL_FISH") || mat.contains("PUFFERFISH") || mat.equals("EGG")) {
            return "food";
        }
        if (mat.contains("SHULKER_BOX") || mat.equals("CHEST") || mat.equals("TRAPPED_CHEST") || mat.equals("BARREL")
                || mat.equals("HOPPER") || mat.equals("DROPPER") || mat.equals("DISPENSER")
                || mat.equals("FURNACE") || mat.endsWith("_BLOCK") || mat.contains("PLANKS") || mat.contains("LOG")
                || mat.contains("WOOD") || mat.contains("STONE") || mat.contains("BRICK") || mat.contains("GLASS")
                || mat.contains("WOOL") || mat.contains("CONCRETE") || mat.contains("TERRACOTTA")
                || mat.contains("SAND") || mat.contains("DIRT") || mat.contains("GRASS") || mat.contains("ORE")
                || mat.contains("COBBLE") || mat.contains("DEEPSLATE") || mat.contains("LEAVES")
                || mat.contains("FENCE") || mat.contains("STAIRS") || mat.contains("SLAB")) {
            return "blocks";
        }
        return AuctionListing.DEFAULT_CATEGORY;
    }

    static int rarity(String material, Set<String> enchantments) {
        int score = enchantments.size() * 2;
        String mat = material == null ? "" : material.toUpperCase(Locale.ROOT);
        if (mat.contains("NETHERITE") || mat.contains("DRAGON") || mat.contains("ELYTRA") || mat.equals("BEACON")
                || mat.equals("ENCHANTED_GOLDEN_APPLE") || mat.contains("TOTEM")) {
            score += 5;
        } else if (mat.contains("DIAMOND") || mat.contains("EMERALD") || mat.equals("GOLDEN_APPLE")) {
            score += 3;
        } else if (mat.contains("GOLD") || mat.contains("IRON") || mat.contains("REDSTONE") || mat.contains("LAPIS")) {
            score += 1;
        }
        if (material != null && material.equalsIgnoreCase("PLAYER_HEAD")) {
            score += 2;
        }
        return score;
    }
}
