package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.testsupport.StubItem;
import java.util.Base64;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class AuctionItemCodecTest {

    @Test
    void roundTripsExactItemStackData() {
        StubItem sword = new StubItem("diamond-sword", 3);
        String encoded = ItemCodec.encode(sword);
        ItemStack decoded = ItemCodec.decode(encoded);
        assertTrue(decoded instanceof StubItem);
        assertEquals(sword, decoded);
        assertEquals("diamond-sword", ((StubItem) decoded).tag());
        assertEquals(3, decoded.getAmount());
        // Encoded form is plain Base64 text (safe to store and pass across threads).
        assertTrue(encoded.matches("[A-Za-z0-9+/=]+"));
        assertTrue(!new String(Base64.getDecoder().decode(encoded)).contains("enabled"));
    }

    @Test
    void rejectsMissingEmptyAndCorruptData() {
        assertThrows(IllegalArgumentException.class, () -> ItemCodec.encode(null));
        assertThrows(IllegalArgumentException.class, () -> ItemCodec.encode(new StubItem("x", 0)));
        assertThrows(NullPointerException.class, () -> ItemCodec.decode(null));
        assertThrows(IllegalArgumentException.class, () -> ItemCodec.decode("%%%not-base64%%%"));
        assertThrows(IllegalArgumentException.class, () -> ItemCodec.decode(base64("not: [valid: yaml")));
        assertThrows(IllegalArgumentException.class, () -> ItemCodec.decode(base64("other: 1\n")));
        assertThrows(IllegalArgumentException.class, () -> ItemCodec.decode(base64("item: null\n")));
        assertThrows(IllegalArgumentException.class,
                () -> ItemCodec.decode(base64("item:\n  ==: org.bukkit.inventory.ItemStack\n  amount: 1\n")));
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
