package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.module.modules.economy.MoneyProvider;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** One configured currency bound to a live provider, or marked unavailable with a clear reason. */
public final class CurrencyWallet {

    private final CurrencySettings settings;
    private final MoneyProvider provider;
    private final String unavailableReason;
    private final MoneyProvider defaultProvider;
    private final FormattingSettings formatting;
    private final boolean providerFormatByDefault;

    CurrencyWallet(
            CurrencySettings settings,
            MoneyProvider provider,
            String unavailableReason,
            MoneyProvider defaultProvider,
            FormattingSettings formatting,
            boolean providerFormatByDefault) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.provider = provider;
        this.unavailableReason = unavailableReason == null ? "" : unavailableReason;
        this.defaultProvider = defaultProvider;
        this.formatting = formatting == null ? FormattingSettings.defaults() : formatting;
        this.providerFormatByDefault = providerFormatByDefault;
    }

    public CurrencySettings settings() {
        return settings;
    }

    public String id() {
        return settings.id();
    }

    public boolean available() {
        return provider != null && availableProvider();
    }

    private boolean availableProvider() {
        return unavailableReason.isEmpty();
    }

    public String unavailableReason() {
        return unavailableReason;
    }

    public String symbol() {
        return settings.symbol().isEmpty() ? "money" : settings.symbol();
    }

    public String format(double amount) {
        return MoneyFormatter.format(amount, settings, defaultProvider, formatting, providerFormatByDefault);
    }

    public String formatExact(double amount) {
        return MoneyFormatter.formatExact(amount, settings, defaultProvider, providerFormatByDefault);
    }

    public CompletableFuture<Double> balance(UUID account, String name) {
        if (!available()) {
            return CompletableFuture.failedFuture(new IllegalStateException(unavailableReason));
        }
        return provider.balance(account, name);
    }

    public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
        if (!available()) {
            return CompletableFuture.failedFuture(new IllegalStateException(unavailableReason));
        }
        return provider.deposit(account, name, amount);
    }

    public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
        if (!available()) {
            return CompletableFuture.failedFuture(new IllegalStateException(unavailableReason));
        }
        return provider.withdraw(account, name, amount);
    }
}
