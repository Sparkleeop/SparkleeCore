package dev.sparklee.core.module.modules.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShopLoaderTest {

    @TempDir
    Path pluginFolder;

    private ShopConfig defaults() {
        return ShopConfig.defaults();
    }

    @Test
    void bundledDefaultsLoadAndIncludeAMultiPageShop() throws Exception {
        ShopRegistry registry = ShopLoader.load(pluginFolder, defaults());

        assertEquals(6, registry.size());
        assertEquals(ShopLoader.DEFAULT_SHOPS.stream().sorted().toList(),
                registry.shops().stream().map(ShopDefinition::id).toList());
        assertTrue(registry.itemCount() >= 90, "default shops should offer plenty of items: " + registry.itemCount());
        ShopDefinition blocks = registry.find("blocks").orElseThrow();
        assertEquals(2, blocks.pages());
        assertFalse(blocks.itemsOnPage(0).isEmpty());
        assertFalse(blocks.itemsOnPage(1).isEmpty());
        assertEquals(54, blocks.size());
        assertTrue(Files.exists(pluginFolder.resolve("shops/blocks.yml")));
        assertTrue(Files.exists(pluginFolder.resolve("shops/tools.yml")));
        for (ShopDefinition shop : registry.shops()) {
            for (ShopItem item : shop.items()) {
                assertTrue(item.hasBuy() || item.hasSell());
                assertTrue(shop.layout().isItemSlot(item.slot()), shop.id() + "/" + item.id());
            }
        }
        ShopItem pickaxe = registry.findItem("tools", "diamond_pickaxe").orElseThrow();
        assertEquals(3, pickaxe.product().enchantments().get("fortune"));
        assertTrue(pickaxe.display().lore().get(0).contains("Fortune III"));
    }

    @Test
    void reloadReflectsAddedAndRemovedShopFiles() throws Exception {
        ShopConfig config = defaults();
        ShopLoader.load(pluginFolder, config);
        Files.delete(pluginFolder.resolve("shops/food.yml"));
        Files.writeString(pluginFolder.resolve("shops/extra.yml"),
                "title: \"&aExtra\"\nitems:\n  - { id: stick, slot: 10, product: { material: STICK, amount: 4 }, buy-price: 8 }\n",
                StandardCharsets.UTF_8);

        ShopRegistry reloaded = ShopLoader.load(pluginFolder, config);

        assertTrue(reloaded.find("food").isEmpty(), "removed shop disappears");
        assertTrue(reloaded.find("extra").isPresent(), "added shop appears");
        assertEquals(6, reloaded.size());
        assertEquals(4, reloaded.findItem("extra", "stick").orElseThrow().bundleSize());
    }

    @Test
    void userShopsPreventDefaultExtraction() throws Exception {
        Path shops = pluginFolder.resolve("shops");
        Files.createDirectories(shops);
        Files.writeString(shops.resolve("custom.yml"),
                "title: \"&aCustom\"\nitems:\n  - { id: apple, slot: 10, product: { material: APPLE, amount: 2 }, sell-price: 4 }\n",
                StandardCharsets.UTF_8);

        ShopRegistry registry = ShopLoader.load(pluginFolder, defaults());

        assertEquals(1, registry.size());
        assertEquals("custom", registry.shops().get(0).id());
        assertFalse(Files.exists(shops.resolve("blocks.yml")));
    }

    @Test
    void strictValidationRejectsBadShopFilesWithShopContext() throws Exception {
        assertBad("title: Test\nitems:\n  - { id: a, slot: 10, product: STONE, buy-price: 1 }\n"
                + "  - { id: b, slot: 10, product: DIRT, buy-price: 1 }\n",
                "two items in page 1 slot 10");
        assertBad("title: Test\nitems:\n  - { id: a, slot: 0, product: STONE, buy-price: 1 }\n",
                "not an item slot");
        assertBad("title: Test\nitems:\n  - { id: a, slot: 10, product: STONE }\n",
                "needs buy-price and/or sell-price");
        assertBad("title: Test\nbogus-key: 1\nitems:\n  - { id: a, slot: 10, product: STONE, buy-price: 1 }\n",
                "unknown key 'bogus-key'");
        assertBad("title: Test\nitems:\n  - { id: a, slot: 10, product: { material: NOT_A_THING }, buy-price: 1 }\n",
                "not a valid item material");
        assertBad("title: Test\nitems:\n  - { id: a, slot: 10, product: STONE, buy-price: free }\n",
                "buy-price");
        assertBad("title: Test\nitems:\n  - { id: a, slot: 10, product: { material: STONE, amount: 65 }, buy-price: 1 }\n",
                "amount must be 1..64");
        assertBad("title: Test\nitems:\n  - { id: a, slot: 10, product: STONE, buy-price: 1, bogus: 1 }\n",
                "unknown key 'bogus'");
        assertBad("title: Test\nitems: []\n", "non-empty list");
        assertBad("title: Test\nsize: 27\nlayout:\n  - FFFFFFFFF\n  - FIIIIIIIF\n  - FFFFFFFFFF\nitems:\n  - { id: a, slot: 10, product: STONE, buy-price: 1 }\n",
                "9 characters");
    }

    @Test
    void validatesShopIdSlotsCapsPermissionsAndAbbreviatedPrices() throws Exception {
        Path shops = pluginFolder.resolve("shops");
        Files.createDirectories(shops);
        Files.writeString(shops.resolve("bad name.yml"),
                "title: Test\nitems:\n  - { id: a, slot: 10, product: STONE, buy-price: 1 }\n",
                StandardCharsets.UTF_8);
        IllegalArgumentException nameError = assertThrows(IllegalArgumentException.class,
                () -> ShopLoader.load(pluginFolder, defaults()));
        assertTrue(nameError.getMessage().contains("lowercase letters"), nameError.getMessage());

        Files.delete(shops.resolve("bad name.yml"));
        Files.writeString(shops.resolve("deep.yml"), """
                title: "&6Deep"
                permission: shop.deep
                disabled-worlds: [creative]
                disabled-gamemodes: [adventure]
                size: 27
                items:
                  - id: vip
                    slot: 10
                    permission: shop.vip
                    display: { material: DIAMOND, name: "&bVIP Diamond", lore: ["&7Line"] }
                    product: { material: DIAMOND, amount: 2, unbreakable: true, custom-model-data: 7 }
                    buy-price: 1.5k
                    sell-price: 250.5
                    commands: ["say bought {player}"]
                    buy-cap: 2
                    sell-cap: 3
                  - { id: free, slot: 11, display: { material: STICK, name: "Stick" }, sell-price: 0.5 }
                """, StandardCharsets.UTF_8);
        ShopRegistry registry = ShopLoader.load(pluginFolder, defaults());
        ShopDefinition deep = registry.find("deep").orElseThrow();
        assertEquals("shop.deep", deep.permission());
        assertEquals(java.util.Set.of("creative"), deep.disabledWorlds());
        assertEquals(java.util.Set.of("ADVENTURE"), deep.disabledGamemodes());
        assertEquals(27, deep.size());
        ShopItem vip = deep.findItem("vip").orElseThrow();
        assertEquals(1500d, vip.buyPrice());
        assertEquals(250.5d, vip.sellPrice());
        assertEquals("shop.vip", vip.permission());
        assertEquals(List.of("say bought {player}"), vip.commands());
        assertEquals(2, vip.buyCap());
        assertEquals(3, vip.sellCap());
        assertEquals(7, vip.product().customModelData());
        assertTrue(vip.product().unbreakable());
        // display amount without product: product defaults to the display material
        ShopItem free = deep.findItem("free").orElseThrow();
        assertFalse(free.hasBuy());
        assertEquals(1, free.bundleSize());
    }

    private void assertBad(String yaml, String needle) throws Exception {
        Path file = pluginFolder.resolve("shops/bad.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, yaml, StandardCharsets.UTF_8);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ShopLoader.load(pluginFolder, defaults()));
        assertTrue(error.getMessage().contains(needle),
                "expected '" + needle + "' in: " + error.getMessage());
        Files.deleteIfExists(file);
    }
}
