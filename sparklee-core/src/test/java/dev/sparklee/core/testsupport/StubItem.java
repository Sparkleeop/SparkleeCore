package dev.sparklee.core.testsupport;

import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.inventory.ItemStack;

/**
 * Item stack stand-in for unit tests. Paper API's {@code ItemStack} and
 * {@code Material} need a live server registry, so this subclass stores only a
 * tag and an amount and serializes through Bukkit's configuration
 * serialization, exactly like a real item would.
 */
public final class StubItem extends ItemStack {

    static {
        ConfigurationSerialization.registerClass(StubItem.class);
    }

    private final String tag;
    private int amount;

    public StubItem(String tag) {
        this(tag, 1);
    }

    public StubItem(String tag, int amount) {
        super();
        this.tag = tag;
        this.amount = amount;
    }

    public String tag() {
        return tag;
    }

    @Override
    public int getAmount() {
        return amount;
    }

    @Override
    public void setAmount(int amount) {
        this.amount = amount;
    }

    @Override
    public boolean isEmpty() {
        return amount <= 0;
    }

    @Override
    public int getMaxStackSize() {
        return 64;
    }

    @Override
    public boolean isSimilar(ItemStack other) {
        return other instanceof StubItem item && tag.equals(item.tag);
    }

    @Override
    public StubItem clone() {
        return new StubItem(tag, amount);
    }

    @Override
    public Map<String, Object> serialize() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tag", tag);
        map.put("amount", amount);
        return map;
    }

    public static StubItem deserialize(Map<String, Object> args) {
        Object tag = args.get("tag");
        Object amount = args.get("amount");
        return new StubItem(String.valueOf(tag), amount instanceof Number n ? n.intValue() : 1);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof StubItem item && item.amount == amount && item.tag.equals(tag);
    }

    @Override
    public int hashCode() {
        return tag.hashCode() * 31 + amount;
    }

    @Override
    public String toString() {
        return "StubItem(" + tag + "," + amount + ")";
    }
}
