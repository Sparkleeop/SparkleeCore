package dev.sparklee.core.module.modules.economy;

import dev.sparklee.api.PlatformType;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Picks the single active money provider for the economy module.
 *
 * <p>{@code auto} prefers Vault on Paper and VaultUnlocked on Folia, tries the
 * other one next, and finally falls back to SparkleeEconomy. A forced mode
 * only accepts that exact provider and fails with a clear message when it is
 * not available, so a server owner never silently gets a different economy.
 */
final class EconomySelector {

    /** Finds live Vault / VaultUnlocked providers; implementations return null when absent. */
    interface ProviderLookup {
        MoneyProvider vault();

        MoneyProvider vaultUnlocked();
    }

    private EconomySelector() {
    }

    static MoneyProvider select(
            EconomyConfig.Mode mode,
            PlatformType platform,
            ProviderLookup lookup,
            Supplier<MoneyProvider> sparklee) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(lookup, "lookup");
        Objects.requireNonNull(sparklee, "sparklee");
        return switch (mode) {
            case SPARKLEE -> requireSparklee(sparklee);
            case VAULT -> require(lookup.vault(), "vault", "Vault");
            case VAULTUNLOCKED -> require(lookup.vaultUnlocked(), "vaultunlocked", "VaultUnlocked");
            case AUTO -> auto(platform, lookup, sparklee);
        };
    }

    private static MoneyProvider auto(
            PlatformType platform,
            ProviderLookup lookup,
            Supplier<MoneyProvider> sparklee) {
        boolean folia = platform == PlatformType.FOLIA;
        MoneyProvider preferred = folia ? lookup.vaultUnlocked() : lookup.vault();
        if (preferred != null) {
            return preferred;
        }
        MoneyProvider alternate = folia ? lookup.vault() : lookup.vaultUnlocked();
        if (alternate != null) {
            return alternate;
        }
        return requireSparklee(sparklee);
    }

    private static MoneyProvider requireSparklee(Supplier<MoneyProvider> sparklee) {
        MoneyProvider provider = sparklee.get();
        if (provider == null) {
            throw new IllegalStateException("SparkleeEconomy provider could not be created");
        }
        return provider;
    }

    private static MoneyProvider require(MoneyProvider provider, String mode, String product) {
        if (provider == null) {
            throw new IllegalStateException(
                    "economy mode '" + mode + "' was forced but no " + product + " economy provider is available");
        }
        return provider;
    }
}
