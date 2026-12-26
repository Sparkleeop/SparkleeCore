package dev.sparklee.core.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TextServiceTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.text");

    @TempDir
    Path dataFolder;

    private TextService service(String language, PlaceholderHook hook) {
        TextService service = new TextService(dataFolder, LOGGER, language, hook);
        service.load();
        return service;
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Player proxyPlayer() {
        return (Player) Proxy.newProxyInstance(
                TextServiceTest.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("toString")) {
                        return "FakePlayer";
                    }
                    return null;
                });
    }

    @Test
    void copiesDefaultsToDiskAndRendersEnglishByDefault() {
        Messages messages = service("en", null).bundle("texttest");

        assertEquals("Welcome, Steve!", plain(messages.get("welcome", "player", "Steve")));
        assertTrue(Files.exists(dataFolder.resolve("lang/texttest/en.yml")));
        assertTrue(Files.exists(dataFolder.resolve("lang/texttest/pl.yml")));
        assertEquals("English only", plain(messages.get("only_en")));
        assertEquals("42", plain(messages.get("number")));
    }

    @Test
    void usesConfiguredLanguageAndFallsBackToEnglishForMissingKeys() {
        Messages messages = service("pl", null).bundle("texttest");

        assertEquals("Witaj, Ania!", plain(messages.get("welcome", "player", "Ania")));
        assertEquals("English only", plain(messages.get("only_en")));
        assertEquals("Nested value for Ola", plain(messages.get("nested.key", "player", "Ola")));
    }

    @Test
    void legacyCodesAndHexRenderAsColouredComponents() {
        Messages messages = service("en", null).bundle("texttest");

        Component legacy = messages.get("legacy");
        assertEquals("Gold  bold  plain", plain(legacy));
        assertTrue(hasColor(legacy, NamedTextColor.GOLD));
        assertTrue(hasDecoration(legacy, TextDecoration.BOLD));

        Component hex = messages.get("hex");
        assertEquals("Hex colour", plain(hex));
        assertTrue(hasColor(hex, TextColor.color(0x12AB34)));
    }

    private static boolean hasColor(Component component, TextColor color) {
        return color.equals(component.color())
                || component.children().stream().anyMatch(child -> hasColor(child, color));
    }

    private static boolean hasDecoration(Component component, TextDecoration decoration) {
        return component.decoration(decoration) == TextDecoration.State.TRUE
                || component.children().stream().anyMatch(child -> hasDecoration(child, decoration));
    }

    @Test
    void miniMessageTagsRenderTogetherWithPlaceholders() {
        Component component = service("en", null).bundle("texttest").get("mini", "player", "Steve");
        assertEquals("Fancy Steve", plain(component));
    }

    @Test
    void placeholderValuesAreNeverParsedAsFormatting() {
        Component component = service("en", null).bundle("texttest").get("welcome", "player", "<red>Bob");
        assertEquals("Welcome, <red>Bob!", plain(component));
        // The red in the value stayed plain text; the template's &a still coloured the message.
        assertTrue(hasColor(component, NamedTextColor.GREEN));
        assertFalse(hasColor(component, NamedTextColor.RED));
    }

    @Test
    void diskEditsWinAndAreNeverOverwrittenByDefaults() throws IOException {
        TextService first = service("en", null);
        first.bundle("texttest");

        Path english = dataFolder.resolve("lang/texttest/en.yml");
        String edited = Files.readString(english).replace("Welcome, <player>!", "Hi %player% from disk");
        Files.writeString(english, edited);

        Messages messages = service("en", null).bundle("texttest");
        assertEquals("Hi Steve from disk", plain(messages.get("welcome", "player", "Steve")));
        assertEquals(edited, Files.readString(english));
    }

    @Test
    void adminAddedLocaleFileIsUsedWhenConfigured() throws IOException {
        service("en", null).bundle("texttest");
        Files.writeString(dataFolder.resolve("lang/texttest/de.yml"), "welcome: \"Hallo, <player>!\"\n");

        Messages messages = service("de", null).bundle("texttest");
        assertEquals("Hallo, Steve!", plain(messages.get("welcome", "player", "Steve")));
        // Missing German key falls back to English.
        assertEquals("English only", plain(messages.get("only_en")));
    }

    @Test
    void missingKeyGivesVisibleRedMarkerAndRawIsNull() {
        Messages messages = service("en", null).bundle("texttest");
        assertNull(messages.raw("does_not_exist"));
        Component missing = messages.get("does_not_exist");
        assertEquals("[missing message: texttest.does_not_exist]", plain(missing));
        assertEquals(NamedTextColor.RED, missing.color());
    }

    @Test
    void placeholderHookExpandsForPlayersAndOutputIsFormatted() {
        PlaceholderHook hook = (player, text) -> text.replace("%server_online%", "7 &lplayers");
        Messages messages = service("en", hook).bundle("texttest");

        // Without a player there is nothing to expand for.
        assertEquals("Online: %server_online% ok", plain(messages.get("papi")));

        Component expanded = messages.get(proxyPlayer(), "papi");
        assertEquals("Online: 7 players ok", plain(expanded));
        assertTrue(hasColor(expanded, NamedTextColor.GREEN));
        assertTrue(hasDecoration(expanded, TextDecoration.BOLD));
    }

    @Test
    void withoutPlaceholderApiPapiTextStaysAsWritten() {
        Messages messages = service("en", null).bundle("texttest");
        assertEquals("Online: %server_online% ok", plain(messages.get(proxyPlayer(), "papi")));
    }

    @Test
    void rendersCustomTemplatesWithFormattingPlaceholdersAndHook() {
        PlaceholderHook hook = (player, text) -> text.replace("%server_online%", "7 &lplayers");
        Messages messages = service("en", hook).bundle("texttest");

        Component broadcast = messages.renderTemplate("&6[Broadcast] &f<message>", "message", "Hi <red>there");
        assertEquals("[Broadcast] Hi <red>there", plain(broadcast));
        assertTrue(hasColor(broadcast, NamedTextColor.GOLD));
        assertEquals("[Broadcast] ok", plain(messages.renderTemplate("&6[Broadcast] &f%message%", "message", "ok")));

        Component expanded = messages.renderTemplate(proxyPlayer(), "&a<player>: %server_online%", "player", "Steve");
        assertEquals("Steve: 7 players", plain(expanded));
        assertTrue(hasColor(expanded, NamedTextColor.GREEN));
        assertTrue(hasDecoration(expanded, TextDecoration.BOLD));

        assertThrows(IllegalArgumentException.class, () -> messages.renderTemplate("<message>", "bad name", "x"));
        assertThrows(NullPointerException.class, () -> messages.renderTemplate(null));
    }

    @Test
    void rejectsBadPlaceholderArguments() {
        Messages messages = service("en", null).bundle("texttest");
        assertThrows(IllegalArgumentException.class, () -> messages.get("welcome", "player"));
        assertThrows(IllegalArgumentException.class, () -> messages.get("welcome", "bad name", "x"));
        assertThrows(IllegalArgumentException.class, () -> messages.get("welcome", "player", (String) null));
        assertThrows(IllegalArgumentException.class, () -> service("en", null).bundle("Bad/Id"));
    }

    @Test
    void invalidLanguageFallsBackToEnglish() {
        TextService service = service("not a locale!", null);
        assertEquals("en", service.language());
        assertEquals("Welcome, Steve!", plain(service.bundle("texttest").get("welcome", "player", "Steve")));

        TextService blank = new TextService(dataFolder, LOGGER, "");
        assertEquals("en", blank.language());
    }

    @Test
    void bundleWithoutAnyFilesStillGivesMissingMarker() {
        Messages messages = service("en", null).bundle("nomessages");
        assertEquals("[missing message: nomessages.hello]", plain(messages.get("hello")));
        assertNotNull(messages.bundleId());
        assertFalse(messages.raw("hello") != null);
    }
}
