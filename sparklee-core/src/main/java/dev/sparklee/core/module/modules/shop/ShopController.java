package dev.sparklee.core.module.modules.shop;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.module.modules.economy.MoneyProvider;
import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * Drives every shop screen and transaction. Clock/DB/economy futures hop back
 * to the owning entity thread through {@link SparkleeScheduler}; only plain
 * values and copied stacks cross threads.
 */
public final class ShopController {

    public static final String PERM_USE = "sparklee.shop.use";
    public static final String PERM_SELL = "sparklee.shop.sell";
    public static final String PERM_SELLGUI = "sparklee.shop.sellgui";
    public static final String PERM_WORTH = "sparklee.shop.worth";
    public static final String PERM_CHECK = "sparklee.shop.check";
    public static final String PERM_OTHERS = "sparklee.shop.others";
    public static final String PERM_RELOAD = "sparklee.shop.reload";
    public static final String PERM_MODIFIERS = "sparklee.shop.modifiers";
    public static final String PERM_BYPASS = "sparklee.shop.bypass";

    private record Session(Player player, ShopGuiHolder holder) {
    }

    private final Supplier<ShopState> states;
    private final MoneyProvider economy;
    private final ModifierService modifiers;
    private final TransactionLog log;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final ShopView view;
    private final SellCatalog.KeyResolver keyResolver;
    private final Consumer<String> commandRunner;
    private final Map<UUID, Session> openMenus = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> busy = ConcurrentHashMap.newKeySet();

    public ShopController(Supplier<ShopState> states, MoneyProvider economy, ModifierService modifiers,
            TransactionLog log, SparkleeScheduler scheduler, Logger logger, ShopView view,
            SellCatalog.KeyResolver keyResolver) {
        this(states, economy, modifiers, log, scheduler, logger, view, keyResolver,
                ShopController::dispatchConsole);
    }

    ShopController(Supplier<ShopState> states, MoneyProvider economy, ModifierService modifiers,
            TransactionLog log, SparkleeScheduler scheduler, Logger logger, ShopView view,
            SellCatalog.KeyResolver keyResolver, Consumer<String> commandRunner) {
        this.states = Objects.requireNonNull(states, "states");
        this.economy = Objects.requireNonNull(economy, "economy");
        this.modifiers = Objects.requireNonNull(modifiers, "modifiers");
        this.log = Objects.requireNonNull(log, "log");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.view = Objects.requireNonNull(view, "view");
        this.keyResolver = Objects.requireNonNull(keyResolver, "keyResolver");
        this.commandRunner = Objects.requireNonNull(commandRunner, "commandRunner");
    }

    private static void dispatchConsole(String command) {
        if (Bukkit.getServer() == null) {
            return;
        }
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
    }

    // ---- opening -----------------------------------------------------------

    public void openMain(Player player) {
        openMain(player, 0);
    }

    public void openMain(Player player, int page) {
        ShopState state = states.get();
        closeExistingSell(player);
        show(player, ShopMenuModel.main(state.config(), state.registry(), page));
    }

    public void openShop(Player player, String shopId) {
        openShop(player, shopId, 0);
    }

    public void openShop(Player player, String shopId, int page) {
        ShopState state = states.get();
        Optional<ShopDefinition> found = state.registry().find(shopId);
        if (found.isEmpty()) {
            state.messages().send(player, "shop.not-found", "shop", shopId == null ? "" : shopId);
            playError(player, state);
            return;
        }
        ShopDefinition shop = found.get();
        if (!canAccess(player, shop)) {
            state.messages().send(player, "shop.locked", "shop", shop.id());
            playError(player, state);
            return;
        }
        if (blocked(player, state.config(), shop)) {
            state.messages().send(player, "shop.restricted");
            playError(player, state);
            return;
        }
        closeExistingSell(player);
        show(player, ShopMenuModel.shop(state.config(), shop, page));
    }

    public void openAmount(Player player, String shopId, String itemId, int bundles) {
        ShopState state = states.get();
        ShopDefinition shop = state.registry().find(shopId).orElse(null);
        ShopItem item = shop == null ? null : shop.findItem(itemId).orElse(null);
        if (shop == null || item == null) {
            state.messages().send(player, "shop.item-not-found", "item", itemId == null ? "" : itemId);
            playError(player, state);
            return;
        }
        if (!canAccess(player, shop) || !canUseItem(player, item)) {
            state.messages().send(player, "shop.locked", "shop", shop.id());
            playError(player, state);
            return;
        }
        if (blocked(player, state.config(), shop)) {
            state.messages().send(player, "shop.restricted");
            playError(player, state);
            return;
        }
        int cap = maxCap(item);
        int chosen = Math.max(1, Math.min(bundles, cap));
        double buyMult = modifiers.multiplier(player.getUniqueId(), shop.id(), item.id(), PriceModifiers.Mode.BUY);
        double sellMult = modifiers.multiplier(player.getUniqueId(), shop.id(), item.id(), PriceModifiers.Mode.SELL);
        double buyTotal = item.hasBuy() ? ShopNumbers.round(
                ShopNumbers.round(item.buyPrice() * buyMult) * chosen) : 0;
        double sellTotal = item.hasSell() ? ShopNumbers.round(
                ShopNumbers.round((item.sellPrice() / item.bundleSize()) * sellMult)
                        * item.bundleSize() * chosen) : 0;
        closeExistingSell(player);
        show(player, ShopMenuModel.amount(state.config(), shop.id(), item.id(), chosen,
                item.hasBuy(), item.hasSell(), buyTotal, sellTotal));
    }

    private static int maxCap(ShopItem item) {
        int cap = 0;
        if (item.buyCap() != null) {
            cap = Math.max(cap, item.buyCap());
        }
        if (item.sellCap() != null) {
            cap = Math.max(cap, item.sellCap());
        }
        return cap == 0 ? Integer.MAX_VALUE : cap;
    }

    private void show(Player player, ShopMenuModel model) {
        ShopState state = states.get();
        ShopGuiHolder holder = view.open(player, model, state);
        if (holder == null) {
            return;
        }
        openMenus.put(player.getUniqueId(), new Session(player, holder));
    }

    private void closeExistingSell(Player player) {
        Session existing = openMenus.get(player.getUniqueId());
        if (existing != null && existing.holder().type() == ShopGuiType.SELL) {
            cancelSellGui(player, existing.holder());
        }
    }

    // ---- clicks and closes -------------------------------------------------

    public void handleClick(Player player, ShopGuiHolder holder, int slot, ClickType click, boolean shift) {
        ShopState state = states.get();
        ShopMenuModel model = holder.model();
        if (holder.type() == ShopGuiType.SELL) {
            handleSellClick(player, holder, slot, click, shift);
            return;
        }
        ShopMenuModel.Entry entry = model.entryAt(slot);
        if (entry == null) {
            return;
        }
        switch (holder.type()) {
            case MAIN -> handleMainClick(player, state, model, entry);
            case SHOP -> handleShopClick(player, state, model, entry, shift);
            case AMOUNT -> handleAmountClick(player, state, model, entry, click, shift);
            case WORTH -> handleWorthClick(player, state, model, entry);
            default -> {
            }
        }
    }

    private void handleMainClick(Player player, ShopState state, ShopMenuModel model, ShopMenuModel.Entry entry) {
        switch (entry.kind()) {
            case SHOP -> openShop(player, entry.shopId(), 0);
            case PREVIOUS -> openMain(player, model.page() - 1);
            case NEXT -> openMain(player, model.page() + 1);
            case CLOSE, BACK -> player.closeInventory();
            default -> {
            }
        }
    }

    private void handleShopClick(Player player, ShopState state, ShopMenuModel model, ShopMenuModel.Entry entry,
            boolean shift) {
        switch (entry.kind()) {
            case ITEM -> openAmount(player, entry.shopId(), entry.itemId(), shift ? 64 : 1);
            case PREVIOUS -> openShop(player, entry.shopId().isEmpty() ? model.shopId() : entry.shopId(),
                    model.page() - 1);
            case NEXT -> openShop(player, entry.shopId().isEmpty() ? model.shopId() : entry.shopId(),
                    model.page() + 1);
            case BACK -> openMain(player, 0);
            case CLOSE -> player.closeInventory();
            default -> {
            }
        }
    }

    private void handleAmountClick(Player player, ShopState state, ShopMenuModel model,
            ShopMenuModel.Entry entry, ClickType click, boolean shift) {
        switch (entry.kind()) {
            case PRESET -> {
                boolean sellClick = click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT;
                boolean buyImmediate = model.canBuy() && !state.config().confirmPurchases()
                        && !(sellClick && model.canSell());
                boolean sellImmediate = model.canSell() && !state.config().confirmSales()
                        && (sellClick || !model.canBuy());
                if (buyImmediate) {
                    beginBuy(player, model.shopId(), model.itemId(), entry.value());
                } else if (sellImmediate) {
                    beginSell(player, model.shopId(), model.itemId(), entry.value());
                } else {
                    openAmount(player, model.shopId(), model.itemId(), entry.value());
                }
            }
            case PLUS -> openAmount(player, model.shopId(), model.itemId(), model.bundles() + 1);
            case MINUS -> openAmount(player, model.shopId(), model.itemId(), Math.max(1, model.bundles() - 1));
            case CANCEL, BACK -> player.closeInventory();
            case CONFIRM -> {
                boolean sellClick = click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT;
                if (model.canBuy() && model.canSell()) {
                    if (sellClick) {
                        beginSell(player, model.shopId(), model.itemId(), model.bundles());
                    } else {
                        beginBuy(player, model.shopId(), model.itemId(), model.bundles());
                    }
                } else if (model.canBuy()) {
                    beginBuy(player, model.shopId(), model.itemId(), model.bundles());
                } else if (model.canSell()) {
                    beginSell(player, model.shopId(), model.itemId(), model.bundles());
                }
            }
            default -> {
            }
        }
    }

    private void handleWorthClick(Player player, ShopState state, ShopMenuModel model, ShopMenuModel.Entry entry) {
        switch (entry.kind()) {
            case PREVIOUS -> openWorth(player, model.page() - 1);
            case NEXT -> openWorth(player, model.page() + 1);
            case CLOSE, BACK -> player.closeInventory();
            default -> {
            }
        }
    }

    public void handleClose(Player player, ShopGuiHolder holder) {
        if (holder.type() == ShopGuiType.SELL) {
            handleSellClose(player, holder);
        } else {
            openMenus.remove(player.getUniqueId(), new Session(player, holder));
        }
    }

    /** Cleanup on quit: sell-GUI storage is returned or settled before the entity disappears. */
    public void handleQuit(Player player) {
        Session session = openMenus.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        if (session.holder().type() == ShopGuiType.SELL) {
            handleSellClose(player, session.holder());
        } else {
            openMenus.remove(player.getUniqueId(), session);
        }
    }

    // ---- buying ------------------------------------------------------------

    private boolean tryBusy(Player player) {
        return busy.add(player.getUniqueId());
    }

    private void release(Player player) {
        busy.remove(player.getUniqueId());
    }

    public boolean isBusy(Player player) {
        return busy.contains(player.getUniqueId());
    }

    private void beginBuy(Player player, String shopId, String itemId, int bundles) {
        ShopState state = states.get();
        ShopDefinition shop = state.registry().find(shopId).orElse(null);
        ShopItem item = shop == null ? null : shop.findItem(itemId).orElse(null);
        if (shop == null || item == null || !item.hasBuy()) {
            state.messages().send(player, "shop.item-not-found", "item", itemId == null ? "" : itemId);
            playError(player, state);
            return;
        }
        if (!player.hasPermission(PERM_USE) || !canAccess(player, shop) || !canUseItem(player, item)) {
            state.messages().send(player, "no-permission");
            playError(player, state);
            return;
        }
        if (blocked(player, state.config(), shop)) {
            state.messages().send(player, "shop.restricted");
            playError(player, state);
            return;
        }
        if (item.buyCap() != null && bundles > item.buyCap()) {
            state.messages().send(player, "amount.cap-exceeded", "cap", String.valueOf(item.buyCap()));
            playError(player, state);
            return;
        }
        if (!tryBusy(player)) {
            state.messages().send(player, "transaction.busy");
            return;
        }
        double mult = modifiers.multiplier(player.getUniqueId(), shop.id(), item.id(), PriceModifiers.Mode.BUY);
        double unit = ShopNumbers.round(item.buyPrice() * mult);
        double total = ShopNumbers.round(unit * bundles);
        long productAmount = (long) item.bundleSize() * bundles;
        List<ItemStack> products;
        try {
            products = buildProducts(state, item, productAmount, player);
        } catch (RuntimeException ex) {
            release(player);
            logger.log(Level.WARNING, "shop: could not build products for " + shop.id() + "/" + item.id(), ex);
            state.messages().send(player, "error");
            playError(player, state);
            return;
        }
        if (!InventoryUtil.canFit(player.getInventory(), products)) {
            release(player);
            state.messages().send(player, "buy.inventory-full");
            playError(player, state);
            return;
        }
        UUID id = player.getUniqueId();
        String name = player.getName();
        economy.balance(id, name).whenComplete((balance, balanceError) -> afterEntity(player, () -> {
            if (balanceError != null) {
                release(player);
                failed(state, "balance", balanceError);
                state.messages().send(player, "error");
                playError(player, state);
                return;
            }
            double current = balance == null ? 0d : balance;
            if (current + 1e-9 < total) {
                release(player);
                state.messages().send(player, "buy.insufficient-funds",
                        "total", state.money().apply(total), "balance", state.money().apply(current));
                playError(player, state);
                return;
            }
            economy.withdraw(id, name, total).whenComplete((paid, withdrawError) -> afterEntity(player, () -> {
                if (withdrawError != null || !Boolean.TRUE.equals(paid)) {
                    release(player);
                    if (withdrawError != null) {
                        failed(state, "withdraw", withdrawError);
                    }
                    state.messages().send(player, "buy.payment-failed");
                    playError(player, state);
                    return;
                }
                List<ItemStack> leftovers = InventoryUtil.addAll(player.getInventory(), products);
                if (!leftovers.isEmpty()) {
                    // Delivery raced with another inventory change: roll back delivered items and refund.
                    long leftoverAmount = leftovers.stream().mapToLong(ItemStack::getAmount).sum();
                    long delivered = productAmount - leftoverAmount;
                    if (delivered > 0) {
                        ItemStack sample = sellSample(state, item, player);
                        InventoryUtil.remove(player.getInventory(), sample, (int) Math.min(Integer.MAX_VALUE, delivered));
                    }
                    economy.deposit(id, name, total).whenComplete((refunded, refundError) ->
                            afterEntity(player, () -> {
                                release(player);
                                if (refundError != null || !Boolean.TRUE.equals(refunded)) {
                                    failed(state, "refund", refundError == null
                                            ? new IllegalStateException("refund rejected") : refundError);
                                }
                                state.messages().send(player, "buy.inventory-full-refunded",
                                        "total", state.money().apply(total));
                                playError(player, state);
                            }));
                    return;
                }
                release(player);
                state.messages().send(player, "buy.success",
                        "item", item.id(), "amount", String.valueOf(productAmount),
                        "bundles", String.valueOf(bundles), "total", state.money().apply(total));
                playSound(player, state.config().sounds().buy());
                double remaining = ShopNumbers.round(current - total);
                log.log(state.config().transactionLog(), new TransactionLog.Event(
                        "BUY", name, shop.id(), item.id(), (int) Math.min(Integer.MAX_VALUE, productAmount),
                        unit, total, mult, remaining), economy);
                runPurchaseCommands(state, item, player, shop.id(), bundles, (int) Math.min(Integer.MAX_VALUE, productAmount));
                player.closeInventory();
            }));
        }));
    }

    private void afterEntity(Player player, Runnable task) {
        if (!scheduler.executeForEntity(player, task)) {
            release(player);
        }
    }

    private List<ItemStack> buildProducts(ShopState state, ShopItem item, long totalAmount, Player player) {
        List<ItemStack> products = new ArrayList<>();
        long remaining = totalAmount;
        while (remaining > 0) {
            int chunk = (int) Math.min(64L, remaining);
            ItemSpec base = item.product();
            ItemSpec chunkSpec = new ItemSpec(base.material(), chunk, base.name(), base.lore(),
                    base.enchantments(), base.damage(), base.unbreakable(), base.customModelData(), base.colorRgb());
            ItemStack stack = state.items().create(chunkSpec, player);
            if (stack == null || stack.isEmpty()) {
                throw new IllegalStateException("item factory returned an empty product stack");
            }
            products.add(stack);
            remaining -= chunk;
        }
        return products;
    }

    /** Plain stack matching the sell identity of an item (material + custom model data). */
    private ItemStack sellSample(ShopState state, ShopItem item, Player player) {
        ItemSpec base = item.product();
        return state.items().create(new ItemSpec(base.material(), 1, null, List.of(), Map.of(),
                null, false, base.customModelData(), null), player);
    }

    private void runPurchaseCommands(ShopState state, ShopItem item, Player player, String shopId,
            int bundles, int amount) {
        if (item.commands().isEmpty()) {
            return;
        }
        List<String> rendered = new ArrayList<>();
        for (String command : item.commands()) {
            rendered.add(command
                    .replace("{player}", player.getName())
                    .replace("{uuid}", player.getUniqueId().toString())
                    .replace("{shop}", shopId)
                    .replace("{item}", item.id())
                    .replace("{bundles}", String.valueOf(bundles))
                    .replace("{amount}", String.valueOf(amount)));
        }
        scheduler.executeGlobal(() -> {
            for (String command : rendered) {
                try {
                    commandRunner.accept(command);
                } catch (RuntimeException ex) {
                    logger.log(Level.WARNING, "shop: purchase command failed: " + command, ex);
                }
            }
        });
    }

    // ---- selling -----------------------------------------------------------

    private void beginSell(Player player, String shopId, String itemId, int bundles) {
        ShopState state = states.get();
        ShopDefinition shop = state.registry().find(shopId).orElse(null);
        ShopItem item = shop == null ? null : shop.findItem(itemId).orElse(null);
        if (shop == null || item == null || !item.hasSell()) {
            state.messages().send(player, "shop.item-not-found", "item", itemId == null ? "" : itemId);
            playError(player, state);
            return;
        }
        if (!player.hasPermission(PERM_USE) || !canAccess(player, shop) || !canUseItem(player, item)) {
            state.messages().send(player, "no-permission");
            playError(player, state);
            return;
        }
        if (blocked(player, state.config(), shop)) {
            state.messages().send(player, "shop.restricted");
            playError(player, state);
            return;
        }
        if (item.sellCap() != null && bundles > item.sellCap()) {
            state.messages().send(player, "amount.cap-exceeded", "cap", String.valueOf(item.sellCap()));
            playError(player, state);
            return;
        }
        if (!tryBusy(player)) {
            state.messages().send(player, "transaction.busy");
            return;
        }
        int need = item.bundleSize() * bundles;
        ItemStack sample = sellSample(state, item, player);
        int have = InventoryUtil.count(player.getInventory(), sample);
        if (have < need) {
            release(player);
            state.messages().send(player, "sell.not-enough", "have", String.valueOf(have),
                    "need", String.valueOf(need));
            playError(player, state);
            return;
        }
        double mult = modifiers.multiplier(player.getUniqueId(), shop.id(), item.id(), PriceModifiers.Mode.SELL);
        double unit = ShopNumbers.round((item.sellPrice() / item.bundleSize()) * mult);
        double total = ShopNumbers.round(unit * need);
        List<ItemStack> removed = takeSimilar(player, sample, need);
        int removedCount = removed.stream().mapToInt(ItemStack::getAmount).sum();
        if (removedCount != need) {
            release(player);
            InventoryUtil.giveBack(player, removed);
            state.messages().send(player, "sell.not-enough", "have", String.valueOf(have - removedCount),
                    "need", String.valueOf(need));
            playError(player, state);
            return;
        }
        depositSale(state, player, total, removed, List.of(), new TransactionLog.Event(
                "SELL", player.getName(), shop.id(), item.id(), need, unit, total, mult, 0d),
                "sell.success", new String[] {
                        "item", item.id(), "amount", String.valueOf(need), "total", state.money().apply(total)},
                true);
    }

    private void depositSale(ShopState state, Player player, double total, List<ItemStack> removed,
            List<ItemStack> returnOnSuccess, TransactionLog.Event event, String successKey,
            String[] placeholders, boolean close) {
        UUID id = player.getUniqueId();
        String name = player.getName();
        economy.deposit(id, name, total).whenComplete((paid, error) -> afterEntity(player, () -> {
            release(player);
            if (error != null || !Boolean.TRUE.equals(paid)) {
                if (error != null) {
                    failed(state, "deposit", error);
                }
                InventoryUtil.giveBack(player, removed);
                InventoryUtil.giveBack(player, returnOnSuccess);
                state.messages().send(player, "sell.deposit-failed");
                playError(player, state);
                return;
            }
            InventoryUtil.giveBack(player, returnOnSuccess);
            state.messages().send(player, successKey, placeholders);
            playSound(player, state.config().sounds().sell());
            log.log(state.config().transactionLog(), event, economy);
            if (close) {
                player.closeInventory();
            }
        }));
    }

    private List<ItemStack> takeSimilar(Player player, ItemStack sample, int amount) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getStorageContents();
        List<ItemStack> removed = new ArrayList<>();
        int remaining = amount;
        for (int slot = 0; slot < contents.length && remaining > 0; slot++) {
            ItemStack stack = contents[slot];
            if (stack == null || stack.isEmpty() || !stack.isSimilar(sample)) {
                continue;
            }
            int take = Math.min(remaining, stack.getAmount());
            ItemStack copy = stack.clone();
            copy.setAmount(take);
            removed.add(copy);
            remaining -= take;
            if (take == stack.getAmount()) {
                inventory.setItem(slot, null);
            } else {
                stack.setAmount(stack.getAmount() - take);
                inventory.setItem(slot, stack);
            }
        }
        return removed;
    }

    /** {@code /sell hand [quantity|all]} and {@code /sell handall}. Must run on the entity thread. */
    public void sellHand(Player player, String quantityArg) {
        ShopState state = states.get();
        if (!player.hasPermission(PERM_SELL)) {
            state.messages().send(player, "no-permission");
            return;
        }
        if (blockedGlobal(player, state.config())) {
            state.messages().send(player, "shop.restricted");
            playError(player, state);
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held == null || held.isEmpty()) {
            state.messages().send(player, "sell.hand-empty");
            playError(player, state);
            return;
        }
        Optional<SellCatalog.Quote> quote = state.catalog().quote(held, keyResolver);
        if (quote.isEmpty()) {
            state.messages().send(player, "sell.not-sellable-hand");
            playError(player, state);
            return;
        }
        int amount;
        if (quantityArg == null || quantityArg.equalsIgnoreCase("all")) {
            amount = held.getAmount();
        } else {
            Integer parsed = ShopNumbers.parseQuantity(quantityArg);
            if (parsed == null) {
                state.messages().send(player, "sell.usage-hand");
                return;
            }
            amount = parsed;
        }
        if (amount > held.getAmount()) {
            state.messages().send(player, "sell.not-enough",
                    "have", String.valueOf(held.getAmount()), "need", String.valueOf(amount));
            playError(player, state);
            return;
        }
        if (!tryBusy(player)) {
            state.messages().send(player, "transaction.busy");
            return;
        }
        SellCatalog.Quote found = quote.get();
        double mult = modifiers.multiplier(player.getUniqueId(), found.shopId(), found.item().id(),
                PriceModifiers.Mode.SELL);
        double unit = ShopNumbers.round(found.unitPrice() * mult);
        double total = ShopNumbers.round(unit * amount);
        ItemStack removed = held.clone();
        removed.setAmount(amount);
        int leftInHand = held.getAmount() - amount;
        if (leftInHand <= 0) {
            player.getInventory().setItemInMainHand(null);
        } else {
            held.setAmount(leftInHand);
            player.getInventory().setItemInMainHand(held);
        }
        depositSale(state, player, total, List.of(removed), List.of(), new TransactionLog.Event(
                "SELL", player.getName(), found.shopId(), found.item().id(), amount, unit, total, mult, 0d),
                "sell.hand-success", new String[] {
                        "item", found.item().id(),
                        "amount", String.valueOf(amount), "total", state.money().apply(total)},
                false);
    }

    private record SlotSale(int slot, ItemStack original, String shopId, String itemId, double unit, double total) {
    }

    /** {@code /sell all}. Must run on the entity thread. */
    public void sellAll(Player player) {
        ShopState state = states.get();
        if (!player.hasPermission(PERM_SELL)) {
            state.messages().send(player, "no-permission");
            return;
        }
        if (blockedGlobal(player, state.config())) {
            state.messages().send(player, "shop.restricted");
            playError(player, state);
            return;
        }
        if (!tryBusy(player)) {
            state.messages().send(player, "transaction.busy");
            return;
        }
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getStorageContents();
        List<SlotSale> sales = new ArrayList<>();
        int unsellable = 0;
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack stack = contents[slot];
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            Optional<SellCatalog.Quote> quote = state.catalog().quote(stack, keyResolver);
            if (quote.isEmpty()) {
                unsellable += stack.getAmount();
                continue;
            }
            SellCatalog.Quote found = quote.get();
            double mult = modifiers.multiplier(player.getUniqueId(), found.shopId(), found.item().id(),
                    PriceModifiers.Mode.SELL);
            double unit = ShopNumbers.round(found.unitPrice() * mult);
            double total = ShopNumbers.round(unit * stack.getAmount());
            sales.add(new SlotSale(slot, stack.clone(), found.shopId(), found.item().id(), unit, total));
        }
        if (sales.isEmpty()) {
            release(player);
            state.messages().send(player, "sell.all-nothing", "unsellable", String.valueOf(unsellable));
            playError(player, state);
            return;
        }
        double total = 0;
        int soldItems = 0;
        List<ItemStack> removed = new ArrayList<>();
        for (SlotSale sale : sales) {
            inventory.setItem(sale.slot(), null);
            removed.add(sale.original());
            total += sale.total();
            soldItems += sale.original().getAmount();
        }
        double roundedTotal = ShopNumbers.round(total);
        int totalSoldItems = soldItems;
        int totalUnsellable = unsellable;
        UUID id = player.getUniqueId();
        String name = player.getName();
        economy.deposit(id, name, roundedTotal).whenComplete((paid, error) -> afterEntity(player, () -> {
            release(player);
            if (error != null || !Boolean.TRUE.equals(paid)) {
                if (error != null) {
                    failed(state, "deposit", error);
                }
                InventoryUtil.giveBack(player, removed);
                state.messages().send(player, "sell.deposit-failed");
                playError(player, state);
                return;
            }
            for (SlotSale sale : sales) {
                log.log(state.config().transactionLog(), new TransactionLog.Event(
                        "SELL", player.getName(), sale.shopId(), sale.itemId(), sale.original().getAmount(),
                        sale.unit(), sale.total(), modifiers.multiplier(player.getUniqueId(), sale.shopId(),
                        sale.itemId(), PriceModifiers.Mode.SELL), 0d), economy);
            }
            state.messages().send(player, "sell.all-success",
                    "total", state.money().apply(roundedTotal),
                    "items", String.valueOf(totalSoldItems),
                    "unsellable", String.valueOf(totalUnsellable));
            playSound(player, state.config().sounds().sell());
        }));
    }

    // ---- sell GUI ----------------------------------------------------------

    public void openSellGui(Player player) {
        ShopState state = states.get();
        if (!player.hasPermission(PERM_SELLGUI)) {
            state.messages().send(player, "no-permission");
            return;
        }
        if (!state.config().sell().enabled()) {
            state.messages().send(player, "sellgui.disabled");
            return;
        }
        if (blockedGlobal(player, state.config())) {
            state.messages().send(player, "shop.restricted");
            playError(player, state);
            return;
        }
        closeExistingSell(player);
        show(player, ShopMenuModel.sell(state.config().sell()));
    }

    private void handleSellClick(Player player, ShopGuiHolder holder, int slot, ClickType click, boolean shift) {
        ShopMenuModel model = holder.model();
        if (slot >= model.storageSlots() && slot < model.size()) {
            if (slot == model.confirmSlot()) {
                confirmSellGui(player, holder);
            } else if (slot == model.cancelSlot()) {
                cancelSellGui(player, holder);
            }
            return;
        }
        if (slot >= 0 && slot < model.storageSlots()) {
            if (shift) {
                // Shift-clicking storage moves the stack back to the player safely.
                moveStorageToPlayer(player, holder, slot);
            } else {
                clickStorageSlot(player, holder, slot);
            }
        }
    }

    /** Bottom-inventory shift-click deposit; plain bottom clicks and drags are blocked by the listener. */
    public void depositFromPlayer(Player player, ShopGuiHolder holder, int playerSlot, ItemStack clicked) {
        if (holder.type() != ShopGuiType.SELL || clicked == null || clicked.isEmpty()) {
            return;
        }
        Inventory top = holder.inventory();
        if (top == null) {
            return;
        }
        ItemStack remaining = clicked.clone();
        int storage = holder.model().storageSlots();
        for (int slot = 0; slot < storage && remaining != null && !remaining.isEmpty(); slot++) {
            ItemStack existing = top.getItem(slot);
            int max = Math.max(1, remaining.getMaxStackSize());
            if (existing == null || existing.isEmpty()) {
                int put = Math.min(remaining.getAmount(), max);
                ItemStack placed = remaining.clone();
                placed.setAmount(put);
                top.setItem(slot, placed);
                remaining.setAmount(remaining.getAmount() - put);
                if (remaining.getAmount() <= 0) {
                    remaining = null;
                }
            } else if (existing.isSimilar(remaining) && existing.getAmount() < max) {
                int put = Math.min(remaining.getAmount(), max - existing.getAmount());
                existing.setAmount(existing.getAmount() + put);
                top.setItem(slot, existing);
                remaining.setAmount(remaining.getAmount() - put);
                if (remaining.getAmount() <= 0) {
                    remaining = null;
                }
            }
        }
        // Everything placed: clear the source slot (called on entity thread).
        if (remaining == null || remaining.isEmpty()) {
            player.getInventory().setItem(playerSlot, null);
        } else {
            player.getInventory().setItem(playerSlot, remaining);
        }
    }

    private void clickStorageSlot(Player player, ShopGuiHolder holder, int slot) {
        Inventory top = holder.inventory();
        if (top == null) {
            return;
        }
        ItemStack cursor = player.getItemOnCursor();
        ItemStack existing = top.getItem(slot);
        boolean cursorEmpty = cursor == null || cursor.isEmpty();
        boolean slotEmpty = existing == null || existing.isEmpty();
        if (cursorEmpty) {
            if (!slotEmpty) {
                top.setItem(slot, null);
                player.setItemOnCursor(existing);
            }
            return;
        }
        if (slotEmpty) {
            top.setItem(slot, cursor);
            player.setItemOnCursor(null);
            return;
        }
        if (existing.isSimilar(cursor)) {
            int max = Math.max(1, existing.getMaxStackSize());
            int move = Math.min(cursor.getAmount(), max - existing.getAmount());
            if (move > 0) {
                existing.setAmount(existing.getAmount() + move);
                top.setItem(slot, existing);
                cursor.setAmount(cursor.getAmount() - move);
                player.setItemOnCursor(cursor.getAmount() <= 0 ? null : cursor);
            }
            return;
        }
        top.setItem(slot, cursor);
        player.setItemOnCursor(existing);
    }

    private void moveStorageToPlayer(Player player, ShopGuiHolder holder, int slot) {
        Inventory top = holder.inventory();
        if (top == null) {
            return;
        }
        ItemStack stack = top.getItem(slot);
        if (stack == null || stack.isEmpty()) {
            return;
        }
        top.setItem(slot, null);
        List<ItemStack> dropped = InventoryUtil.giveBack(player, List.of(stack));
        if (!dropped.isEmpty()) {
            // Put it back when the player has no room rather than dropping on shift-click.
            top.setItem(slot, stack);
        }
    }

    public void confirmSellGui(Player player, ShopGuiHolder holder) {
        if (!holder.markClosing()) {
            return;
        }
        openMenus.remove(player.getUniqueId(), new Session(player, holder));
        ShopState state = states.get();
        List<ItemStack> contents = drainStorage(holder);
        player.closeInventory();
        if (contents.isEmpty()) {
            state.messages().send(player, "sellgui.empty");
            return;
        }
        processSellGuiContents(state, player, contents, false);
    }

    public void cancelSellGui(Player player, ShopGuiHolder holder) {
        if (!holder.markClosing()) {
            return;
        }
        openMenus.remove(player.getUniqueId(), new Session(player, holder));
        ShopState state = states.get();
        List<ItemStack> contents = drainStorage(holder);
        player.closeInventory();
        if (!contents.isEmpty()) {
            InventoryUtil.giveBack(player, contents);
            state.messages().send(player, "sellgui.returned", "items", String.valueOf(
                    contents.stream().mapToInt(ItemStack::getAmount).sum()));
        }
    }

    public void handleSellClose(Player player, ShopGuiHolder holder) {
        if (!holder.markClosing()) {
            return;
        }
        openMenus.remove(player.getUniqueId(), new Session(player, holder));
        ShopState state = states.get();
        List<ItemStack> contents = drainStorage(holder);
        if (contents.isEmpty()) {
            return;
        }
        if (!state.config().sell().autoSellOnClose()) {
            InventoryUtil.giveBack(player, contents);
            return;
        }
        processSellGuiContents(state, player, contents, true);
    }

    private List<ItemStack> drainStorage(ShopGuiHolder holder) {
        Inventory top = holder.inventory();
        List<ItemStack> out = new ArrayList<>();
        if (top == null) {
            return out;
        }
        int storage = holder.model().storageSlots();
        for (int slot = 0; slot < storage; slot++) {
            ItemStack stack = top.getItem(slot);
            if (stack != null && !stack.isEmpty()) {
                out.add(stack.clone());
                top.setItem(slot, null);
            }
        }
        return out;
    }

    private void processSellGuiContents(ShopState state, Player player, List<ItemStack> contents,
            boolean fromClose) {
        List<ItemStack> sellable = new ArrayList<>();
        List<ItemStack> unsellable = new ArrayList<>();
        List<TransactionLog.Event> events = new ArrayList<>();
        double total = 0;
        int soldItems = 0;
        for (ItemStack stack : contents) {
            Optional<SellCatalog.Quote> quote = state.catalog().quote(stack, keyResolver);
            if (quote.isEmpty()) {
                unsellable.add(stack);
                continue;
            }
            SellCatalog.Quote found = quote.get();
            double mult = modifiers.multiplier(player.getUniqueId(), found.shopId(), found.item().id(),
                    PriceModifiers.Mode.SELL);
            double unit = ShopNumbers.round(found.unitPrice() * mult);
            double value = ShopNumbers.round(unit * stack.getAmount());
            total += value;
            soldItems += stack.getAmount();
            sellable.add(stack);
            events.add(new TransactionLog.Event("SELL", player.getName(), found.shopId(), found.item().id(),
                    stack.getAmount(), unit, value, mult, 0d));
        }
        if (sellable.isEmpty()) {
            InventoryUtil.giveBack(player, unsellable);
            state.messages().send(player, "sellgui.nothing-sellable");
            playError(player, state);
            return;
        }
        double roundedTotal = ShopNumbers.round(total);
        if (!tryBusy(player)) {
            InventoryUtil.giveBack(player, contents);
            state.messages().send(player, "transaction.busy");
            return;
        }
        int totalSoldItems = soldItems;
        UUID id = player.getUniqueId();
        String name = player.getName();
        economy.deposit(id, name, roundedTotal).whenComplete((paid, error) -> afterEntity(player, () -> {
            release(player);
            if (error != null || !Boolean.TRUE.equals(paid)) {
                if (error != null) {
                    failed(state, "deposit", error);
                }
                InventoryUtil.giveBack(player, sellable);
                InventoryUtil.giveBack(player, unsellable);
                state.messages().send(player, "sell.deposit-failed");
                playError(player, state);
                return;
            }
            InventoryUtil.giveBack(player, unsellable);
            state.messages().send(player, "sell.sellgui-success",
                    "total", state.money().apply(roundedTotal),
                    "items", String.valueOf(totalSoldItems),
                    "unsellable", String.valueOf(unsellable.stream().mapToInt(ItemStack::getAmount).sum()));
            playSound(player, state.config().sounds().sell());
            for (TransactionLog.Event event : events) {
                log.log(state.config().transactionLog(), event, economy);
            }
        }));
    }

    // ---- worth and check ---------------------------------------------------

    public void worthHand(Player player) {
        ShopState state = states.get();
        if (!player.hasPermission(PERM_WORTH)) {
            state.messages().send(player, "no-permission");
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held == null || held.isEmpty()) {
            state.messages().send(player, "worth.hand-empty");
            return;
        }
        Optional<SellCatalog.Quote> quote = state.catalog().quote(held, keyResolver);
        if (quote.isEmpty()) {
            state.messages().send(player, "worth.hand-nothing", "item", materialName(held));
            return;
        }
        SellCatalog.Quote found = quote.get();
        double mult = modifiers.multiplier(player.getUniqueId(), found.shopId(), found.item().id(),
                PriceModifiers.Mode.SELL);
        double unit = ShopNumbers.round(found.unitPrice() * mult);
        double total = ShopNumbers.round(unit * held.getAmount());
        state.messages().send(player, "worth.hand",
                "item", materialName(held), "amount", String.valueOf(held.getAmount()),
                "unit", state.money().apply(unit), "total", state.money().apply(total));
    }

    public void openWorth(Player player) {
        openWorth(player, 0);
    }

    public void openWorth(Player player, int page) {
        ShopState state = states.get();
        if (!player.hasPermission(PERM_WORTH)) {
            state.messages().send(player, "no-permission");
            return;
        }
        List<ShopMenuModel.Entry> entries = worthEntries(state, player);
        if (entries.isEmpty()) {
            state.messages().send(player, "worth.empty");
            return;
        }
        double total = entries.stream().mapToDouble(ShopMenuModel.Entry::money).sum();
        closeExistingSell(player);
        show(player, ShopMenuModel.worth(state.config().worth(), entries, page, ShopNumbers.round(total)));
    }

    private List<ShopMenuModel.Entry> worthEntries(ShopState state, Player player) {
        List<ShopMenuModel.Entry> entries = new ArrayList<>();
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (ItemStack stack : contents) {
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            Optional<SellCatalog.Quote> quote = state.catalog().quote(stack, keyResolver);
            if (quote.isEmpty()) {
                continue;
            }
            SellCatalog.Quote found = quote.get();
            double mult = modifiers.multiplier(player.getUniqueId(), found.shopId(), found.item().id(),
                    PriceModifiers.Mode.SELL);
            double unit = ShopNumbers.round(found.unitPrice() * mult);
            double total = ShopNumbers.round(unit * stack.getAmount());
            entries.add(new ShopMenuModel.Entry(ShopMenuModel.Kind.WORTH_ITEM, 0, found.shopId(),
                    found.item().id(), stack.getAmount(), total));
        }
        return entries;
    }

    /** {@code /shop worth}: held stack sell value. */
    public void shopWorth(Player player) {
        worthHand(player);
    }

    /** {@code /shop check}: details and base/adjusted prices for the held item. */
    public void checkHeld(Player player, CommandSender replyTo) {
        ShopState state = states.get();
        if (!player.hasPermission(PERM_CHECK)) {
            state.messages().send(replyTo == null ? player : replyTo, "no-permission");
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        CommandSender target = replyTo == null ? player : replyTo;
        if (held == null || held.isEmpty()) {
            state.messages().send(target, "check.hand-empty");
            return;
        }
        SellCatalog.ItemKey key = keyResolver.keyOf(held);
        if (key == null) {
            state.messages().send(target, "check.none", "item", materialName(held));
            return;
        }
        for (ShopDefinition shop : state.registry().shops()) {
            for (ShopItem item : shop.items()) {
                if (item.product().material() != key.material()) {
                    continue;
                }
                if (item.product().customModelData() != null
                        && !item.product().customModelData().equals(key.customModelData())) {
                    continue;
                }
                double buyMult = modifiers.multiplier(player.getUniqueId(), shop.id(), item.id(),
                        PriceModifiers.Mode.BUY);
                double sellMult = modifiers.multiplier(player.getUniqueId(), shop.id(), item.id(),
                        PriceModifiers.Mode.SELL);
                String buy = item.hasBuy() ? state.money().apply(item.buyPrice()) : "-";
                String sell = item.hasSell() ? state.money().apply(item.sellPrice()) : "-";
                String buyAdj = item.hasBuy()
                        ? state.money().apply(ShopNumbers.round(item.buyPrice() * buyMult)) : "-";
                String sellAdj = item.hasSell()
                        ? state.money().apply(ShopNumbers.round(item.sellPrice() * sellMult)) : "-";
                state.messages().send(target, "check.found",
                        "item", item.id(), "amount", String.valueOf(held.getAmount()),
                        "bundles", String.valueOf(item.bundleSize()),
                        "shop", shop.id(), "buy", buy, "sell", sell,
                        "buy_mod", buyAdj, "sell_mod", sellAdj,
                        "buy_multiplier", String.valueOf(buyMult),
                        "sell_multiplier", String.valueOf(sellMult));
                return;
            }
        }
        state.messages().send(target, "check.none", "item", materialName(held));
    }

    // ---- permissions/restrictions/helpers ---------------------------------

    private static boolean canAccess(Player player, ShopDefinition shop) {
        return !shop.requiresPermission() || player.hasPermission(shop.permission());
    }

    private static boolean canUseItem(Player player, ShopItem item) {
        return !item.requiresPermission() || player.hasPermission(item.permission());
    }

    private static boolean blocked(Player player, ShopConfig config, ShopDefinition shop) {
        if (player.hasPermission(PERM_BYPASS)) {
            return false;
        }
        if (shop != null) {
            if (shop.disabledWorlds().contains(currentWorld(player))) {
                return true;
            }
            if (shop.disabledGamemodes().contains(currentGamemode(player))) {
                return true;
            }
        }
        return blockedGlobal(player, config);
    }

    private static boolean blockedGlobal(Player player, ShopConfig config) {
        if (player.hasPermission(PERM_BYPASS)) {
            return false;
        }
        if (config.disabledWorlds().contains(currentWorld(player))) {
            return true;
        }
        return config.disabledGamemodes().contains(currentGamemode(player));
    }

    private static String currentWorld(Player player) {
        return player.getWorld() == null ? "" : player.getWorld().getName();
    }

    private static String currentGamemode(Player player) {
        GameMode mode = player.getGameMode();
        return mode == null ? "" : mode.name();
    }

    private void playSound(Player player, String soundName) {
        if (soundName == null || soundName.isBlank() || Bukkit.getServer() == null) {
            return;
        }
        try {
            org.bukkit.Sound sound = org.bukkit.Sound.valueOf(soundName);
            if (sound != null && player.getLocation() != null) {
                player.playSound(player.getLocation(), sound, 1.0f, 1.0f);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Unknown sounds are silent; Sound is cosmetic.
        }
    }

    private void playError(Player player, ShopState state) {
        playSound(player, state.config().sounds().error());
    }

    private void failed(ShopState state, String action, Throwable error) {
        logger.log(Level.WARNING, "shop: " + action + " failed", error);
    }

    private static String materialName(ItemStack stack) {
        try {
            Material material = stack.getType();
            return material == null ? "item" : material.name().toLowerCase(Locale.ROOT);
        } catch (RuntimeException ex) {
            return "item";
        }
    }

    /** Closes every open shop screen, returning sell GUI contents safely. */
    public void deactivate() {
        ShopState state = states.get();
        for (Session session : List.copyOf(openMenus.values())) {
            try {
                if (session.holder().type() == ShopGuiType.SELL && session.holder().markClosing()) {
                    List<ItemStack> contents = drainStorage(session.holder());
                    session.player().closeInventory();
                    if (!contents.isEmpty()) {
                        InventoryUtil.giveBack(session.player(), contents);
                    }
                }
            } catch (RuntimeException ex) {
                logger.log(Level.WARNING, "shop: failed to close a menu while disabling", ex);
            }
        }
        openMenus.clear();
        busy.clear();
    }
}
