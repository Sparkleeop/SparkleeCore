package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.module.modules.economy.MoneyProvider;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** In-memory {@link MoneyProvider} double with failure switches for payout/refund tests. */
final class FakeEconomy implements MoneyProvider {

    private final Map<UUID, Double> balances = new ConcurrentHashMap<>();
    private volatile String providerId = "fake";
    private final Set<UUID> failingDeposits = ConcurrentHashMap.newKeySet();
    final AtomicInteger depositCalls = new AtomicInteger();
    final AtomicInteger withdrawCalls = new AtomicInteger();
    volatile boolean failAllDeposits;
    volatile boolean failAllWithdraws;
    volatile Consumer<UUID> afterWithdraw = account -> {
    };
    volatile Consumer<UUID> afterDeposit = account -> {
    };

    FakeEconomy set(UUID account, double balance) {
        balances.put(account, balance);
        return this;
    }

    double balanceOf(UUID account) {
        return balances.getOrDefault(account, 0.0);
    }

    FakeEconomy failDepositsFor(UUID account) {
        failingDeposits.add(account);
        return this;
    }

    FakeEconomy allowDepositsFor(UUID account) {
        failingDeposits.remove(account);
        return this;
    }

    FakeEconomy id(String id) {
        this.providerId = id;
        return this;
    }

    @Override
    public String id() {
        return providerId;
    }

    @Override
    public String displayName() {
        return "FakeEconomy";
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
        if (failAllDeposits || failingDeposits.contains(account)) {
            return CompletableFuture.completedFuture(false);
        }
        if (amount < 0 || !Double.isFinite(amount)) {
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
