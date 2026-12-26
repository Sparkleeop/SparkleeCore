package dev.sparklee.core.module.modules.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VaultUnlockedMoneyProviderTest {

    private static final UUID ID = UUID.fromString("44444444-4444-4444-4444-444444444444");

    private FakeUnlockedEconomy fake;
    private VaultUnlockedMoneyProvider provider;

    @BeforeEach
    void setUp() {
        fake = new FakeUnlockedEconomy();
        provider = new VaultUnlockedMoneyProvider(fake.economy());
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    void exposesVaultUnlockedIdentityAndFormat() {
        assertEquals("vaultunlocked", provider.id());
        assertEquals("TestVaultUnlocked", provider.displayName());
        assertEquals("$12.50", provider.format(12.5));
        assertEquals(List.of("SparkleeCore"), fake.pluginNames);

        fake.formatMode = "null";
        assertEquals("12.50", provider.format(12.5));
        fake.formatMode = "throw";
        assertEquals("12.50", provider.format(12.5));
    }

    @Test
    void balanceCreatesPlayerAccountOnceWithUuidAndName() throws Exception {
        fake.hasAccount = false;
        fake.balance = new BigDecimal("50.25");
        assertEquals(50.25, await(provider.balance(ID, "Alex")));
        assertEquals(1, fake.createCalls);
        assertEquals("Alex", fake.createdName);
        assertEquals(Boolean.TRUE, fake.createdPlayer, "VaultUnlocked marks player accounts with player=true");
        assertEquals(List.of("SparkleeCore"), fake.pluginNames);
        assertEquals(List.of(ID), fake.accounts);

        await(provider.balance(ID, "Alex"));
        assertEquals(1, fake.createCalls, "existing account is not recreated");

        fake.hasAccount = false;
        await(provider.balance(ID, " "));
        assertEquals(ID.toString(), fake.createdName, "blank names fall back to the UUID");
    }

    @Test
    void depositWithdrawAndSetUseBigDecimalAndPluginName() throws Exception {
        fake.hasAccount = true;
        fake.balance = new BigDecimal("50.00");

        assertEquals(true, await(provider.deposit(ID, "Alex", 25.5)));
        assertEquals(0, new BigDecimal("75.50").compareTo(fake.balance));
        assertEquals(true, await(provider.withdraw(ID, "Alex", 30.25)));
        assertEquals(0, new BigDecimal("45.25").compareTo(fake.balance));

        assertEquals(false, await(provider.withdraw(ID, "Alex", 100.0)));
        assertEquals(0, new BigDecimal("45.25").compareTo(fake.balance), "refused withdrawal leaves balance alone");
        assertEquals(false, await(provider.withdraw(ID, "Alex", 45.26)));

        assertEquals(true, await(provider.set(ID, "Alex", 7.0)));
        assertEquals(0, BigDecimal.valueOf(7.0).compareTo(fake.balance));
        assertEquals(true, await(provider.set(ID, "Alex", 0.0)));
        assertEquals(0, BigDecimal.ZERO.compareTo(fake.balance));

        assertTrue(fake.pluginNames.stream().allMatch("SparkleeCore"::equals), fake.pluginNames.toString());
        assertEquals(2, fake.setCalls);
    }

    @Test
    void invalidAmountsAreRejectedBeforeTouchingVaultUnlocked() {
        fake.hasAccount = true;
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", 0));
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", -5));
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", Double.NEGATIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> provider.deposit(ID, "Alex", 1_000_000_000_001.0));
        assertThrows(IllegalArgumentException.class, () -> provider.withdraw(ID, "Alex", 0));
        assertThrows(IllegalArgumentException.class, () -> provider.withdraw(ID, "Alex", -1));
        assertThrows(IllegalArgumentException.class, () -> provider.set(ID, "Alex", -0.01));
        assertThrows(IllegalArgumentException.class, () -> provider.set(ID, "Alex", Double.NaN));
        assertThrows(NullPointerException.class, () -> provider.balance(null, "Alex"));
        assertTrue(fake.pluginNames.isEmpty());
        assertEquals(0, fake.createCalls);
        assertEquals(0, fake.setCalls);
    }

    @Test
    void providerExceptionsBecomeFailedFutures() {
        fake.hasAccount = true;
        fake.failure = new IllegalStateException("unlocked boom");

        for (CompletableFuture<?> future : new CompletableFuture<?>[] {
            provider.balance(ID, "Alex"),
            provider.deposit(ID, "Alex", 5.0),
            provider.withdraw(ID, "Alex", 5.0),
            provider.set(ID, "Alex", 5.0)
        }) {
            ExecutionException ex = assertThrows(ExecutionException.class, () -> await(future));
            assertTrue(ex.getCause() instanceof IllegalStateException, String.valueOf(ex.getCause()));
            assertEquals("unlocked boom", ex.getCause().getMessage());
        }
    }

    private static final class FakeUnlockedEconomy {
        BigDecimal balance = new BigDecimal("0");
        boolean hasAccount = true;
        int createCalls;
        int setCalls;
        String createdName;
        Boolean createdPlayer;
        String formatMode = "normal";
        RuntimeException failure;
        final List<String> pluginNames = new ArrayList<>();
        final List<UUID> accounts = new ArrayList<>();

        net.milkbowl.vault2.economy.Economy economy() {
            return (net.milkbowl.vault2.economy.Economy) Proxy.newProxyInstance(
                    net.milkbowl.vault2.economy.Economy.class.getClassLoader(),
                    new Class<?>[] {net.milkbowl.vault2.economy.Economy.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if (failure != null && !name.equals("format") && !name.equals("getName")
                                && !name.equals("hasAccount") && !name.equals("createAccount")) {
                            throw failure;
                        }
                        return switch (name) {
                            case "isEnabled" -> true;
                            case "getName" -> "TestVaultUnlocked";
                            case "format" -> {
                                pluginNames.add((String) args[0]);
                                yield switch (formatMode) {
                                case "null" -> null;
                                    case "throw" -> throw new IllegalStateException("format boom");
                                    default -> "$" + ((BigDecimal) args[1]).setScale(2, RoundingMode.HALF_UP);
                                };
                            }
                            case "hasAccount" -> hasAccount;
                            case "createAccount" -> {
                                if (args.length == 3 && args[0] instanceof UUID account) {
                                    createCalls++;
                                    createdName = (String) args[1];
                                    createdPlayer = (Boolean) args[2];
                                    hasAccount = true;
                                    yield true;
                                }
                                throw new UnsupportedOperationException("createAccount/" + args.length);
                            }
                            case "balance" -> {
                                pluginNames.add((String) args[0]);
                                accounts.add((UUID) args[1]);
                                yield balance;
                            }
                            case "deposit" -> {
                                pluginNames.add((String) args[0]);
                                accounts.add((UUID) args[1]);
                                BigDecimal amount = (BigDecimal) args[2];
                                balance = balance.add(amount);
                                yield new net.milkbowl.vault2.economy.EconomyResponse(
                                        amount, balance, net.milkbowl.vault2.economy.EconomyResponse.ResponseType.SUCCESS, "");
                            }
                            case "withdraw" -> {
                                pluginNames.add((String) args[0]);
                                accounts.add((UUID) args[1]);
                                BigDecimal amount = (BigDecimal) args[2];
                                if (balance.compareTo(amount) < 0) {
                                    yield new net.milkbowl.vault2.economy.EconomyResponse(
                                            BigDecimal.ZERO, balance,
                                            net.milkbowl.vault2.economy.EconomyResponse.ResponseType.FAILURE,
                                            "insufficient");
                                }
                                balance = balance.subtract(amount);
                                yield new net.milkbowl.vault2.economy.EconomyResponse(
                                        amount, balance, net.milkbowl.vault2.economy.EconomyResponse.ResponseType.SUCCESS, "");
                            }
                            case "set" -> {
                                pluginNames.add((String) args[0]);
                                accounts.add((UUID) args[1]);
                                setCalls++;
                                balance = (BigDecimal) args[2];
                                yield new net.milkbowl.vault2.economy.EconomyResponse(
                                        balance, balance, net.milkbowl.vault2.economy.EconomyResponse.ResponseType.SUCCESS, "");
                            }
                            case "toString" -> "FakeUnlockedEconomy";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> throw new UnsupportedOperationException(name);
                        };
                    });
        }
    }
}
