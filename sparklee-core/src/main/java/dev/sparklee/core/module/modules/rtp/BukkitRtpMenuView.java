package dev.sparklee.core.module.modules.rtp;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Builds and opens the Bukkit chest inventory for an {@link RtpMenuModel}.
 * Must run on the player's entity thread; the controller schedules it that way.
 */
public final class BukkitRtpMenuView implements RtpMenuView {

    private final Supplier<RtpState> states;

    public BukkitRtpMenuView(Supplier<RtpState> states) {
        this.states = Objects.requireNonNull(states, "states");
    }

    @Override
    public RtpMenuHolder open(Player player, RtpMenuModel model) {
        RtpState state = states.get();
        RtpMenuHolder holder = new RtpMenuHolder(model);
        Component title = RtpMenuRenderer.title(state, model, player);
        Inventory inventory = Bukkit.createInventory(holder, model.size(), title);
        holder.setInventory(inventory);
        for (RtpMenuModel.Entry entry : model.entries()) {
            inventory.setItem(entry.slot(), item(RtpMenuRenderer.render(state, model, entry, player)));
        }
        player.openInventory(inventory);
        return holder;
    }

    /** Wraps one resolved icon in an item stack, setting name and lore when the material supports meta. */
    static ItemStack item(RtpMenuRenderer.RenderedIcon icon) {
        ItemStack stack = new ItemStack(icon.material());
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        meta.displayName(icon.name());
        if (!icon.lore().isEmpty()) {
            meta.lore(List.copyOf(icon.lore()));
        }
        stack.setItemMeta(meta);
        return stack;
    }
}
