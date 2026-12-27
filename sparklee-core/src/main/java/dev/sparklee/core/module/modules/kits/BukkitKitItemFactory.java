package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Production item builder: creates real Paper item stacks with the configured
 * name, lore, enchantments, damage, unbreakable flag and custom model data.
 */
public final class BukkitKitItemFactory implements KitItemFactory {

    private final Messages messages;

    public BukkitKitItemFactory(Messages messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public List<ItemStack> create(KitDefinition kit, Player player) {
        Objects.requireNonNull(kit, "kit");
        if (!kit.icon().material().isItem()) {
            throw new IllegalArgumentException("kit '" + kit.id() + "' icon: material "
                    + kit.icon().material().name() + " is not a valid item material");
        }
        List<ItemStack> out = new ArrayList<>(kit.items().size());
        for (int i = 0; i < kit.items().size(); i++) {
            out.add(build(kit, kit.items().get(i), i + 1, player));
        }
        return List.copyOf(out);
    }

    private ItemStack build(KitDefinition kit, KitItem item, int index, Player player) {
        try {
            if (item.hasCapturedItem()) {
                ItemStack restored;
                try {
                    restored = KitItemSerialization.restore(item.itemData());
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("captured item data is invalid: " + ex.getMessage(), ex);
                }
                if (restored == null || restored.isEmpty()) {
                    throw new IllegalArgumentException("captured item data restored to an empty item");
                }
                return restored;
            }
            if (!item.material().isItem()) {
                throw new IllegalArgumentException(
                        "material " + item.material().name() + " is not a valid item material");
            }
            ItemStack stack = new ItemStack(item.material(), item.amount());
            if (item.amount() > stack.getMaxStackSize()) {
                throw new IllegalArgumentException("amount " + item.amount() + " is larger than "
                        + item.material().name() + " stacks (" + stack.getMaxStackSize() + ")");
            }
            ItemMeta meta = stack.getItemMeta();
            if (meta == null) {
                throw new IllegalArgumentException(
                        "material " + item.material() + " has no item meta");
            }
            if (item.name() != null) {
                meta.displayName(render(player, item.name()));
            }
            if (!item.lore().isEmpty()) {
                List<Component> lore = new ArrayList<>(item.lore().size());
                for (String line : item.lore()) {
                    lore.add(render(player, line));
                }
                meta.lore(lore);
            }
            for (var entry : item.enchantments().entrySet()) {
                Enchantment enchantment = Enchantment.getByKey(NamespacedKey.minecraft(entry.getKey()));
                if (enchantment == null) {
                    throw new IllegalArgumentException(
                            "unknown enchantment '" + entry.getKey() + "' on this server");
                }
                if (!meta.addEnchant(enchantment, entry.getValue(), true)) {
                    throw new IllegalArgumentException(
                            "enchantment '" + entry.getKey() + "' cannot be applied to "
                                    + item.material().name());
                }
            }
            if (item.damage() != null) {
                if (!(meta instanceof Damageable damageable)) {
                    throw new IllegalArgumentException(
                            "'damage' needs a damageable item, not " + item.material().name());
                }
                damageable.setDamage(item.damage());
            }
            if (item.unbreakable()) {
                meta.setUnbreakable(true);
            }
            if (item.customModelData() != null) {
                meta.setCustomModelData(item.customModelData());
            }
            stack.setItemMeta(meta);
            return stack;
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "kit '" + kit.id() + "' item " + index + ": " + ex.getMessage(), ex);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException(
                    "kit '" + kit.id() + "' item " + index + " could not be built: " + ex.getMessage(), ex);
        }
    }

    private Component render(Player player, String template) {
        return player != null
                ? messages.renderTemplate(player, template)
                : messages.renderTemplate(template);
    }
}
