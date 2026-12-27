package dev.sparklee.core.module.modules.shop;

import dev.sparklee.core.module.modules.economy.MoneyProvider;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.testsupport.StubItem;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;

/** Shared stubs for shop unit tests: fake inventory, view, item factory and economy. */
final class ShopTestSupport {

    private ShopTestSupport() {
    }

    static final SellCatalog.KeyResolver RESOLVER = SellCatalog.materialResolver(Material::matchMaterial);

    static Inventory inventory(InventoryHolder holder, int size) {
        ItemStack[] items = new ItemStack[size];
        return (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(),
                new Class<?>[] {Inventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getHolder" -> holder;
                    case "getSize" -> size;
                    case "getType" -> InventoryType.CHEST;
                    case "getItem" -> {
                        int slot = (Integer) args[0];
                        yield slot >= 0 && slot < size ? items[slot] : null;
                    }
                    case "setItem" -> {
                        int slot = (Integer) args[0];
                        if (slot >= 0 && slot < size) {
                            items[slot] = (ItemStack) args[1];
                        }
                        yield null;
                    }
                    case "clear" -> {
                        java.util.Arrays.fill(items, null);
                        yield null;
                    }
                    case "getMaxStackSize" -> 64;
                    case "getViewers" -> List.of();
                    case "getLocation" -> null;
                    case "contains" -> {
                        ItemStack wanted = (ItemStack) args[0];
                        boolean found = false;
                        for (ItemStack item : items) {
                            if (wanted == null ? item == null : item != null && item.isSimilar(wanted)) {
                                found = true;
                                break;
                            }
                        }
                        yield found;
                    }
                    case "toString" -> "FakeShopInventory(" + size + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    static InventoryView view(Inventory top, Inventory bottom, Player player) {
        int topSize = top.getSize();
        return (InventoryView) Proxy.newProxyInstance(
                InventoryView.class.getClassLoader(),
                new Class<?>[] {InventoryView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getTopInventory" -> top;
                    case "getBottomInventory" -> bottom;
                    case "getPlayer" -> player;
                    case "getInventory" -> args != null && args.length == 1 && args[0] instanceof Integer raw
                            ? (raw >= 0 && raw < topSize ? top : bottom) : null;
                    case "getType" -> InventoryType.CHEST;
                    case "getSlotType" -> InventoryType.SlotType.CONTAINER;
                    case "getTitle", "getOriginalTitle" -> "SHOP";
                    case "convertSlot" -> args != null && args.length == 1 ? args[0] : 0;
                    case "countSlots" -> topSize + bottom.getSize();
                    case "toString" -> "FakeShopView";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    static InventoryClickEvent click(InventoryView view, int rawSlot, ClickType click, InventoryAction action) {
        return new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot, click, action);
    }

    static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(org.bukkit.command.CommandSender sender, String label, String[] args) {
                return false;
            }

            @Override
            public String toString() {
                return "FakeCommand(" + name + ")";
            }
        };
    }

    /** Renders stub products; metadata is exercised by production code and smoke. */
    static final class StubFactory implements ShopItemFactory {
        @Override
        public ItemStack create(ItemSpec spec, Player viewer, String... placeholders) {
            return new StubItem(spec.material().name(), spec.amount());
        }

        @Override
        public ItemStack icon(ShopIcon icon, Player viewer, String fallbackNameKey, String fallbackLoreKey,
                String... placeholders) {
            return new StubItem(icon.material().name(), 1);
        }

        @Override
        public ItemStack decorate(ItemStack base, Player viewer, String nameTemplate,
                List<String> loreTemplates, String... placeholders) {
            return base == null ? new StubItem("STONE", 1) : base.clone();
        }

        @Override
        public void open(Player player, ShopGuiHolder holder, Inventory inventory) {
            holder.setInventory(inventory);
            player.openInventory(inventory);
        }
    }

    static final class RecordingView implements ShopView {
        record Opened(Player player, ShopMenuModel model, ShopGuiHolder holder) {
        }

        private final List<Opened> opened = new ArrayList<>();

        @Override
        public ShopGuiHolder open(Player player, ShopMenuModel model, ShopState state) {
            ShopGuiHolder holder = new ShopGuiHolder(model);
            Inventory inventory = inventory(holder, model.size());
            holder.setInventory(inventory);
            player.openInventory(inventory);
            opened.add(new Opened(player, model, holder));
            return holder;
        }

        Opened last() {
            return opened.get(opened.size() - 1);
        }

        int count() {
            return opened.size();
        }
    }

    /** In-memory economy with failure hooks copied in spirit from the auctionhouse tests. */
    static final class FakeShopEconomy implements MoneyProvider {
        private final Map<UUID, Double> balances = new ConcurrentHashMap<>();
        final AtomicInteger depositCalls = new AtomicInteger();
        final AtomicInteger withdrawCalls = new AtomicInteger();
        volatile boolean failAllDeposits;
        volatile boolean failAllWithdraws;
        volatile Consumer<UUID> afterWithdraw = account -> {
        };
        volatile Consumer<UUID> afterDeposit = account -> {
        };

        FakeShopEconomy set(UUID account, double balance) {
            balances.put(account, balance);
            return this;
        }

        double balanceOf(UUID account) {
            return balances.getOrDefault(account, 0.0);
        }

        @Override
        public String id() {
            return "fake";
        }

        @Override
        public String displayName() {
            return "FakeShopEconomy";
        }

        @Override
        public String format(double amount) {
            return String.format(Locale.ROOT, "$%.2f", amount);
        }

        @Override
        public CompletableFuture<Double> balance(UUID account, String name) {
            return CompletableFuture.completedFuture(balanceOf(account));
        }

        @Override
        public synchronized CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
            depositCalls.incrementAndGet();
            if (failAllDeposits || amount < 0 || !Double.isFinite(amount)) {
                return CompletableFuture.completedFuture(false);
            }
            balances.merge(account, amount, Double::sum);
            afterDeposit.accept(account);
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public synchronized CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
            withdrawCalls.incrementAndGet();
            if (failAllWithdraws || amount < 0 || !Double.isFinite(amount) || balanceOf(account) < amount) {
                return CompletableFuture.completedFuture(false);
            }
            balances.merge(account, -amount, Double::sum);
            afterWithdraw.accept(account);
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
            balances.put(account, amount);
            return CompletableFuture.completedFuture(true);
        }
    }

    static ShopState state(ShopConfig config, ShopRegistry registry, Messages messages, MoneyProvider economy) {
        return new ShopState(config, registry, new SellCatalog(registry, RESOLVER), messages,
                new StubFactory(), economy::format, 1.0d, 1.0d);
    }

    static StubItem item(String tag, int amount) {
        return new StubItem(tag, amount);
    }
}
