package dev.sparklee.core.module.modules.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VaultMoneyProviderTest {

    private static final UUID ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private FakeVaultEconomy fake;
    private VaultMoneyProvider provider;
    private List<UUID> lookups;

    @BeforeEach
    void setUp() {
        fake = new FakeVaultEconomy();
        lookups = new ArrayList<>();
        provider = new VaultMoneyProvider(fake.economy(), uuid -> {
            lookups.add(uuid);
            return fake.player;
        });
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    void exposesVaultIdentityAndFormat() {
        assertEquals("vault", provider.id());
        assertEquals("TestVault", provider.displayName());
        assertEquals("$12.50", provider.format(12.5));

        fake.formatMode = "null";
        assertEquals("12.50", provider.format(12.5));
        fake.formatMode = "throw";
        assertEquals("12.50", provider.format(12.5));
    }

    @Test
    void balanceCreatesTheAccountOnceAndUsesOfflinePlayer() throws Exception {
        fake.hasAccount = false;
        fake.balance = 50.0;
        assertEquals(50.0, await(provider.balance(ID, "Alex")));
        assertEquals(1, fake.createCalls, "first use creates the Vault account");
        assertEquals(List.of(ID), lookups);
        assertEquals(fake.player, fake.lastBalancePlayer);

        assertEquals(50.0, await(provider.balance(ID, "Alex")));
        assertEquals(1, fake.createCalls, "existing account is not recreated");

        fake.hasAccount = true;
        await(provider.balance(ID, "Alex"));
        assertEquals(1, fake.createCalls);
    }

    @Test
    void depositWithdrawAndSetDelegateToVault() throws Exception {
        fake.hasAccount = true;
        fake.balance = 50.0;

        assertEquals(true, await(provider.deposit(ID, "Alex", 25.0)));
        assertEquals(75.0, fake.balance);

        assertEquals(true, await(provider.withdraw(ID, "Alex", 30.0)));
        assertEquals(45.0, fake.balance);

        assertEquals(false, await(provider.withdraw(ID, "Alex", 100.0)));
        assertEquals(45.0, fake.balance, "a refused withdrawal leaves the balance alone");
        assertEquals(false, await(provider.withdraw(ID, "Alex", 0.0 + 1000.0)));

        // set computes the difference: withdraw when lowering, deposit when raising.
        int deposits = fake.depositCalls;
        int withdrawals = fake.withdrawCalls;
        assertEquals(true, await(provider.set(ID, "Alex", 10.0)));
        assertEquals(10.0, fake.balance);
        assertEquals(withdrawals + 1, fake.withdrawCalls);
        assertEquals(deposits, fake.depositCalls);

        assertEquals(true, await(provider.set(ID, "Alex", 20.0)));
        assertEquals(20.0, fake.balance);
        assertEquals(deposits + 1, fake.depositCalls);

        assertEquals(true, await(provider.set(ID, "Alex", 20.0)));
        assertEquals(deposits + 1, fake.depositCalls, "equal balance needs no transfer");
        assertEquals(withdrawals + 1, fake.withdrawCalls);

        assertEquals(true, await(provider.set(ID, "Alex", 0.0)));
        assertEquals(0.0, fake.balance);
        assertEquals(withdrawals + 2, fake.withdrawCalls);
    }

    @Test
    void invalidAmountsAreRejectedBeforeTouchingVault() {
        fake.hasAccount = true;
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", 0));
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", -5));
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", 1_000_000_000_001.0));
        assertThrows(IllegalArgumentException.class, () -> provider.withdraw(ID, "Alex", 0));
        assertThrows(IllegalArgumentException.class, () -> provider.withdraw(ID, "Alex", -1));
        assertThrows(IllegalArgumentException.class, () -> provider.set(ID, "Alex", -0.01));
        assertThrows(IllegalArgumentException.class, () -> provider.set(ID, "Alex", Double.NaN));
        assertThrows(NullPointerException.class, () -> provider.balance(null, "Alex"));
        assertEquals(0, fake.depositCalls);
        assertEquals(0, fake.withdrawCalls);
        assertEquals(0, fake.getBalanceCalls);
    }

    @Test
    void providerExceptionsAndMissingOfflinePlayersBecomeFailedFutures() {
        fake.hasAccount = true;
        fake.failure = new IllegalStateException("vault boom");

        for (CompletableFuture<?> future : new CompletableFuture<?>[] {
            provider.balance(ID, "Alex"),
            provider.deposit(ID, "Alex", 5.0),
            provider.withdraw(ID, "Alex", 5.0),
            provider.set(ID, "Alex", 5.0)
        }) {
            ExecutionException ex = assertThrows(ExecutionException.class, () -> await(future));
            assertTrue(ex.getCause() instanceof IllegalStateException, String.valueOf(ex.getCause()));
            assertEquals("vault boom", ex.getCause().getMessage());
        }

        VaultMoneyProvider noPlayer = new VaultMoneyProvider(fake.economy(), uuid -> null);
        ExecutionException ex = assertThrows(ExecutionException.class, () -> await(noPlayer.balance(ID, "Alex")));
        assertTrue(ex.getCause() instanceof IllegalStateException);
        assertTrue(ex.getCause().getMessage().contains("offline player"));
    }

    private static final class FakeVaultEconomy {
        double balance = 0;
        boolean hasAccount = true;
        boolean allowWithdraw = true;
        int createCalls;
        int depositCalls;
        int withdrawCalls;
        int getBalanceCalls;
        RuntimeException failure;
        String formatMode = "normal";
        OfflinePlayer lastBalancePlayer;
        final OfflinePlayer player;

        FakeVaultEconomy() {
            this.player = (OfflinePlayer) Proxy.newProxyInstance(
                    OfflinePlayer.class.getClassLoader(),
                    new Class<?>[] {OfflinePlayer.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getUniqueId" -> ID;
                        case "getName" -> "Alex";
                        case "toString" -> "FakeOfflinePlayer(Alex)";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> null;
                    });
        }

        net.milkbowl.vault.economy.Economy economy() {
            return (net.milkbowl.vault.economy.Economy) Proxy.newProxyInstance(
                    net.milkbowl.vault.economy.Economy.class.getClassLoader(),
                    new Class<?>[] {net.milkbowl.vault.economy.Economy.class},
                    (proxy, method, args) -> {
                        if (failure != null && !method.getName().equals("format") && !method.getName().equals("getName")) {
                            throw failure;
                        }
                        return switch (method.getName()) {
                            case "isEnabled" -> true;
                            case "getName" -> "TestVault";
                            case "format" -> switch (formatMode) {
                                case "null" -> null;
                                case "throw" -> throw new IllegalStateException("format boom");
                                default -> "$" + String.format(Locale.ROOT, "%.2f", (Double) args[0]);
                            };
                            case "hasAccount" -> hasAccount;
                            case "createPlayerAccount" -> {
                                createCalls++;
                                hasAccount = true;
                                yield true;
                            }
                            case "getBalance" -> {
                                getBalanceCalls++;
                                lastBalancePlayer = (OfflinePlayer) args[0];
                                yield balance;
                            }
                            case "depositPlayer" -> {
                                depositCalls++;
                                double amount = (Double) args[1];
                                balance += amount;
                                yield new net.milkbowl.vault.economy.EconomyResponse(
                                        amount, balance, net.milkbowl.vault.economy.EconomyResponse.ResponseType.SUCCESS, "");
                            }
                            case "withdrawPlayer" -> {
                                withdrawCalls++;
                                double amount = (Double) args[1];
                                if (!allowWithdraw || balance + 1e-9 < amount) {
                                    yield new net.milkbowl.vault.economy.EconomyResponse(
                                            0, balance, net.milkbowl.vault.economy.EconomyResponse.ResponseType.FAILURE,
                                            "insufficient");
                                }
                                balance -= amount;
                                yield new net.milkbowl.vault.economy.EconomyResponse(
                                        amount, balance, net.milkbowl.vault.economy.EconomyResponse.ResponseType.SUCCESS, "");
                            }
                            case "toString" -> "FakeVaultEconomy";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> throw new UnsupportedOperationException(method.getName());
                        };
                    });
        }
    }
}
