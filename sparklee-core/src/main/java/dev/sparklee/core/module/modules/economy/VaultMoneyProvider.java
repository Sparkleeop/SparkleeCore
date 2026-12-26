package dev.sparklee.core.module.modules.economy;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Thin adapter over the legacy Vault economy API
 * ({@code net.milkbowl.vault.economy.Economy}), which Vault registers on
 * Paper and VaultUnlocked still exposes for compatible providers.
 *
 * <p>The Vault classes are optional at runtime: {@link #detect()} is only
 * called inside a try/catch by the provider lookup, so a server without Vault
 * never fails to load the economy module.
 */
final class VaultMoneyProvider implements MoneyProvider {

    static final String ID = "vault";
    private static final String API_CLASS = "net.milkbowl.vault.economy.Economy";

    private final net.milkbowl.vault.economy.Economy economy;
    private final Function<UUID, OfflinePlayer> players;

    VaultMoneyProvider(net.milkbowl.vault.economy.Economy economy, Function<UUID, OfflinePlayer> players) {
        this.economy = Objects.requireNonNull(economy, "economy");
        this.players = Objects.requireNonNull(players, "players");
    }

    /** Finds the active Vault economy service, or returns {@code null} when there is none. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static MoneyProvider detect() {
        try {
            Class<?> api = Class.forName(API_CLASS, false, VaultMoneyProvider.class.getClassLoader());
            RegisteredServiceProvider<?> registration =
                    Bukkit.getServer().getServicesManager().getRegistration((Class) api);
            if (registration == null) {
                return null;
            }
            Object provider = registration.getProvider();
            if (!api.isInstance(provider)) {
                return null;
            }
            return new VaultMoneyProvider((net.milkbowl.vault.economy.Economy) provider, Bukkit::getOfflinePlayer);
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
            String formatted = economy.format(amount);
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
            OfflinePlayer player = player(account);
            ensureAccount(player);
            return economy.getBalance(player);
        });
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requirePositive(amount);
        return MoneyProvider.sync(() -> {
            OfflinePlayer player = player(account);
            ensureAccount(player);
            return economy.depositPlayer(player, amount).transactionSuccess();
        });
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requirePositive(amount);
        return MoneyProvider.sync(() -> {
            OfflinePlayer player = player(account);
            ensureAccount(player);
            return economy.withdrawPlayer(player, amount).transactionSuccess();
        });
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> set(UUID account, String name, double amount) {
        Objects.requireNonNull(account, "account");
        Amounts.requireNonNegative(amount);
        return MoneyProvider.sync(() -> {
            OfflinePlayer player = player(account);
            ensureAccount(player);
            double current = economy.getBalance(player);
            if (Double.compare(current, amount) == 0) {
                return true;
            }
            if (current > amount) {
                return economy.withdrawPlayer(player, current - amount).transactionSuccess();
            }
            return economy.depositPlayer(player, amount - current).transactionSuccess();
        });
    }

    private OfflinePlayer player(UUID account) {
        OfflinePlayer player = players.apply(account);
        if (player == null) {
            throw new IllegalStateException("no offline player available for " + account);
        }
        return player;
    }

    private void ensureAccount(OfflinePlayer player) {
        if (!economy.hasAccount(player)) {
            economy.createPlayerAccount(player);
        }
    }
}
