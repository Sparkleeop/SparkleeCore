package dev.sparklee.core.module.modules.auctionhouse;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Applies configured blacklist rules to the item and its container contents. */
public final class ItemRules {

    private ItemRules() {
    }

    /** Returns a human-readable violation reason, or empty when listing is allowed. */
    public static Optional<String> violation(
            ItemStackInfo item, BlacklistSettings blacklist, AuctionHouseConfig config) {
        if (blacklist == null || !blacklist.enabled() || item == null) {
            return Optional.empty();
        }
        return check(item, blacklist, config, true);
    }

    private static Optional<String> check(
            ItemStackInfo item, BlacklistSettings blacklist, AuctionHouseConfig config, boolean topLevel) {
        AuctionItemInfo info = item.info();
        String material = info.material().toUpperCase(Locale.ROOT);
        if (!material.isEmpty() && blacklist.materials().contains(material)) {
            return Optional.of("material: " + material);
        }
        String name = info.name().toLowerCase(Locale.ROOT);
        for (String needle : blacklist.nameContains()) {
            if (!needle.isBlank() && name.contains(needle)) {
                return Optional.of("name contains '" + needle + "'");
            }
        }
        String joinedLore = String.join("\n", info.lore()).toLowerCase(Locale.ROOT);
        for (String needle : blacklist.loreContains()) {
            if (!needle.isBlank() && joinedLore.contains(needle)) {
                return Optional.of("lore contains '" + needle + "'");
            }
        }
        for (String enchant : info.enchantments()) {
            if (blacklist.enchantments().contains(enchant.toLowerCase(Locale.ROOT))) {
                return Optional.of("enchantment " + enchant);
            }
        }
        String raw = AuctionItemInfo.RawItem.of(item.serialized()).serialized().toLowerCase(Locale.ROOT);
        for (String key : blacklist.nbtKeys()) {
            if (!key.isBlank() && raw.contains(key.toLowerCase(Locale.ROOT))) {
                return Optional.of("nbt key " + key);
            }
        }
        if (topLevel && blacklist.blockContainerContents() && !info.previewItems().isEmpty()) {
            return Optional.of("container contents");
        }
        if (blacklist.checkContainerContents() && !info.previewItems().isEmpty()) {
            for (org.bukkit.inventory.ItemStack child : info.previewItems()) {
                AuctionItemInfo childInfo = AuctionItemInfo.inspect(child, config);
                ItemStackInfo nested = new ItemStackInfo(child, ItemCodec.encode(child), childInfo);
                Optional<String> violation = check(nested, blacklist, config, false);
                if (violation.isPresent()) {
                    return Optional.of("shulker/container content: " + violation.get());
                }
            }
        }
        return Optional.empty();
    }

    /** Plain serialized item plus extracted metadata. */
    public record ItemStackInfo(org.bukkit.inventory.ItemStack stack, String serialized, AuctionItemInfo info) {
    }
}
