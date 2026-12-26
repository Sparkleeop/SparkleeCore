package dev.sparklee.core.module.modules.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;

class EconomyServiceTest {

    private static final UUID ALEX = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private static final class StubProvider implements MoneyProvider {
        String lastCall;

        @Override
        public String id() {
            return "stub";
        }

        @Override
        public String displayName() {
            return "Stub";
        }

        @Override
        public String format(double amount) {
            return "EUR " + amount;
        }

        @Override
        public CompletableFuture<Double> balance(UUID account, String name) {
            lastCall = "balance:" + account + ":" + name;
            return CompletableFuture.completedFuture(42.0);
        }

        @Override
        public CompletableFuture<Boolean> deposit(UUID account, String name, double amount) {
            lastCall = "deposit:" + amount;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletableFuture<Boolean> withdraw(UUID account, String name, double amount) {
            lastCall = "withdraw:" + amount;
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public CompletableFuture<Boolean> set(UUID account, String name, double amount) {
            lastCall = "set:" + amount;
            return CompletableFuture.completedFuture(true);
        }
    }

    @Test
    void missingProviderReportsClearUnavailableState() throws Exception {
        EconomyService service = new EconomyService();
        assertFalse(service.available());
        assertEquals("none", service.id());
        assertEquals("$5.00", service.format(5));

        ExecutionException error = assertThrows(ExecutionException.class,
                () -> service.balance(ALEX, "Alex").get());
        assertTrue(error.getCause().getMessage().contains("no active economy provider"), error.toString());
        assertThrows(ExecutionException.class, () -> service.deposit(ALEX, "Alex", 1).get());
        assertThrows(ExecutionException.class, () -> service.withdraw(ALEX, "Alex", 1).get());
        assertThrows(ExecutionException.class, () -> service.set(ALEX, "Alex", 1).get());
    }

    @Test
    void publishDelegatesAndOnlyTheActiveProviderCanBeCleared() throws Exception {
        EconomyService service = new EconomyService();
        StubProvider first = new StubProvider();
        StubProvider second = new StubProvider();

        service.publish(first);
        assertTrue(service.available());
        assertEquals("stub", service.id());
        assertEquals("Stub", service.displayName());
        assertEquals("EUR 7.0", service.format(7));
        assertEquals(42.0, service.balance(ALEX, "Alex").get());
        assertEquals("balance:" + ALEX + ":Alex", first.lastCall);
        assertEquals(true, service.deposit(ALEX, "Alex", 5).get());
        assertEquals("deposit:5.0", first.lastCall);
        assertEquals(false, service.withdraw(ALEX, "Alex", 5).get());
        assertEquals("withdraw:5.0", first.lastCall);
        assertEquals(true, service.set(ALEX, "Alex", 5).get());
        assertEquals("set:5.0", first.lastCall);

        service.publish(second);
        assertFalse(service.clear(first), "stale provider clear must not remove the new provider");
        assertTrue(service.available());
        assertTrue(service.clear(second));
        assertFalse(service.available());
        assertFalse(service.clear(null));
        assertThrows(NullPointerException.class, () -> service.publish(null));
    }
}
