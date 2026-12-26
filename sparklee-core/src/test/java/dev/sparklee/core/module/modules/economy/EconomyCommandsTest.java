package dev.sparklee.core.module.modules.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EconomyCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.economy.commands");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private FakeProvider provider;
    private EconomyCommands commands;
    private FakePlayer alex;
    private FakePlayer bob;
    private Map<String, FakePlayer> online;

    @BeforeEach
    void setUp() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        Messages messages = text.bundle("economy");
        provider = new FakeProvider();
        alex = new FakePlayer("Alex").grant(EconomyCommands.PERMISSION_USE, EconomyCommands.PERMISSION_ADMIN);
        bob = new FakePlayer("Bob").grant(EconomyCommands.PERMISSION_USE);
        online = new HashMap<>();
        online.put("alex", alex);
        online.put("bob", bob);
        commands = new EconomyCommands(provider, messages, new TestScheduler(), LOGGER, name -> {
            FakePlayer found = online.get(name.toLowerCase(Locale.ROOT));
            return found == null ? null : found.player();
        });
    }

    private void setBalance(FakePlayer player, double balance) {
        provider.balances.put(player.id(), balance);
    }

    private double balanceOf(FakePlayer player) {
        return provider.balances.getOrDefault(player.id(), 0.0);
    }

    private boolean runAs(CommandSender sender, String name, String... args) {
        return commands.onCommand(sender, command(name), name, args);
    }

    @Test
    void permissionsUnknownCommandsAndPlayerOnlyAreCheckedFirst() {
        FakePlayer guest = new FakePlayer("Guest");
        assertTrue(runAs(guest.player(), "balance"));
        assertEquals(List.of("You do not have permission to use this command."), guest.takeMessages());
        assertTrue(runAs(guest.player(), "pay", "Bob", "5"));
        assertEquals(List.of("You do not have permission to use this command."), guest.takeMessages());
        assertTrue(runAs(guest.player(), "eco", "give", "Bob", "5"));
        assertEquals(List.of("You do not have permission to use this command."), guest.takeMessages());
        assertEquals(0, provider.balanceCalls);
        assertEquals(0, provider.withdrawCalls);

        FakePlayer adminOnly = new FakePlayer("Admin").grant(EconomyCommands.PERMISSION_ADMIN);
        assertTrue(runAs(adminOnly.player(), "balance"));
        assertEquals(List.of("You do not have permission to use this command."), adminOnly.takeMessages());
        assertTrue(runAs(adminOnly.player(), "pay"));
        assertEquals(List.of("You do not have permission to use this command."), adminOnly.takeMessages());
        assertTrue(runAs(adminOnly.player(), "eco"));
        assertEquals(List.of("Usage: /eco <give|take|set> <player> <amount>"), adminOnly.takeMessages());

        FakePlayer useOnly = new FakePlayer("User").grant(EconomyCommands.PERMISSION_USE);
        assertTrue(runAs(useOnly.player(), "eco", "give", "Bob", "5"));
        assertEquals(List.of("You do not have permission to use this command."), useOnly.takeMessages());

        FakePlayer.Sender consoleNoPerms = new FakePlayer.Sender("Console");
        assertTrue(runAs(consoleNoPerms.sender(), "balance"));
        assertEquals(List.of("You do not have permission to use this command."), consoleNoPerms.takeMessages());
        assertTrue(runAs(consoleNoPerms.sender(), "pay"));
        assertEquals(List.of("You do not have permission to use this command."), consoleNoPerms.takeMessages());
        assertTrue(runAs(consoleNoPerms.sender(), "eco"));
        assertEquals(List.of("You do not have permission to use this command."), consoleNoPerms.takeMessages());

        FakePlayer.Sender consoleUser = new FakePlayer.Sender("Console").grant(EconomyCommands.PERMISSION_USE);
        assertTrue(runAs(consoleUser.sender(), "balance"));
        assertEquals(List.of("Only players can use this command."), consoleUser.takeMessages());
        assertTrue(runAs(consoleUser.sender(), "pay", "Bob", "5"));
        assertEquals(List.of("Only players can use this command."), consoleUser.takeMessages());

        assertFalse(runAs(guest.player(), "homes"));
        assertTrue(guest.takeMessages().isEmpty());
    }

    @Test
    void balanceShowsSelfOtherAndHandlesErrors() {
        setBalance(alex, 100.0);
        setBalance(bob, 40.5);

        assertTrue(runAs(alex.player(), "balance"));
        assertEquals(List.of("Balance: $100.00"), alex.takeMessages());
        assertEquals(1, provider.balanceCalls);

        assertTrue(runAs(alex.player(), "balance", "Bob"));
        assertEquals(List.of("Bob's balance: $40.50"), alex.takeMessages());
        assertEquals(List.of(), bob.takeMessages());

        assertTrue(runAs(alex.player(), "balance", "alex"));
        assertEquals(List.of("Balance: $100.00"), alex.takeMessages());

        assertTrue(runAs(alex.player(), "balance", "Ghost"));
        assertEquals(List.of("Player Ghost is not online."), alex.takeMessages());
        assertTrue(runAs(alex.player(), "balance", "Bob", "extra"));
        assertEquals(List.of("Usage: /balance [player]"), alex.takeMessages());

        provider.balanceError = new IllegalStateException("balance boom");
        assertTrue(runAs(alex.player(), "balance"));
        assertEquals(List.of("Something went wrong with the economy. Please try again in a moment."),
                alex.takeMessages());
        provider.balanceError = null;

        // A provider that yields no balance at all is treated as an error, not a crash.
        assertTrue(runAs(alex.player(), "balance", "Bob", "extra", "more"));
        assertEquals(List.of("Usage: /balance [player]"), alex.takeMessages());
        assertTrue(runAs(alex.player(), "balance"));
        assertEquals(List.of("Balance: $100.00"), alex.takeMessages());
    }

    @Test
    void payTransfersMoneyAndNotifiesPayee() {
        setBalance(alex, 100.0);
        setBalance(bob, 10.0);

        assertTrue(runAs(alex.player(), "pay", "Bob", "25.5"));
        assertEquals(List.of("Paid Bob $25.50."), alex.takeMessages());
        assertEquals(List.of("Alex paid you $25.50."), bob.takeMessages());
        assertEquals(74.5, balanceOf(alex));
        assertEquals(35.5, balanceOf(bob));

        assertTrue(runAs(alex.player(), "pay", "Bob", "100"));
        assertEquals(List.of("You do not have enough money to pay Bob $100.00."), alex.takeMessages());
        assertEquals(List.of(), bob.takeMessages());
        assertEquals(74.5, balanceOf(alex));
        assertEquals(35.5, balanceOf(bob));

        assertTrue(runAs(bob.player(), "pay", "Bob", "1"));
        assertEquals(List.of("You cannot pay yourself."), bob.takeMessages());
        assertTrue(runAs(alex.player(), "pay", "Ghost", "1"));
        assertEquals(List.of("Player Ghost is not online."), alex.takeMessages());
        assertTrue(runAs(alex.player(), "pay", "Bob"));
        assertEquals(List.of("Usage: /pay <player> <amount>"), alex.takeMessages());
        assertTrue(runAs(alex.player(), "pay", "Bob", "1", "extra"));
        assertEquals(List.of("Usage: /pay <player> <amount>"), alex.takeMessages());
    }

    @Test
    void payRejectsInvalidAmountsWithoutTouchingBalances() {
        setBalance(alex, 100.0);
        for (String bad : new String[] {"0", "0.0", "-5", "abc", "NaN", "Infinity", "1e3", "10.", ".5",
                "1000000000001", "1,000"}) {
            assertTrue(runAs(alex.player(), "pay", "Bob", bad));
            assertEquals(List.of("Enter a valid amount greater than zero."), alex.takeMessages(), bad);
        }
        assertEquals(100.0, balanceOf(alex));
        assertEquals(0.0, balanceOf(bob));
        assertEquals(0, provider.withdrawCalls);
        assertEquals(0, provider.depositCalls);

        // Allowed upper bound and plain decimals do work.
        setBalance(alex, 1_000_000_000_000.0);
        assertTrue(runAs(alex.player(), "pay", "Bob", "0.5"));
        assertEquals(List.of("Paid Bob $0.50."), alex.takeMessages());
        assertEquals(List.of("Alex paid you $0.50."), bob.takeMessages());
        assertEquals(0.5, balanceOf(bob));
    }

    @Test
    void payRefundsSenderWhenDepositIsRefusedAndWhenDepositErrors() {
        setBalance(alex, 100.0);
        provider.refuseDepositFor.add(bob.id());
        assertTrue(runAs(alex.player(), "pay", "Bob", "20"));
        assertEquals(List.of("Something went wrong with the economy. Please try again in a moment."),
                alex.takeMessages());
        assertEquals(List.of(), bob.takeMessages());
        assertEquals(100.0, balanceOf(alex), "refund restores the sender's balance");
        assertEquals(0.0, balanceOf(bob));
        assertEquals(2, provider.depositCalls, "one refused deposit plus one refund");

        // The refusal was one-off: paying again succeeds.
        assertTrue(runAs(alex.player(), "pay", "Bob", "20"));
        assertEquals(List.of("Paid Bob $20.00."), alex.takeMessages());
        assertEquals(List.of("Alex paid you $20.00."), bob.takeMessages());
        assertEquals(80.0, balanceOf(alex));
        assertEquals(20.0, balanceOf(bob));

        // A provider exception on the payee deposit also refunds the sender.
        setBalance(alex, 50.0);
        provider.failDepositFor.put(bob.id(), new IllegalStateException("deposit boom"));
        assertTrue(runAs(alex.player(), "pay", "Bob", "10"));
        assertEquals(List.of("Something went wrong with the economy. Please try again in a moment."),
                alex.takeMessages());
        assertEquals(50.0, balanceOf(alex));
        assertEquals(20.0, balanceOf(bob));
    }

    @Test
    void payReportsWithdrawErrorsAndRefundFailures() {
        setBalance(alex, 100.0);
        provider.withdrawError = new IllegalStateException("withdraw boom");
        assertTrue(runAs(alex.player(), "pay", "Bob", "10"));
        assertEquals(List.of("Something went wrong with the economy. Please try again in a moment."),
                alex.takeMessages());
        assertEquals(100.0, balanceOf(alex));
        assertEquals(0, provider.depositCalls);
        provider.withdrawError = null;

        // Deposit failing for everyone includes the refund: the error is still reported cleanly.
        provider.depositError = new IllegalStateException("all deposits boom");
        assertTrue(runAs(alex.player(), "pay", "Bob", "10"));
        assertEquals(List.of("Something went wrong with the economy. Please try again in a moment."),
                alex.takeMessages());
        assertEquals(90.0, balanceOf(alex));
        assertEquals(2, provider.depositCalls);
    }

    @Test
    void ecoManagesBalancesForPlayersAndConsole() {
        FakePlayer.Sender console = new FakePlayer.Sender("Console").grant(EconomyCommands.PERMISSION_ADMIN);

        assertTrue(runAs(console.sender(), "eco", "give", "Bob", "50"));
        assertEquals(List.of("Gave $50.00 to Bob."), console.takeMessages());
        assertEquals(50.0, balanceOf(bob));

        assertTrue(runAs(console.sender(), "eco", "take", "Bob", "20"));
        assertEquals(List.of("Took $20.00 from Bob."), console.takeMessages());
        assertEquals(30.0, balanceOf(bob));

        assertTrue(runAs(console.sender(), "eco", "set", "Bob", "12.5"));
        assertEquals(List.of("Set Bob's balance to $12.50."), console.takeMessages());
        assertEquals(12.5, balanceOf(bob));

        assertTrue(runAs(console.sender(), "eco", "set", "Bob", "0"));
        assertEquals(List.of("Set Bob's balance to $0.00."), console.takeMessages());
        assertEquals(0.0, balanceOf(bob));

        assertTrue(runAs(console.sender(), "eco", "take", "Bob", "10"));
        assertEquals(List.of("Could not update Bob's balance."), console.takeMessages());
        assertEquals(0.0, balanceOf(bob));

        assertTrue(runAs(alex.player(), "eco", "give", "Bob", "5.25"));
        assertEquals(List.of("Gave $5.25 to Bob."), alex.takeMessages());
        assertEquals(5.25, balanceOf(bob));

        provider.refuseSets = true;
        assertTrue(runAs(alex.player(), "eco", "set", "Bob", "1"));
        assertEquals(List.of("Could not update Bob's balance."), alex.takeMessages());
        provider.refuseSets = false;

        provider.setError = new IllegalStateException("set boom");
        assertTrue(runAs(alex.player(), "eco", "set", "Bob", "1"));
        assertEquals(List.of("Something went wrong with the economy. Please try again in a moment."),
                alex.takeMessages());
        provider.setError = null;
    }

    @Test
    void ecoValidatesUsageSubcommandPlayerAndAmount() {
        FakePlayer.Sender console = new FakePlayer.Sender("Console").grant(EconomyCommands.PERMISSION_ADMIN);

        for (String[] args : new String[][] {
            {}, {"give", "Bob"}, {"give", "Bob", "5", "extra"}, {"add", "Bob", "5"}
        }) {
            assertTrue(runAs(console.sender(), "eco", args));
            assertEquals(List.of("Usage: /eco <give|take|set> <player> <amount>"), console.takeMessages(),
                    String.valueOf(args.length));
        }

        assertTrue(runAs(console.sender(), "eco", "give", "Ghost", "5"));
        assertEquals(List.of("Player Ghost is not online."), console.takeMessages());

        for (String bad : new String[] {"0", "-5", "often", "NaN", "1000000000001"}) {
            assertTrue(runAs(console.sender(), "eco", "give", "Bob", bad));
            assertEquals(List.of("Enter a valid amount greater than zero."), console.takeMessages(), bad);
            assertTrue(runAs(console.sender(), "eco", "take", "Bob", bad));
            assertEquals(List.of("Enter a valid amount greater than zero."), console.takeMessages(), bad);
        }
        for (String bad : new String[] {"-1", "often", "NaN", "1000000000001", "1e3"}) {
            assertTrue(runAs(console.sender(), "eco", "set", "Bob", bad));
            assertEquals(List.of("Enter a valid balance amount (zero or more)."), console.takeMessages(), bad);
        }
        assertEquals(0, provider.depositCalls);
        assertEquals(0, provider.withdrawCalls);
        assertEquals(0, provider.setCalls);
    }

    private static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String commandLabel, String[] args) {
                return false;
            }
        };
    }

    private static final class FakeProvider implements MoneyProvider {
        final Map<UUID, Double> balances = new HashMap<>();
        final Set<UUID> refuseDepositFor = new HashSet<>();
        final Map<UUID, RuntimeException> failDepositFor = new HashMap<>();
        RuntimeException balanceError;
        RuntimeException withdrawError;
        RuntimeException depositError;
        RuntimeException setError;
        boolean refuseSets;
        int balanceCalls;
        int depositCalls;
        int withdrawCalls;
        int setCalls;

        @Override
        public String id() {
            return "fake";
        }

        @Override
        public String displayName() {
            return "Fake Economy";
        }

        @Override
        public String format(double amount) {
            return "$" + String.format(Locale.ROOT, "%.2f", amount);
        }

        @Override
        public CompletableFuture<Double> balance(UUID account, String name) {
            balanceCalls++;
            if (balanceError != null) {
                return CompletableFuture.failedFuture(balanceError);
            }
            return CompletableFuture.completedFuture(balances.getOrDefault(account, 0.0));
        }

        @Override
        public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
            depositCalls++;
            if (depositError != null) {
                return CompletableFuture.failedFuture(depositError);
            }
            RuntimeException failure = failDepositFor.remove(account);
            if (failure != null) {
                return CompletableFuture.failedFuture(failure);
            }
            if (refuseDepositFor.remove(account)) {
                return CompletableFuture.completedFuture(false);
            }
            balances.merge(account, amount, Double::sum);
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
            withdrawCalls++;
            if (withdrawError != null) {
                return CompletableFuture.failedFuture(withdrawError);
            }
            double current = balances.getOrDefault(account, 0.0);
            if (current + 1e-9 < amount) {
                return CompletableFuture.completedFuture(false);
            }
            balances.put(account, current - amount);
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
            setCalls++;
            if (setError != null) {
                return CompletableFuture.failedFuture(setError);
            }
            if (refuseSets) {
                return CompletableFuture.completedFuture(false);
            }
            balances.put(account, amount);
            return CompletableFuture.completedFuture(true);
        }
    }
}
