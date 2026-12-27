package dev.sparklee.core.module.modules.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.testsupport.TestScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShopNumbersModifiersLogTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.shop.numbers");

    @TempDir
    Path temp;

    @Test
    void parsesPricesQuantitiesAndFormatsAmounts() {
        assertEquals(12.5, ShopNumbers.parsePrice(12.5, "price"));
        assertEquals(1500d, ShopNumbers.parsePrice("1.5k", "price"));
        assertEquals(2_500_000d, ShopNumbers.parsePrice("2.5M", "price"));
        assertEquals(3_000_000_000d, ShopNumbers.parsePrice("3b", "price"));
        assertThrows(IllegalArgumentException.class, () -> ShopNumbers.parsePrice(0, "price"));
        assertThrows(IllegalArgumentException.class, () -> ShopNumbers.parsePrice("abc", "price"));
        assertThrows(IllegalArgumentException.class, () -> ShopNumbers.parsePrice(null, "price"));

        assertEquals(16, ShopNumbers.parseQuantity("16"));
        assertEquals(2000, ShopNumbers.parseQuantity("2k"));
        assertNull(ShopNumbers.parseQuantity("1.5"));
        assertNull(ShopNumbers.parseQuantity("0"));
        assertNull(ShopNumbers.parseQuantity("all"));
        assertNull(ShopNumbers.parseQuantity(""));

        ShopConfig.NumberFormatConfig plain = new ShopConfig.NumberFormatConfig(2, false);
        assertEquals("1234.50", ShopNumbers.formatAmount(1234.5, plain));
        ShopConfig.NumberFormatConfig shortForm = new ShopConfig.NumberFormatConfig(2, true);
        assertEquals("1.5k", ShopNumbers.formatAmount(1500, shortForm));
        assertEquals("2m", ShopNumbers.formatAmount(2_000_000, shortForm));
        assertEquals("999.00", ShopNumbers.formatAmount(999, shortForm));
        assertEquals(10.01, ShopNumbers.round(10.005));
        assertEquals(3.33, ShopNumbers.round(10d / 3d));
    }

    @Test
    void modifierPrecedenceIsItemOverShopOverGlobalAndBothAppliesToBothDirections() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        PriceModifiers mods = PriceModifiers.of(List.of(
                new PriceModifiers.Modifier(alice, PriceModifiers.Scope.GLOBAL, "", PriceModifiers.Mode.BOTH, 1.2),
                new PriceModifiers.Modifier(alice, PriceModifiers.Scope.SHOP, "blocks", PriceModifiers.Mode.BUY, 0.7),
                new PriceModifiers.Modifier(alice, PriceModifiers.Scope.ITEM, "blocks/stone",
                        PriceModifiers.Mode.SELL, 0.5),
                new PriceModifiers.Modifier(bob, PriceModifiers.Scope.GLOBAL, "", PriceModifiers.Mode.SELL, 0.9)));

        assertEquals(0.7, mods.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.BUY),
                "item SELL override must not affect BUY; shop BUY beats global BOTH");
        assertEquals(0.5, mods.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.SELL),
                "item SELL beats shop and global");
        assertEquals(0.7, mods.multiplier(alice, "blocks", "dirt", PriceModifiers.Mode.BUY));
        assertEquals(1.2, mods.multiplier(alice, "blocks", "dirt", PriceModifiers.Mode.SELL));
        assertEquals(0.9, mods.multiplier(bob, "blocks", "stone", PriceModifiers.Mode.SELL));
        assertEquals(1.0, mods.multiplier(bob, "blocks", "stone", PriceModifiers.Mode.BUY));
        assertEquals(1.2, mods.multiplier(alice, "food", "apple", PriceModifiers.Mode.SELL),
                "global BOTH still applies outside the shop override");
        assertEquals(1.0, PriceModifiers.empty().multiplier(alice, "blocks", "stone",
                PriceModifiers.Mode.BUY));

        PriceModifiers bothAndExact = PriceModifiers.of(List.of(
                new PriceModifiers.Modifier(alice, PriceModifiers.Scope.ITEM, "blocks/stone",
                        PriceModifiers.Mode.BOTH, 0.8),
                new PriceModifiers.Modifier(alice, PriceModifiers.Scope.ITEM, "blocks/stone",
                        PriceModifiers.Mode.BUY, 0.6)));
        assertEquals(0.6, bothAndExact.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.BUY));
        assertEquals(0.8, bothAndExact.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.SELL));
        assertEquals("", PriceModifiers.rowTarget(PriceModifiers.Scope.GLOBAL, "blocks", "stone"));
        assertEquals("blocks", PriceModifiers.rowTarget(PriceModifiers.Scope.SHOP, "Blocks", "stone"));
        assertEquals("blocks/stone", PriceModifiers.rowTarget(PriceModifiers.Scope.ITEM, "Blocks", "Stone"));
    }

    @Test
    void modifierStoreUsesPrefixedTableAndServiceReloadsCacheOnWriteAndReset() throws Exception {
        DatabaseService database = new DatabaseService(temp.resolve("db"), LOGGER,
                DatabaseConfig.defaults(), new TestScheduler());
        database.start();
        try {
            PriceModifiers.Store store = new PriceModifiers.Store(database);
            assertEquals("sparklee_shop_modifiers", store.table());
            ModifierService service = new ModifierService(store);
            service.load().get(5, TimeUnit.SECONDS);
            UUID alice = UUID.randomUUID();

            service.add(new PriceModifiers.Modifier(alice, PriceModifiers.Scope.GLOBAL, "",
                    PriceModifiers.Mode.BOTH, 0.9)).get(5, TimeUnit.SECONDS);
            assertEquals(0.9, service.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.BUY));
            assertEquals(0.9, service.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.SELL));
            assertEquals(1.0, service.multiplier(UUID.randomUUID(), "blocks", "stone",
                    PriceModifiers.Mode.BUY));

            service.add(new PriceModifiers.Modifier(alice, PriceModifiers.Scope.SHOP, "blocks",
                    PriceModifiers.Mode.BUY, 0.8)).get(5, TimeUnit.SECONDS);
            service.add(new PriceModifiers.Modifier(alice, PriceModifiers.Scope.ITEM, "blocks/stone",
                    PriceModifiers.Mode.SELL, 0.7)).get(5, TimeUnit.SECONDS);
            assertEquals(0.8, service.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.BUY));
            assertEquals(0.7, service.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.SELL));
            assertEquals(3, service.forPlayer(alice).size());
            assertEquals(0.72, service.apply(0.9, 0.8));
            assertEquals("sparklee_shop_modifiers", service.store().table());
            assertEquals(3, service.rows().size());

            int removed = service.remove(alice, PriceModifiers.Scope.GLOBAL, "", PriceModifiers.Mode.BOTH)
                    .get(5, TimeUnit.SECONDS);
            assertEquals(1, removed, "reset with BOTH removes all modes for that target");
            assertEquals(2, service.forPlayer(alice).size());
            assertEquals(0.8, service.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.BUY),
                    "shop override remains");
            assertEquals(0.7, service.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.SELL),
                    "item override remains");
            assertEquals(1.0, service.multiplier(alice, "food", "apple", PriceModifiers.Mode.SELL),
                    "global reset restores default outside overrides");
            assertEquals(0, service.remove(alice, PriceModifiers.Scope.GLOBAL, "", PriceModifiers.Mode.BOTH)
                    .get(5, TimeUnit.SECONDS));

            // A fresh service loads the persisted rows from the prefixed table.
            ModifierService fresh = new ModifierService(store);
            fresh.load().get(5, TimeUnit.SECONDS);
            assertEquals(0.7, fresh.multiplier(alice, "blocks", "stone", PriceModifiers.Mode.SELL));
        } finally {
            database.close();
        }
    }

    @Test
    void transactionLogAppendsAsyncToleratesFailureAndHonoursFormat() throws Exception {
        ShopConfig config = ShopConfig.defaults();
        ShopConfig.LogConfig logConfig = config.transactionLog();
        List<Runnable> queued = new ArrayList<>();
        TransactionLog log = new TransactionLog(temp, LOGGER, task -> {
            queued.add(task);
            return null;
        });
        ShopTestSupport.FakeShopEconomy economy = new ShopTestSupport.FakeShopEconomy();
        TransactionLog.Event event = new TransactionLog.Event("BUY", "Alice", "blocks", "stone", 16,
                24, 384, 0.9, 1000);
        log.log(logConfig, event, economy);
        assertEquals(1, queued.size(), "write is scheduled, not done inline");
        Path file = temp.resolve(logConfig.path());
        assertFalse(Files.exists(file));
        queued.get(0).run();
        String line = Files.readString(file).trim();
        assertTrue(line.contains("BUY Alice stone x16 384.00"), line);
        assertTrue(line.contains("1000.00"), line);

        // Disabled log writes nothing.
        ShopConfig.LogConfig disabled = new ShopConfig.LogConfig(false, "logs/off.log", "{player}");
        log.log(disabled, event, economy);
        assertEquals(1, queued.size());
        assertFalse(Files.exists(temp.resolve("logs/off.log")));

        // A failing write (path is a directory) is swallowed.
        Path dir = temp.resolve("logs/dir.log");
        Files.createDirectories(dir);
        ShopConfig.LogConfig broken = new ShopConfig.LogConfig(true, "logs/dir.log", "{player}");
        log.log(broken, event, economy);
        queued.get(1).run();

        // A scheduler that throws while scheduling never propagates to the transaction.
        TransactionLog throwing = new TransactionLog(temp, LOGGER, task -> {
            throw new IllegalStateException("async pool down");
        });
        throwing.log(logConfig, event, economy);

        // Custom format supports every placeholder.
        ShopConfig.LogConfig custom = new ShopConfig.LogConfig(true, "custom.log",
                "{type}|{player}|{shop}|{item}|{amount}|{unit}|{total}|{multiplier}|{balance}|{currency}|{time}");
        log.log(custom, event, economy);
        queued.get(2).run();
        String customLine = Files.readString(temp.resolve("custom.log")).trim();
        assertTrue(customLine.startsWith("BUY|Alice|blocks|stone|16|24.0000|384.00|0.9000|1000.00|fake|"), customLine);
    }
}
