package dev.sparklee.core.module.modules.economy;

/**
 * Looks up the Vault and VaultUnlocked economy services on the running server.
 * Both adapter classes are isolated behind try/catch: when the matching API
 * classes are not on the classpath, that provider is simply unavailable.
 */
final class BukkitProviderLookup implements EconomySelector.ProviderLookup {

    @Override
    public MoneyProvider vault() {
        try {
            return VaultMoneyProvider.detect();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public MoneyProvider vaultUnlocked() {
        try {
            return VaultUnlockedMoneyProvider.detect();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
