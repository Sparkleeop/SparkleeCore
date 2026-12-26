package dev.sparklee.core.text;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TextFormatTest {

    @Test
    void convertsAmpersandColours() {
        assertEquals("<green>hello <red>world", TextFormat.toMiniMessage("&ahello &cworld"));
    }

    @Test
    void convertsHexColours() {
        assertEquals("<#12AB34>hex", TextFormat.toMiniMessage("&#12AB34hex"));
        assertEquals("<#aabbcc>lower", TextFormat.toMiniMessage("&#aabbcclower"));
    }

    @Test
    void convertsSectionSignCodesToo() {
        assertEquals("<green>green <#FFAA00>hex", TextFormat.toMiniMessage("\u00a7agreen \u00a7#FFAA00hex"));
    }

    @Test
    void convertsEveryLegacyCode() {
        String[][] codes = {
            {"0", "black"}, {"1", "dark_blue"}, {"2", "dark_green"}, {"3", "dark_aqua"},
            {"4", "dark_red"}, {"5", "dark_purple"}, {"6", "gold"}, {"7", "gray"},
            {"8", "dark_gray"}, {"9", "blue"}, {"a", "green"}, {"b", "aqua"},
            {"c", "red"}, {"d", "light_purple"}, {"e", "yellow"}, {"f", "white"},
            {"k", "obfuscated"}, {"l", "bold"}, {"m", "strikethrough"}, {"n", "underlined"},
            {"o", "italic"}, {"r", "reset"}
        };
        for (String[] pair : codes) {
            assertEquals("<" + pair[1] + ">", TextFormat.toMiniMessage("&" + pair[0]), "code &" + pair[0]);
            assertEquals("<" + pair[1] + ">", TextFormat.toMiniMessage("&" + pair[0].toUpperCase()), "code &" + pair[0]);
        }
    }

    @Test
    void mixesMiniMessageAndLegacy() {
        assertEquals("<bold><green>Hi <#FFAA00>there</bold>", TextFormat.toMiniMessage("<bold>&aHi &#FFAA00there</bold>"));
    }

    @Test
    void leavesLoneAmpersandsUnknownCodesAndBadHexAlone() {
        assertEquals("Tom & Jerry &z &#12345 &#1234567 &", TextFormat.toMiniMessage("Tom & Jerry &z &#12345 &#1234567 &"));
    }

    @Test
    void nullAndEmptyBecomeEmpty() {
        assertEquals("", TextFormat.toMiniMessage(null));
        assertEquals("", TextFormat.toMiniMessage(""));
    }
}
