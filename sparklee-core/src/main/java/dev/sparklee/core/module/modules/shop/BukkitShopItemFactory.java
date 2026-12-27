package dev.sparklee.core.module.modules.shop;

import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;

/** Renders real Paper/Folia item stacks and chest inventories for the shop. */
public final class BukkitShopItemFactory implements ShopItemFactory {

    private final Messages messages;

    public BukkitShopItemFactory(Messages messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public ItemStack create(ItemSpec spec, Player viewer, String... placeholders) {
        ItemStack stack = new ItemStack(spec.material(), spec.amount());
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        if (spec.name() != null) {
            meta.displayName(messages.renderTemplate(viewer, spec.name(), placeholders));
        }
        if (!spec.lore().isEmpty()) {
            meta.lore(renderLore(viewer, spec.lore(), placeholders));
        }
        for (var entry : spec.enchantments().entrySet()) {
            String key = entry.getKey().contains(":") ? entry.getKey()
                    : NamespacedKey.minecraft(entry.getKey()).asString();
            NamespacedKey namespaced = NamespacedKey.fromString(key);
            Enchantment enchantment = namespaced == null ? null : Registry.ENCHANTMENT.get(namespaced);
            if (enchantment == null) {
                throw new IllegalArgumentException("unknown enchantment '" + entry.getKey() + "' on "
                        + spec.material().name());
            }
            meta.addEnchant(enchantment, entry.getValue(), true);
        }
        if (spec.unbreakable()) {
            meta.setUnbreakable(true);
        }
        if (spec.damage() != null && meta instanceof org.bukkit.inventory.meta.Damageable damageable) {
            damageable.setDamage(spec.damage());
        }
        if (spec.customModelData() != null) {
            meta.setCustomModelData(spec.customModelData());
        }
        if (spec.colorRgb() != null && meta instanceof LeatherArmorMeta leather) {
            leather.setColor(org.bukkit.Color.fromRGB(spec.colorRgb()));
        }
        stack.setItemMeta(meta);
        return stack;
    }

    @Override
    public ItemStack icon(ShopIcon icon, Player viewer, String fallbackNameKey, String fallbackLoreKey,
            String... placeholders) {
        if (!icon.material().isItem()) {
            throw new IllegalStateException("shop: material " + icon.material().name() + " is not an item");
        }
        ItemStack stack = new ItemStack(icon.material());
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        String nameTemplate = icon.hasName() ? icon.name()
                : fallbackNameKey == null ? null : messages.raw(fallbackNameKey);
        if (nameTemplate != null) {
            meta.displayName(messages.renderTemplate(viewer, nameTemplate, placeholders));
        }
        List<String> loreTemplates = icon.hasLore() ? icon.lore()
                : fallbackLoreKey == null ? List.of() : List.of(rawOrEmpty(fallbackLoreKey));
        if (!loreTemplates.isEmpty()) {
            meta.lore(renderLore(viewer, loreTemplates, placeholders));
        }
        stack.setItemMeta(meta);
        return stack;
    }

    private String rawOrEmpty(String key) {
        String raw = messages.raw(key);
        return raw == null ? "" : raw;
    }

    @Override
    public ItemStack decorate(ItemStack base, Player viewer, String nameTemplate, List<String> loreTemplates,
            String... placeholders) {
        ItemStack stack = base == null ? new ItemStack(Material.STONE) : base.clone();
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        if (nameTemplate != null) {
            meta.displayName(messages.renderTemplate(viewer, nameTemplate, placeholders));
        }
        if (loreTemplates != null && !loreTemplates.isEmpty()) {
            meta.lore(renderLore(viewer, loreTemplates, placeholders));
        }
        stack.setItemMeta(meta);
        return stack;
    }

    @Override
    public void open(Player player, ShopGuiHolder holder, Inventory inventory) {
        holder.setInventory(inventory);
        player.openInventory(inventory);
    }

    public Inventory createInventory(ShopGuiHolder holder, int size, String title, Player viewer) {
        return Bukkit.createInventory(holder, size, messages.renderTemplate(viewer, title));
    }

    private List<Component> renderLore(Player viewer, List<String> templates, String... placeholders) {
        List<Component> lines = new ArrayList<>(templates.size());
        for (String template : templates) {
            lines.add(messages.renderTemplate(viewer, template, placeholders));
        }
        return lines;
    }
}
