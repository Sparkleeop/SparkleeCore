package dev.sparklee.core.module.modules.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class EconomySelectorTest {

    private static final class NamedProvider implements MoneyProvider {
        private final String id;

        NamedProvider(String id) {
            this.id = id;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return id;
        }

        @Override
        public String format(double amount) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<Double> balance(UUID account, String name) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeLookup implements EconomySelector.ProviderLookup {
        MoneyProvider vault;
        MoneyProvider vaultUnlocked;
        final AtomicInteger vaultCalls = new AtomicInteger();
        final AtomicInteger vaultUnlockedCalls = new AtomicInteger();

        @Override
        public MoneyProvider vault() {
            vaultCalls.incrementAndGet();
            return vault;
        }

        @Override
        public MoneyProvider vaultUnlocked() {
            vaultUnlockedCalls.incrementAndGet();
            return vaultUnlocked;
        }
    }

    @Test
    void autoPrefersVaultOnPaperAndFallsBackToVaultUnlockedThenSparklee() {
        NamedProvider vault = new NamedProvider("vault");
        NamedProvider unlocked = new NamedProvider("vaultunlocked");
        NamedProvider sparklee = new NamedProvider("sparklee");

        FakeLookup both = new FakeLookup();
        both.vault = vault;
        both.vaultUnlocked = unlocked;
        assertSame(vault, EconomySelector.select(EconomyConfig.Mode.AUTO, PlatformType.PAPER, both, () -> sparklee));
        assertEquals(1, both.vaultCalls.get());
        assertEquals(0, both.vaultUnlockedCalls.get());

        FakeLookup onlyUnlocked = new FakeLookup();
        onlyUnlocked.vaultUnlocked = unlocked;
        assertSame(unlocked,
                EconomySelector.select(EconomyConfig.Mode.AUTO, PlatformType.PAPER, onlyUnlocked, () -> sparklee));
        assertEquals(1, onlyUnlocked.vaultCalls.get());
        assertEquals(1, onlyUnlocked.vaultUnlockedCalls.get());

        FakeLookup none = new FakeLookup();
        assertSame(sparklee, EconomySelector.select(EconomyConfig.Mode.AUTO, PlatformType.PAPER, none, () -> sparklee));
    }

    @Test
    void autoPrefersVaultUnlockedOnFoliaAndFallsBackToVaultThenSparklee() {
        NamedProvider vault = new NamedProvider("vault");
        NamedProvider unlocked = new NamedProvider("vaultunlocked");
        NamedProvider sparklee = new NamedProvider("sparklee");

        FakeLookup both = new FakeLookup();
        both.vault = vault;
        both.vaultUnlocked = unlocked;
        assertSame(unlocked, EconomySelector.select(EconomyConfig.Mode.AUTO, PlatformType.FOLIA, both, () -> sparklee));
        assertEquals(1, both.vaultUnlockedCalls.get());
        assertEquals(0, both.vaultCalls.get());

        FakeLookup onlyVault = new FakeLookup();
        onlyVault.vault = vault;
        assertSame(vault, EconomySelector.select(EconomyConfig.Mode.AUTO, PlatformType.FOLIA, onlyVault, () -> sparklee));
        assertEquals(1, onlyVault.vaultUnlockedCalls.get());
        assertEquals(1, onlyVault.vaultCalls.get());

        FakeLookup none = new FakeLookup();
        assertSame(sparklee, EconomySelector.select(EconomyConfig.Mode.AUTO, PlatformType.FOLIA, none, () -> sparklee));
    }

    @Test
    void forcedSparkleeNeverLooksUpVaultProviders() {
        FakeLookup lookup = new FakeLookup();
        lookup.vault = new NamedProvider("vault");
        lookup.vaultUnlocked = new NamedProvider("vaultunlocked");
        NamedProvider sparklee = new NamedProvider("sparklee");

        List<String> created = new ArrayList<>();
        MoneyProvider selected = EconomySelector.select(EconomyConfig.Mode.SPARKLEE, PlatformType.PAPER, lookup, () -> {
            created.add("sparklee");
            return sparklee;
        });
        assertSame(sparklee, selected);
        assertEquals(List.of("sparklee"), created);
        assertEquals(0, lookup.vaultCalls.get());
        assertEquals(0, lookup.vaultUnlockedCalls.get());
    }

    @Test
    void forcedVaultModesRequireThatExactProvider() {
        NamedProvider vault = new NamedProvider("vault");
        NamedProvider unlocked = new NamedProvider("vaultunlocked");
        NamedProvider sparklee = new NamedProvider("sparklee");

        FakeLookup lookup = new FakeLookup();
        lookup.vault = vault;
        lookup.vaultUnlocked = unlocked;
        assertSame(vault, EconomySelector.select(EconomyConfig.Mode.VAULT, PlatformType.FOLIA, lookup, () -> sparklee));
        assertSame(unlocked,
                EconomySelector.select(EconomyConfig.Mode.VAULTUNLOCKED, PlatformType.PAPER, lookup, () -> sparklee));

        FakeLookup missingVault = new FakeLookup();
        missingVault.vaultUnlocked = unlocked;
        IllegalStateException vaultError = assertThrows(IllegalStateException.class,
                () -> EconomySelector.select(EconomyConfig.Mode.VAULT, PlatformType.PAPER, missingVault, () -> sparklee));
        assertTrue(vaultError.getMessage().contains("vault"), vaultError.getMessage());
        assertTrue(vaultError.getMessage().contains("forced"), vaultError.getMessage());
        assertTrue(vaultError.getMessage().contains("Vault"), vaultError.getMessage());

        FakeLookup missingUnlocked = new FakeLookup();
        missingUnlocked.vault = vault;
        IllegalStateException unlockedError = assertThrows(IllegalStateException.class,
                () -> EconomySelector.select(EconomyConfig.Mode.VAULTUNLOCKED, PlatformType.FOLIA, missingUnlocked, () -> sparklee));
        assertTrue(unlockedError.getMessage().contains("vaultunlocked"), unlockedError.getMessage());
        assertTrue(unlockedError.getMessage().contains("forced"), unlockedError.getMessage());
        assertTrue(unlockedError.getMessage().contains("VaultUnlocked"), unlockedError.getMessage());
    }
}
