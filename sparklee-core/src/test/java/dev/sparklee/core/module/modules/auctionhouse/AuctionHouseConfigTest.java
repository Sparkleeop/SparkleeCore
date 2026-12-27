package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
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


    // ---- v2 sections ------------------------------------------------------

    @Test
    void v2DefaultsAreAppendedCommentedAndDisabledWebhookIsSafe() throws Exception {
        Path file = dataFolder.resolve("v2-defaults/features/auctionhouse.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "enabled: true\n");

        AuctionHouseConfig config = AuctionHouseConfig.loadOrCreate(file);

        assertEquals("money", config.defaultCurrency());
        assertNotNull(config.enabledCurrency("money"));
        assertEquals(0.0, config.taxPercent());
        assertEquals(0, config.globalMaxListings());
        assertTrue(config.categoriesEnabled());
        assertTrue(config.categories().containsKey("all"));
        assertTrue(config.categories().containsKey("weapons"));
        assertTrue(config.blacklist().enabled());
        assertTrue(config.blacklist().materials().contains("BEDROCK"));
        assertFalse(config.webhook().enabled());
        assertEquals("", config.webhook().url());
        assertTrue(config.announcements().actionBarEnabled());
        assertEquals(5, config.announcements().throttleSeconds());
        assertTrue(config.formatting().abbreviateNumbers());
        assertEquals(1_000_000.0, config.formatting().abbreviateThreshold(), 1e-9);
        assertEquals(60, config.sync().sweepSeconds());
        assertTrue(config.guiIcons().containsKey("currency"));

        String text = Files.readString(file);
        assertTrue(text.contains("currencies:\n  money:"), text);
        assertTrue(text.contains("webhooks:\n  discord:\n    enabled: false"), text);
        assertTrue(text.contains("blacklist:\n  enabled: true"), text);
        assertTrue(text.contains("categories:\n  enabled: true"), text);
        assertTrue(text.contains("gui:\n  icons:"), text);
        assertTrue(text.contains("sync:\n  sweep-seconds: 60"), text);
        assertFalse(text.contains("poll-seconds"), "fresh defaults must not contain removed sync keys");
        assertFalse(text.contains("pending-recovery-seconds"), "fresh defaults must not contain removed sync keys");
        assertFalse(text.contains("lease-seconds"), "fresh defaults must not contain removed sync keys");
        assertEquals(text, Files.readString(file));
        AuctionHouseConfig.loadOrCreate(file);
        assertEquals(text, Files.readString(file));
    }

    @Test
    void multiCurrencyConfigReadsPerCurrencyRulesAndExplicitCategories() throws Exception {
        Path file = dataFolder.resolve("multi.yml");
        Files.writeString(file, """
                max-price: 1000000
                max-listings-per-player: 2
                listing-fee-percent: 1.0
                listing-fee-flat: 0.5
                duration-hours: 24
                tax-percent: 2.0
                global-max-listings: 250
                listing-limits:
                  vip: 4
                  legend: 9
                default-currency: gems
                currencies:
                  money:
                    enabled: true
                    backend: shared
                    display-name: Coins
                    symbol: "$"
                    decimals: 2
                    max-price: 500000
                    duration-hours: 12
                    listing-fee-percent: 3.0
                    listing-fee-flat: 1.0
                    tax-percent: 5.0
                  gems:
                    enabled: true
                    backend: sparklee
                    display-name: Gems
                    symbol: "GEM "
                    decimals: 0
                    max-price: 9000
                    duration-hours: 6
                    listing-fee-percent: 0.0
                    listing-fee-flat: 2.0
                    tax-percent: 10.0
                    starting-balance: 500.0
                  old:
                    enabled: false
                    backend: placeholder
                categories:
                  enabled: true
                  list:
                    all:
                      display-name: Everything
                    blocks:
                      display-name: Building
                      materials: [STONE, OAK_PLANKS]
                      icon: BRICKS
                blacklist:
                  enabled: true
                  materials: [BEDROCK, COMMAND_BLOCK]
                  name-contains: [admin]
                  lore-contains: [soulbound]
                  enchantments: [sharpness]
                  nbt-keys: [customTag]
                  block-container-contents: true
                  check-container-contents: false
                webhooks:
                  discord:
                    enabled: true
                    url: "https://example.invalid/api/webhooks/123/secret"
                    new-listing: false
                    purchase: true
                    username: "Server AH"
                    avatar-url: "https://example.invalid/avatar.png"
                    timeout-seconds: 9
                announcements:
                  action-bar:
                    enabled: false
                    throttle-seconds: 12
                formatting:
                  abbreviate-numbers: false
                  abbreviate-threshold: 5000.0
                sync:
                  sweep-seconds: 30
                  poll-seconds: 7
                  pending-recovery-seconds: 22
                  lease-seconds: 45
                """);

        AuctionHouseConfig config = AuctionHouseConfig.loadOrCreate(file);

        assertEquals("gems", config.defaultCurrency());
        assertEquals(2, config.enabledCurrencies().size());
        assertEquals("money", config.enabledCurrency("money").id());
        assertTrue(config.enabledCurrencies().stream().noneMatch(c -> c.id().equals("old")));
        CurrencySettings gems = config.enabledCurrency("gems");
        assertEquals(0, gems.decimals());
        assertEquals(9000.0, gems.maxPrice(), 1e-9);
        assertEquals(6, gems.durationHours());
        assertEquals(2.0, gems.feeFor(100.0), 1e-9);
        assertEquals(10.0, gems.taxFor(100.0), 1e-9);
        assertEquals(500.0, gems.startingBalance(), 1e-9);
        CurrencySettings money = config.enabledCurrency("money");
        assertEquals(4.0, money.feeFor(100.0), 1e-9); // 1.0 flat + 3.0 percent
        assertEquals(5.0, money.taxFor(100.0), 1e-9);
        assertEquals(500000.0, money.maxPrice(), 1e-9);
        assertEquals(12, money.durationHours());

        assertEquals(250, config.globalMaxListings());
        assertEquals(9, config.listingLimitFor(p -> p.equals("sparklee.auctionhouse.limit.legend")));
        assertEquals(4, config.listingLimitFor(p -> p.equals("sparklee.auctionhouse.limit.vip")));
        assertEquals(2, config.listingLimitFor(p -> false));

        // Explicit list replaces defaults except 'all', which always stays.
        assertTrue(config.categories().containsKey("all"));
        assertEquals("Everything", config.categories().get("all").displayName());
        assertTrue(config.categories().containsKey("blocks"));
        assertEquals(java.util.List.of("STONE", "OAK_PLANKS"), config.categories().get("blocks").materials());
        assertFalse(config.categories().containsKey("weapons"));
        assertFalse(config.categories().containsKey("food"));

        assertTrue(config.blacklist().nameContains().contains("admin"));
        assertTrue(config.blacklist().blockContainerContents());
        assertFalse(config.blacklist().checkContainerContents());

        assertTrue(config.webhook().enabled());
        assertFalse(config.webhook().notifyListings());
        assertTrue(config.webhook().notifyPurchases());
        assertEquals("Server AH", config.webhook().username());
        assertEquals(9, config.webhook().timeoutSeconds());

        assertFalse(config.announcements().actionBarEnabled());
        assertEquals(12, config.announcements().throttleSeconds());
        assertFalse(config.formatting().abbreviateNumbers());
        assertEquals(30, config.sync().sweepSeconds(),
                "legacy sync keys alongside sweep-seconds load without error and are ignored");
        String saved = Files.readString(file);
        assertTrue(saved.contains("poll-seconds: 7"), "existing old config content is not rewritten");
    }

    @Test
    void legacySyncKeysWithoutSweepUseDefaultAndAreAcceptedWithoutError() throws Exception {
        Path file = dataFolder.resolve("legacy-sync/features/auctionhouse.yml");
        Files.createDirectories(file.getParent());
        String legacy = "enabled: true\nsync:\n  poll-seconds: 5\n"
                + "  pending-recovery-seconds: 0\n  lease-seconds: 2\n";
        Files.writeString(file, legacy);

        AuctionHouseConfig config = AuctionHouseConfig.loadOrCreate(file);

        assertEquals(60, config.sync().sweepSeconds());
        String saved = Files.readString(file);
        assertTrue(saved.startsWith(legacy),
                "legacy sync keys and values are preserved, missing sections are appended normally");
        assertFalse(saved.contains("sweep-seconds"), "existing sync section is not rewritten");
    }

    @Test
    void invalidV2ValuesAreRejectedWithoutRewritingTheFile() throws Exception {
        Path file = dataFolder.resolve("bad-v2.yml");
        String[] badConfigs = {
            "webhooks:\n  discord:\n    enabled: true\n    url: \"\"\n",
            "webhooks:\n  discord:\n    enabled: true\n    url: \"ftp://example.invalid/hook\"\n",
            "webhooks:\n  discord:\n    enabled: false\n    timeout-seconds: 0\n",
            "sync:\n  sweep-seconds: 0\n",
            "sync:\n  sweep-seconds: 3601\n",
            "announcements:\n  action-bar:\n    throttle-seconds: -1\n",
            "formatting:\n  abbreviate-threshold: 0\n",
            "categories:\n  enabled: not-a-boolean\n",
            "blacklist:\n  enabled: maybe\n",
            "currencies:\n  Bad Id:\n    backend: shared\n",
            "currencies:\n  money:\n    backend: unknown\n",
            "currencies:\n  money:\n    decimals: 9\n",
            "currencies:\n  money:\n    tax-percent: 101\n",
            "currencies:\n  money:\n    max-price: 0\n",
            "currencies:\n  money:\n    duration-hours: 0\n",
            "listing-limits:\n  bad permission!: 2\n",
            "listing-limits:\n  vip: 0\n",
            "default-currency: missing\ncurrencies:\n  money:\n    backend: shared\n",
            "default-currency: 5\n"
        };
        for (String content : badConfigs) {
            Files.writeString(file, content);
            assertThrows(IllegalArgumentException.class, () -> AuctionHouseConfig.loadOrCreate(file), content);
            assertEquals(content, Files.readString(file), "invalid config must not be rewritten: " + content);
        }
    }

    @Test
    void formattingAndPricesUsePerCurrencyDecimalsAndAbbreviation() {
        CurrencySettings coins = new CurrencySettings("coins", true, "shared", "Coins", "C", 2,
                1000, 1, 1.0, 0, 5.0, 0);
        CurrencySettings tokens = new CurrencySettings("tokens", true, "sparklee", "Tokens", "T", 0,
                1000, 1, 0, 0, 0, 0);
        FormattingSettings compact = new FormattingSettings(true, 1000.0);
        assertEquals("C1234.50", MoneyFormatter.format(1234.5, coins, null, new FormattingSettings(false, 1000), false));
        assertEquals("T1235", MoneyFormatter.format(1234.5, tokens, null, new FormattingSettings(false, 1000), false));
        assertEquals("C1.23k", MoneyFormatter.format(1234.5, coins, null, compact, false));
        assertEquals("1.5m", MoneyFormatter.compact(1_500_000));
        assertEquals("2b", MoneyFormatter.compact(2_000_000_000));
        assertEquals("1t", MoneyFormatter.compact(1_000_000_000_000.0));
        assertEquals(1.005, coins.feeFor(100.5), 1e-9);
        assertEquals(5.0, coins.taxFor(100), 1e-9);
        assertEquals(java.util.Map.of("money", 1), Map.of("money", 1));

        assertThrows(IllegalArgumentException.class,
                () -> new CurrencySettings("x", true, "shared", "X", "", -1, 10, 1, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new CurrencySettings("x", true, "shared", "X", "", 2, 10, 1, 0, 0, 0, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new CurrencySettings("", true, "shared", "X", "", 2, 10, 1, 0, 0, 0, 0));
    }
}
