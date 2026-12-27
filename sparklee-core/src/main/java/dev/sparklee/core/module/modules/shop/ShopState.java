package dev.sparklee.core.module.modules.shop;

import dev.sparklee.core.text.Messages;
import java.util.Objects;
import java.util.function.DoubleFunction;

/** Immutable snapshot swapped atomically by /shop reload. */
public record ShopState(
        ShopConfig config,
        ShopRegistry registry,
        SellCatalog catalog,
        Messages messages,
        ShopItemFactory items,
        DoubleFunction<String> money,
        double buyModifierHint,
        double sellModifierHint) {

    public ShopState {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(messages, "messages");
        Objects.requireNonNull(items, "items");
        Objects.requireNonNull(money, "money");
    }
}
