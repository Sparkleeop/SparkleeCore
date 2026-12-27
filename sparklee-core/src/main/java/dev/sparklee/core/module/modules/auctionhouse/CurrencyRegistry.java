package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.module.modules.economy.MoneyProvider;
import dev.sparklee.core.module.modules.economy.SparkleeCurrencyProvider;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * Binds each configured currency to a money backend:
 *
 * <ul>
 *   <li>{@code shared}: exactly the provider selected by the economy module;</li>
 *   <li>{@code sparklee}: an extra built-in database ledger currency keyed by
 *       currency id, with atomic conditional withdrawal;</li>
 *   <li>{@code vault}/{@code vaultunlocked}: only when that provider is the
 *       active shared one;</li>
 *   <li>{@code placeholder}: unavailable with a clear reason because
 *       PlaceholderAPI exposes read-only placeholders, not atomic transactions.</li>
 * </ul>
 */
public final class CurrencyRegistry {

    public static final String PLACEHOLDER_REASON =
            "placeholder-backed currencies are unavailable: PlaceholderAPI only reads values and has no atomic debit/credit API";

    private final Map<String, CurrencyWallet> wallets;
    private final String defaultCurrency;

    private CurrencyRegistry(Map<String, CurrencyWallet> wallets, String defaultCurrency) {
        this.wallets = Collections.unmodifiableMap(new LinkedHashMap<>(wallets));
        this.defaultCurrency = defaultCurrency;
    }

    public static CurrencyRegistry from(
            AuctionHouseConfig config, EconomyService economyService, DatabaseService database, Logger logger) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(economyService, "economyService");
        Map<String, CurrencyWallet> wallets = new LinkedHashMap<>();
        MoneyProvider active = economyService.provider();
        for (CurrencySettings configured : config.enabledCurrencies()) {
            CurrencySettings settings = configured;
            String backend = configured.backend();
            String reason = "";
            MoneyProvider provider = null;
            boolean providerFormat = false;
            switch (backend) {
                case "shared" -> {
                    provider = active;
                    providerFormat = true;
                    if (provider == null) {
                        reason = "the shared economy provider is not active";
                    }
                }
                case "sparklee" -> {
                    if (database == null) {
                        reason = "sparklee ledger currency needs the shared database service";
                    } else {
                        try {
                            String resolvedSymbol = configured.symbol().isEmpty()
                                    ? configured.displayName() : configured.symbol();
                            if (configured.symbol().isEmpty()) {
                                settings = configured.withSymbol(resolvedSymbol);
                            }
                            String currencyId = configured.id();
                            SparkleeCurrencyProvider ledger = new SparkleeCurrencyProvider(
                                    database, currencyId, configured.startingBalance(), resolvedSymbol);
                            ledger.ready().whenComplete((ignored, error) -> {
                                if (error != null && logger != null) {
                                    logger.warning("auctionhouse: currency ledger schema failed for " + currencyId);
                                }
                            });
                            provider = ledger;
                        } catch (RuntimeException ex) {
                            reason = "could not create sparklee ledger currency: " + ex.getMessage();
                        }
                    }
                }
                case "vault", "vaultunlocked" -> {
                    provider = active;
                    providerFormat = true;
                    if (provider == null) {
                        reason = "the shared economy provider is not active";
                    } else if (!provider.id().equalsIgnoreCase(backend)) {
                        reason = "requested " + backend + " provider, but the active economy provider is " + provider.id();
                    }
                }
                case "placeholder" -> reason = PLACEHOLDER_REASON;
                default -> reason = "unknown backend '" + backend + "'";
            }
            if (!reason.isEmpty()) {
                provider = null;
            }
            wallets.put(settings.id(), new CurrencyWallet(
                    settings, provider, reason, active, config.formatting(), providerFormat));
        }
        if (wallets.isEmpty()) {
            throw new IllegalStateException("auctionhouse has no enabled currencies configured");
        }
        return new CurrencyRegistry(wallets, config.defaultCurrency());
    }

    /** Test/legacy adapter: all configured currencies use this one already-selected provider. */
    public static CurrencyRegistry single(MoneyProvider provider, AuctionHouseConfig config) {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(config, "config");
        Map<String, CurrencyWallet> wallets = new LinkedHashMap<>();
        for (CurrencySettings settings : config.enabledCurrencies()) {
            boolean providerFormat = settings.symbol().isEmpty();
            wallets.put(settings.id(), new CurrencyWallet(settings, provider, "", provider,
                    config.formatting(), providerFormat));
        }
        return new CurrencyRegistry(wallets, config.defaultCurrency());
    }

    public CurrencyWallet defaultWallet() {
        CurrencyWallet wallet = wallets.get(defaultCurrency);
        if (wallet == null) {
            throw new IllegalStateException("default currency '" + defaultCurrency + "' is not configured");
        }
        return wallet;
    }

    public String defaultCurrency() {
        return defaultCurrency;
    }

    public CurrencyWallet wallet(String id) {
        if (id == null || id.isBlank()) {
            return defaultWallet();
        }
        return wallets.get(id.trim().toLowerCase(java.util.Locale.ROOT));
    }

    /** Wallet for a listing/payout row; unknown legacy ids fall back to the default wallet. */
    public CurrencyWallet walletOrDefault(String id) {
        CurrencyWallet found = id == null ? null : wallets.get(id.trim().toLowerCase(java.util.Locale.ROOT));
        return found == null ? defaultWallet() : found;
    }

    public Map<String, CurrencyWallet> wallets() {
        return wallets;
    }
}
