package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.module.modules.economy.MoneyProvider;
import dev.sparklee.core.testsupport.StubItem;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

final class KitsV2TestSupport {

    private KitsV2TestSupport() {
    }

    static KitItemFactory stubFactory() {
        return (kit, ignored) -> {
            List<ItemStack> out = new ArrayList<>();
            for (KitItem item : kit.items()) {
                out.add(new StubItem(kit.id() + ":" + item.material().name(), item.amount()));
            }
            return out;
        };
    }

    static String plain(Component component) {
        return component == null ? "" : PlainTextComponentSerializer.plainText().serialize(component);
    }

    static List<String> plain(List<Component> components) {
        return components == null ? List.of() : components.stream().map(KitsV2TestSupport::plain).toList();
    }

    static <T> T await(java.util.concurrent.CompletableFuture<T> future) throws Exception {
        return future.get(5, java.util.concurrent.TimeUnit.SECONDS);
    }

    static boolean awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10L);
        }
        return condition.getAsBoolean();
    }

    static final class RecordingGuiView implements KitGuiView {

        final List<Open> opens = new ArrayList<>();
        final List<Preview> previews = new ArrayList<>();
        final List<Edit> edits = new ArrayList<>();

        record Open(Player player, KitGuiSession session) {
        }

        record Preview(Player player, KitDefinition kit, List<ItemStack> items) {
        }

        record Edit(Player player, KitEditSession session) {
        }

        @Override
        public synchronized void open(Player player, KitGuiSession session) {
            opens.add(new Open(player, session));
        }

        @Override
        public synchronized void openPreview(Player player, KitDefinition kit, List<ItemStack> items) {
            previews.add(new Preview(player, kit, List.copyOf(items)));
        }

        @Override
        public synchronized void openEditor(Player player, KitEditSession session) {
            edits.add(new Edit(player, session));
        }

        synchronized KitGuiSession lastSession() {
            return opens.isEmpty() ? null : opens.get(opens.size() - 1).session();
        }

        synchronized int openCount() {
            return opens.size();
        }
    }

    static final class FakeBank implements MoneyProvider {

        double balance;
        boolean failWithdraw;
        final List<Double> withdraws = new ArrayList<>();
        final List<Double> deposits = new ArrayList<>();

        @Override
        public String id() {
            return "fake";
        }

        @Override
        public String displayName() {
            return "Fake Bank";
        }

        @Override
        public String format(double amount) {
            return "$" + amount;
        }

        @Override
        public CompletableFuture<Double> balance(UUID account, String name) {
            return CompletableFuture.completedFuture(balance);
        }

        @Override
        public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
            deposits.add(amount);
            balance += amount;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
            withdraws.add(amount);
            if (failWithdraw) {
                return CompletableFuture.failedFuture(new IllegalStateException("bank unavailable"));
            }
            if (amount > balance) {
                return CompletableFuture.completedFuture(false);
            }
            balance -= amount;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
            balance = amount;
            return CompletableFuture.completedFuture(true);
        }
    }

    static final class DropWorld {

        final List<ItemStack> drops = new ArrayList<>();
        boolean failDrops;
        final World world;

        DropWorld() {
            this.world = (World) Proxy.newProxyInstance(
                    World.class.getClassLoader(),
                    new Class<?>[] {World.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getName" -> "dropworld";
                        case "dropItemNaturally" -> {
                            if (failDrops) {
                                yield null;
                            }
                            ItemStack stack = (ItemStack) args[1];
                            drops.add(stack.clone());
                            yield (Item) Proxy.newProxyInstance(
                                    Item.class.getClassLoader(),
                                    new Class<?>[] {Item.class},
                                    (itemProxy, itemMethod, itemArgs) -> switch (itemMethod.getName()) {
                                        case "remove" -> null;
                                        case "toString" -> "FakeDroppedItem(" + stack + ")";
                                        case "hashCode" -> System.identityHashCode(itemProxy);
                                        case "equals" -> itemProxy == itemArgs[0];
                                        default -> null;
                                    });
                        }
                        case "getPlayers", "getEntities" -> List.of();
                        case "toString" -> "DropWorld";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> null;
                    });
        }
    }
}
