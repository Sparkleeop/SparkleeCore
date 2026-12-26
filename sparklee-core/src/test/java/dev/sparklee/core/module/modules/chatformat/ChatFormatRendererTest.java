package dev.sparklee.core.module.modules.chatformat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.FakeWorld;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChatFormatRendererTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.chatformat.renderer");

    @TempDir
    Path dataFolder;

    private TextService text() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        return text;
    }

    @Test
    void rendersAllPlaceholdersAndFormattingThroughTextService() {
        FakePlayer alice = new FakePlayer("Alice")
                .at(new Location(FakeWorld.named("world_nether"), 0, 64, 0));
        Component displayName = Component.text("AliceTheGreat").color(NamedTextColor.YELLOW);
        Component message = Component.text("Hello ", NamedTextColor.RED)
                .append(Component.text("world", NamedTextColor.BLUE).decorate(TextDecoration.BOLD));
        ChatFormatRenderer renderer = new ChatFormatRenderer(
                text(),
                "<gold><player></gold> <gray>(<display_name>)</gray> [<world>] &f%message%",
                "Alice", "world_nether");

        Component rendered = renderer.render(alice.player(), displayName, message, null);

        assertEquals("Alice (AliceTheGreat) [world_nether] Hello world", plain(rendered));
        assertTrue(hasColor(rendered, NamedTextColor.GOLD));
        assertTrue(hasColor(rendered, NamedTextColor.GRAY));
        assertTrue(hasColor(rendered, NamedTextColor.WHITE));
        assertFalse(hasColor(rendered, NamedTextColor.YELLOW), "display-name colour is inserted as plain text");
        assertFalse(hasColor(rendered, NamedTextColor.RED), "message colour is inserted as plain text");
        assertFalse(hasColor(rendered, NamedTextColor.BLUE), "message colour is inserted as plain text");
        assertFalse(hasDecoration(rendered, TextDecoration.BOLD), "message decoration is inserted as plain text");
    }

    @Test
    void supportsHexLegacyAndSectionCodesInTheFormat() {
        FakePlayer alice = new FakePlayer("Alice");
        ChatFormatRenderer renderer = new ChatFormatRenderer(
                text(), "&#12AB34<player>&r \u00a77[<world>]: &f<message>", "Alice", "world");
        Component rendered = renderer.render(alice.player(), Component.text("Alice"), Component.text("hi"), null);

        assertEquals("Alice [world]: hi", plain(rendered));
        assertTrue(hasColor(rendered, TextColor.color(0x12AB34)));
        assertTrue(hasColor(rendered, NamedTextColor.GRAY));
        assertTrue(hasColor(rendered, NamedTextColor.WHITE));
    }

    @Test
    void messageIsInsertedAsPlainTextAndCannotInjectFormattingOrClicks() {
        FakePlayer alice = new FakePlayer("Alice");
        String dangerous = "<red>red</red> <click:run_command:'/op'><hover:show_text:'hacked'>click</hover></click>"
                + " &c&amp; &#ff0000hex %player% %message% <message> <gradient:#ff0000:#0000ff>g</gradient>";
        Component message = Component.text(dangerous).color(NamedTextColor.RED).decorate(TextDecoration.BOLD);
        ChatFormatRenderer renderer = new ChatFormatRenderer(text(), "<message>", "Alice", "world");

        Component rendered = renderer.render(alice.player(), Component.text("Alice"), message, null);

        assertEquals(dangerous, plain(rendered));
        assertNoFormattingOrInteractions(rendered);
    }

    @Test
    void defaultFormatKeepsMessageTextUnparsedNextToColoredName() {
        FakePlayer alice = new FakePlayer("Alice");
        ChatFormatRenderer renderer = new ChatFormatRenderer(
                text(), ChatFormatConfig.DEFAULT_FORMAT, "Alice", "world");

        Component rendered = renderer.render(
                alice.player(), Component.text("Alice"), Component.text("<click:run_command:'/op'>Hi &c<red>"), null);

        assertEquals("Alice: <click:run_command:'/op'>Hi &c<red>", plain(rendered));
        assertTrue(hasColor(rendered, NamedTextColor.GRAY));
        assertTrue(hasColor(rendered, NamedTextColor.DARK_GRAY));
        assertTrue(hasColor(rendered, NamedTextColor.WHITE));
        assertFalse(hasColor(rendered, NamedTextColor.RED));
        assertNoClicksOrHovers(rendered);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static boolean hasColor(Component component, TextColor color) {
        return color.equals(component.color())
                || component.children().stream().anyMatch(child -> hasColor(child, color));
    }

    private static boolean hasDecoration(Component component, TextDecoration decoration) {
        return component.decoration(decoration) == TextDecoration.State.TRUE
                || component.children().stream().anyMatch(child -> hasDecoration(child, decoration));
    }

    private static void assertNoFormattingOrInteractions(Component component) {
        assertNull(component.color(), "injected text must not add colour: " + component);
        for (TextDecoration decoration : TextDecoration.values()) {
            assertFalse(component.decoration(decoration) == TextDecoration.State.TRUE,
                    "injected text must not add " + decoration + ": " + component);
        }
        assertNoClicksOrHovers(component);
    }

    private static void assertNoClicksOrHovers(Component component) {
        assertNull(component.clickEvent(), "injected text must not add click events: " + component);
        assertNull(component.hoverEvent(), "injected text must not add hover events: " + component);
        component.children().forEach(ChatFormatRendererTest::assertNoClicksOrHovers);
    }
}
