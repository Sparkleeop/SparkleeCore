package dev.sparklee.core.module.modules.economy;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Thin adapter over the VaultUnlocked economy API
 * ({@code net.milkbowl.vault2.economy.Economy}), preferred on Folia.
 *
 * <p>The VaultUnlocked classes are optional at runtime: {@link #detect()} is
 * only called inside a try/catch by the provider lookup, so a server without
 * VaultUnlocked never fails to load the economy module.
 */
final class VaultUnlockedMoneyProvider implements MoneyProvider {

    static final String ID = "vaultunlocked";
    /** Plugin name passed to VaultUnlocked, used for logging/diagnostics by providers. */
    static final String PLUGIN_NAME = "SparkleeCore";
    private static final String API_CLASS = "net.milkbowl.vault2.economy.Economy";

    private final net.milkbowl.vault2.economy.Economy economy;

    VaultUnlockedMoneyProvider(net.milkbowl.vault2.economy.Economy economy) {
        this.economy = Objects.requireNonNull(economy, "economy");
    }

    /** Finds the active VaultUnlocked economy service, or returns {@code null} when there is none. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static MoneyProvider detect() {
        try {
            Class<?> api = Class.forName(API_CLASS, false, VaultUnlockedMoneyProvider.class.getClassLoader());
            RegisteredServiceProvider<?> registration =
                    Bukkit.getServer().getServicesManager().getRegistration((Class) api);
            if (registration == null) {
                return null;
            }
            Object provider = registration.getProvider();
            if (!api.isInstance(provider)) {
                return null;
            }
            return new VaultUnlockedMoneyProvider((net.milkbowl.vault2.economy.Economy) provider);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return economy.getName();
    }

    @Override
    public String format(double amount) {
        try {
            String formatted = economy.format(PLUGIN_NAME, BigDecimal.valueOf(amount));
            if (formatted != null && !formatted.isBlank()) {
                return formatted;
            }
        } catch (Throwable ignored) {
            // Fall back to a plain representation below.
        }
        return String.format(Locale.ROOT, "%.2f", amount);
    }

    @Override
    public java.util.concurrent.CompletableFuture<Double> balance(UUID account, String name) {
        Objects.requireNonNull(account, "account");
        return MoneyProvider.sync(() -> {
            ensureAccount(account, name);
            BigDecimal balance = economy.balance(PLUGIN_NAME, account);
            return balance == null ? 0.0 : balance.doubleValue();
        });
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requirePositive(amount);
        return MoneyProvider.sync(() -> {
            ensureAccount(account, name);
            return economy.deposit(PLUGIN_NAME, account, BigDecimal.valueOf(amount)).transactionSuccess();
        });
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requirePositive(amount);
        return MoneyProvider.sync(() -> {
            ensureAccount(account, name);
            return economy.withdraw(PLUGIN_NAME, account, BigDecimal.valueOf(amount)).transactionSuccess();
        });
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> set(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requireNonNegative(amount);
        return MoneyProvider.sync(() -> {
            ensureAccount(account, name);
            return economy.set(PLUGIN_NAME, account, BigDecimal.valueOf(amount)).transactionSuccess();
        });
    }

    private void ensureAccount(UUID account, String name) {
        if (economy.hasAccount(account)) {
            return;
        }
        String owner = name == null || name.isBlank() ? account.toString() : name.trim();
        economy.createAccount(account, owner, true);
    }
}
