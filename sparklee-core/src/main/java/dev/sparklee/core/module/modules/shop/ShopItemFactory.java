package dev.sparklee.core.module.modules.shop;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Production item rendering seam; tests provide a stub factory returning StubItems. */
public interface ShopItemFactory {

    /** Builds a real product/display stack from an item spec; templates are rendered for {@code viewer}. */
    ItemStack create(ItemSpec spec, Player viewer, String... placeholders);

    /** Builds a menu icon from a configured {@link ShopIcon}; empty name/lore fall back to language keys. */
    ItemStack icon(ShopIcon icon, Player viewer, String fallbackNameKey, String fallbackLoreKey,
            String... placeholders);

    /** Wraps an existing stack as a GUI icon (for worth entries and sell slot previews). */
    ItemStack decorate(ItemStack base, Player viewer, String nameTemplate, java.util.List<String> loreTemplates,
            String... placeholders);

    /** Opens a prepared chest inventory on the player's entity thread. */
    void open(Player player, ShopGuiHolder holder, Inventory inventory);
}
