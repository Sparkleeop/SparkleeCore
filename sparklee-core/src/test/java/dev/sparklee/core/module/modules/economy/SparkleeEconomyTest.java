package dev.sparklee.core.module.modules.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.database.DatabaseType;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SparkleeEconomyTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.economy");
    private static final UUID ALEX = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BOB = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private SparkleeEconomy economy;

    @BeforeEach
    void setUp() throws Exception {
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        economy = new SparkleeEconomy(database, 25.0, "$");
        economy.ready().get(5, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    void exposesItsNameTableAndFormatter() {
        assertEquals("sparklee", economy.id());
        assertEquals("SparkleeEconomy", economy.displayName());
        assertEquals("sparklee_economy_accounts", economy.table());
        assertEquals("$12.50", economy.format(12.5));
        assertEquals("$0.00", economy.format(0));
        assertEquals("$100.00", economy.format(100));

        SparkleeEconomy euro = new SparkleeEconomy(database, 0, " € ");
        assertEquals("€7.25", euro.format(7.25));
        assertTrue(euro.ready().isDone());
    }

    @Test
    void firstUseCreatesAccountWithStartingBalance() throws Exception {
        assertEquals(25.0, await(economy.balance(ALEX, "Alex")));
        assertEquals(1, await(database.queryOne(
                "SELECT COUNT(*) AS total FROM " + economy.table(), row -> row.getInt("total"))).orElseThrow());
        String[] row = await(database.queryOne(
                "SELECT name, balance FROM " + economy.table() + " WHERE uuid = ?",
                result -> new String[] {result.getString("name"), Double.toString(result.getDouble("balance"))},
                ALEX.toString())).orElseThrow();
        assertEquals("Alex", row[0]);
        assertEquals("25.0", row[1]);

        // Repeated reads do not reset the account.
        await(economy.deposit(ALEX, "Alex", 5.0));
        assertEquals(30.0, await(economy.balance(ALEX, "Alex")));
    }

    @Test
    void depositWithdrawAndSetKeepBalancesConsistent() throws Exception {
        assertEquals(25.0, await(economy.balance(ALEX, "Alex")));

        assertEquals(true, await(economy.deposit(ALEX, "Alex", 10.5)));
        assertEquals(35.5, await(economy.balance(ALEX, "Alex")));

        assertEquals(true, await(economy.withdraw(ALEX, "Alex", 30.0)));
        assertEquals(5.5, await(economy.balance(ALEX, "Alex")));

        // More than the balance is refused and changes nothing.
        assertEquals(false, await(economy.withdraw(ALEX, "Alex", 10.0)));
        assertEquals(5.5, await(economy.balance(ALEX, "Alex")));

        // The whole balance can be withdrawn.
        assertEquals(true, await(economy.withdraw(ALEX, "Alex", 5.5)));
        assertEquals(0.0, await(economy.balance(ALEX, "Alex")));
        assertEquals(false, await(economy.withdraw(ALEX, "Alex", 0.01)));

        assertEquals(true, await(economy.set(ALEX, "Alex", 7.25)));
        assertEquals(7.25, await(economy.balance(ALEX, "Alex")));
        assertEquals(true, await(economy.set(ALEX, "Alex", 0.0)));
        assertEquals(0.0, await(economy.balance(ALEX, "Alex")));
    }

    @Test
    void accountsAreIndependentAndNamesFollowTheLatestCall() throws Exception {
        assertEquals(25.0, await(economy.balance(ALEX, "Alex")));
        assertEquals(25.0, await(economy.balance(BOB, "Bob")));

        await(economy.deposit(ALEX, "AlexRenamed", 10.0));
        await(economy.withdraw(BOB, "Bob", 5.0));
        assertEquals(35.0, await(economy.balance(ALEX, "AlexRenamed")));
        assertEquals(20.0, await(economy.balance(BOB, "Bob")));

        String storedName = await(database.queryOne(
                "SELECT name FROM " + economy.table() + " WHERE uuid = ?",
                row -> row.getString("name"), ALEX.toString())).orElseThrow();
        assertEquals("AlexRenamed", storedName);
    }

    @Test
    void startingBalanceZeroCreatesZeroAccounts() throws Exception {
        SparkleeEconomy fresh = new SparkleeEconomy(database, 0.0, "$");
        fresh.ready().get(5, TimeUnit.SECONDS);
        assertEquals(0.0, await(fresh.balance(BOB, "Bob")));
        assertEquals(true, await(fresh.deposit(BOB, "Bob", 3.0)));
        assertEquals(3.0, await(fresh.balance(BOB, "Bob")));
    }

    @Test
    void rejectsInvalidArgumentsAndLongNames() throws Exception {
        assertThrows(NullPointerException.class, () -> economy.balance(null, "Alex"));
        assertThrows(NullPointerException.class, () -> economy.deposit(null, "Alex", 1));
        assertThrows(NullPointerException.class, () -> economy.withdraw(null, "Alex", 1));
        assertThrows(NullPointerException.class, () -> economy.set(null, "Alex", 1));

        assertThrows(IllegalArgumentException.class, () -> economy.deposit(ALEX, "Alex", 0));
        assertThrows(IllegalArgumentException.class, () -> economy.deposit(ALEX, "Alex", -1));
        assertThrows(IllegalArgumentException.class, () -> economy.deposit(ALEX, "Alex", Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> economy.deposit(ALEX, "Alex", Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> economy.deposit(ALEX, "Alex", 1_000_000_000_001.0));
        assertThrows(IllegalArgumentException.class, () -> economy.withdraw(ALEX, "Alex", 0));
        assertThrows(IllegalArgumentException.class, () -> economy.withdraw(ALEX, "Alex", -2));
        assertThrows(IllegalArgumentException.class, () -> economy.set(ALEX, "Alex", -0.01));
        assertThrows(IllegalArgumentException.class, () -> economy.set(ALEX, "Alex", Double.NaN));

        assertThrows(IllegalArgumentException.class, () -> new SparkleeEconomy(database, -1, "$"));
        assertThrows(IllegalArgumentException.class, () -> new SparkleeEconomy(database, Double.NaN, "$"));
        assertThrows(IllegalArgumentException.class, () -> new SparkleeEconomy(database, 0, " "));
        assertThrows(NullPointerException.class, () -> new SparkleeEconomy(null, 0, "$"));

        // Blank names fall back to the UUID and very long names are truncated to the column size.
        assertEquals(25.0, await(economy.balance(ALEX, " ")));
        await(economy.deposit(ALEX, "x".repeat(100), 1.0));
        String storedName = await(database.queryOne(
                "SELECT name FROM " + economy.table() + " WHERE uuid = ?",
                row -> row.getString("name"), ALEX.toString())).orElseThrow();
        assertEquals(64, storedName.length());
    }

    @Test
    void closedDatabaseFailsOperationsInsteadOfHanging() throws Exception {
        assertEquals(25.0, await(economy.balance(ALEX, "Alex")));
        database.close();
        for (CompletableFuture<?> future : new CompletableFuture<?>[] {
            economy.balance(ALEX, "Alex"),
            economy.deposit(ALEX, "Alex", 1.0),
            economy.withdraw(ALEX, "Alex", 1.0),
            economy.set(ALEX, "Alex", 1.0)
        }) {
            ExecutionException ex = assertThrows(ExecutionException.class, () -> await(future));
            assertTrue(ex.getCause() != null);
        }
    }

    @Test
    void schemaFailureFailsStoreOperationsInsteadOfHanging() throws Exception {
        Files.writeString(dataFolder.resolve("blocker"), "not a folder");
        DatabaseConfig broken = new DatabaseConfig(
                DatabaseType.SQLITE, "blocker/economy.db", "127.0.0.1", 3306, "sparklee", "sparklee", "", "sparklee_");
        DatabaseService brokenDatabase = new DatabaseService(dataFolder, LOGGER, broken, new TestScheduler());
        brokenDatabase.start();
        try {
            SparkleeEconomy brokenEconomy = new SparkleeEconomy(brokenDatabase, 25.0, "$");
            assertThrows(ExecutionException.class, () -> await(brokenEconomy.ready()));
            ExecutionException balanceFailure = assertThrows(ExecutionException.class,
                    () -> await(brokenEconomy.balance(ALEX, "Alex")));
            assertTrue(balanceFailure.getCause() != null);
            ExecutionException depositFailure = assertThrows(ExecutionException.class,
                    () -> await(brokenEconomy.deposit(ALEX, "Alex", 5.0)));
            assertTrue(depositFailure.getCause() != null);
            ExecutionException withdrawFailure = assertThrows(ExecutionException.class,
                    () -> await(brokenEconomy.withdraw(ALEX, "Alex", 5.0)));
            assertTrue(withdrawFailure.getCause() != null);
            ExecutionException setFailure = assertThrows(ExecutionException.class,
                    () -> await(brokenEconomy.set(ALEX, "Alex", 5.0)));
            assertTrue(setFailure.getCause() != null);
        } finally {
            brokenDatabase.close();
        }
    }
}
