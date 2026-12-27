package dev.sparklee.core.module.modules.kits;

import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Presents configured kit menus, read-only previews and the kit edit GUI. */
public interface KitGuiView {

    /** Renders and opens one page of a configured kit menu. Entity thread only. */
    void open(Player player, KitGuiSession session);

    /** Opens a read-only preview chest containing {@code items}. Entity thread only. */
    void openPreview(Player player, KitDefinition kit, List<ItemStack> items);

    /** Opens the admin edit GUI for a kit. Entity thread only. */
    void openEditor(Player player, KitEditSession session);
}
