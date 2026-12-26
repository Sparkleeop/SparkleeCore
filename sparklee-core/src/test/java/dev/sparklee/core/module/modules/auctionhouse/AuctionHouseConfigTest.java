package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionHouseConfigTest {

    @TempDir
    Path dataFolder;

    @Test
    void firstLoadWritesCommentedDefaults() throws Exception {
        Path file = dataFolder.resolve("features/auctionhouse.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "enabled: true\n");

        AuctionHouseConfig config = AuctionHouseConfig.loadOrCreate(file);

        assertEquals(1_000_000_000.0, config.maxPrice());
        assertEquals(10, config.maxListingsPerPlayer());
        assertEquals(2.0, config.listingFeePercent());
        assertEquals(0.0, config.listingFeeFlat());
        assertEquals(48, config.durationHours());
        assertEquals(48L * 3_600_000L, config.durationMillis());
        assertEquals(2.0, config.feeFor(100.0), 1e-9);
        assertEquals(0.0, config.feeFor(0.0), 1e-9);
        assertTrue(config.isValidPrice(0.01));
        assertTrue(config.isValidPrice(1_000_000_000.0));
        assertTrue(!config.isValidPrice(0));
        assertTrue(!config.isValidPrice(-5));
        assertTrue(!config.isValidPrice(Double.NaN));
        assertTrue(!config.isValidPrice(1_000_000_000.01));

        String text = Files.readString(file);
        assertTrue(text.startsWith("enabled: true\n"), text);
        assertTrue(text.contains("# Maximum price one listing may be sold for.\nmax-price: 1.0E9\n")
                || text.contains("# Maximum price one listing may be sold for.\nmax-price: 1000000000.0\n"), text);
        assertTrue(text.contains("max-listings-per-player: 10"), text);
        assertTrue(text.contains("listing-fee-percent: 2.0"), text);
        assertTrue(text.contains("listing-fee-flat: 0.0"), text);
        assertTrue(text.contains("duration-hours: 48"), text);
        assertTrue(text.contains("# Listing fee: percentage"), text);

        // Second load does not append duplicates.
        AuctionHouseConfig.loadOrCreate(file);
        assertEquals(text, Files.readString(file));
    }

    @Test
    void existingValuesAreKeptAndOnlyMissingKeysAreAppended() throws Exception {
        Path file = dataFolder.resolve("auctionhouse.yml");
        Files.writeString(file, "enabled: true\nmax-price: 5000\nlisting-fee-percent: 5\n"
                + "listing-fee-flat: 1.5\nduration-hours: 12\n");

        AuctionHouseConfig config = AuctionHouseConfig.loadOrCreate(file);

        assertEquals(5000.0, config.maxPrice());
        assertEquals(10, config.maxListingsPerPlayer());
        assertEquals(5.0, config.listingFeePercent());
        assertEquals(1.5, config.listingFeeFlat());
        assertEquals(12, config.durationHours());
        assertEquals(1.5 + 5000.0 * 0.05, config.feeFor(5000.0), 1e-9);
        String text = Files.readString(file);
        assertTrue(text.contains("max-listings-per-player: 10"), text);
        assertTrue(!text.contains("# Maximum price"), text);
    }

    @Test
    void rejectsOutOfRangeAndWrongTypeValues() throws Exception {
        Path file = dataFolder.resolve("bad.yml");
        Files.writeString(file, "max-price: -1\n");
        assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file));
        assertTrue(!Files.readString(file).contains("max-listings"), "invalid file must not be modified");

        Files.writeString(file, "max-price: too-much\n");
        assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file));

        Files.writeString(file, "max-price: 100\nmax-listings-per-player: 0\n");
        assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file));

        Files.writeString(file, "max-listings-per-player: 2.5\n");
        assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file));

        Files.writeString(file, "listing-fee-percent: 101\n");
        assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file));

        Files.writeString(file, "listing-fee-flat: -0.01\n");
        assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file));

        Files.writeString(file, "duration-hours: 0\n");
        assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file));

        Files.writeString(file, "max-price: 100\nmax-price:\n");
        assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file));
    }

    @Test
    void recordValidationMatchesLoaderRules() {
        assertThrows(IllegalArgumentException.class,
                () -> new AuctionHouseConfig(0, 10, 2, 0, 48));
        assertThrows(IllegalArgumentException.class,
                () -> new AuctionHouseConfig(100, 0, 2, 0, 48));
        assertThrows(IllegalArgumentException.class,
                () -> new AuctionHouseConfig(100, 10, -1, 0, 48));
        assertThrows(IllegalArgumentException.class,
                () -> new AuctionHouseConfig(100, 10, 2, -1, 48));
        assertThrows(IllegalArgumentException.class,
                () -> new AuctionHouseConfig(100, 10, 2, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new AuctionHouseConfig(Double.NaN, 10, 2, 0, 48));
    }
}
