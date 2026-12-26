package dev.sparklee.core.module.modules.chatformat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.FakeWorld;
import dev.sparklee.core.text.TextService;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChatFormatListenerTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.chatformat.listener");
    private static final String VIP_FORMAT = "&6[VIP] &e<player>&7: &f<message>";
    private static final String STAFF_FORMAT = "&4[Staff] &f<player>&7: &f<message>";

    @TempDir
    Path dataFolder;

    private TextService text;
    private ChatFormatConfig config;
    private ChatFormatListener listener;

    @BeforeEach
    void setUp() {
        text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        config = new ChatFormatConfig(ChatFormatConfig.DEFAULT_FORMAT, List.of(
                new ChatFormatConfig.PermissionFormat("group.vip", VIP_FORMAT),
                new ChatFormatConfig.PermissionFormat("group.staff", STAFF_FORMAT)));
        listener = new ChatFormatListener(config, text);
    }

    @Test
    void installsRendererUsingFirstMatchingPermissionFormatOrDefault() {
        FakePlayer vip = new FakePlayer("Vip").grant("group.vip", "group.staff");
        Component message = Component.text("Hello");
        AsyncChatEvent vipEvent = event(vip.player(), message);

        listener.onChat(vipEvent);

        assertInstanceOf(ChatFormatRenderer.class, vipEvent.renderer());
        assertEquals(message, vipEvent.message(), "the original message component is left untouched");
        Component vipRendered = vipEvent.renderer()
                .render(vip.player(), Component.text("Vip"), message, null);
        assertEquals("[VIP] Vip: Hello", plain(vipRendered));
        assertTrue(hasColor(vipRendered, NamedTextColor.GOLD));
        assertTrue(hasColor(vipRendered, NamedTextColor.YELLOW));

        FakePlayer staff = new FakePlayer("Staff").grant("group.staff");
        AsyncChatEvent staffEvent = event(staff.player(), message);
        listener.onChat(staffEvent);
        assertEquals("[Staff] Staff: Hello",
                plain(staffEvent.renderer().render(staff.player(), Component.text("Staff"), message, null)));

        FakePlayer guest = new FakePlayer("Guest");
        AsyncChatEvent guestEvent = event(guest.player(), message);
        listener.onChat(guestEvent);
        Component guestRendered = guestEvent.renderer()
                .render(guest.player(), Component.text("Guest"), message, null);
        assertEquals("Guest: Hello", plain(guestRendered));
        assertTrue(hasColor(guestRendered, NamedTextColor.GRAY));
        assertTrue(hasColor(guestRendered, NamedTextColor.DARK_GRAY));
        assertTrue(hasColor(guestRendered, NamedTextColor.WHITE));
    }

    @Test
    void usesEventWorldPlayerNameAndRendererDisplayName() {
        ChatFormatListener customListener = new ChatFormatListener(
                new ChatFormatConfig("<player> @ <world> (<display_name>): <message>", List.of()), text);
        FakePlayer alice = new FakePlayer("Alice")
                .at(new Location(FakeWorld.named("world_the_end"), 0, 64, 0));
        Component message = Component.text("Hi there");
        AsyncChatEvent event = event(alice.player(), message);

        customListener.onChat(event);

        Component rendered = event.renderer()
                .render(alice.player(), Component.text("AliceDisplay"), message, null);
        assertEquals("Alice @ world_the_end (AliceDisplay): Hi there", plain(rendered));
    }

    @Test
    void cancelledEventIsLeftUntouched() {
        FakePlayer guest = new FakePlayer("Guest");
        AsyncChatEvent event = event(guest.player(), Component.text("Hello"));
        ChatRenderer original = event.renderer();
        event.setCancelled(true);

        listener.onChat(event);

        assertTrue(event.isCancelled());
        assertSame(original, event.renderer(), "a cancelled event keeps its original renderer");
    }

    @Test
    void concurrentChatEventsRenderIndependently() throws Exception {
        int tasks = 80;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    boolean vip = index % 2 == 0;
                    String name = (vip ? "Vip" : "Guest") + index;
                    FakePlayer player = new FakePlayer(name);
                    if (vip) {
                        player.grant("group.vip");
                    }
                    player.at(new Location(FakeWorld.named("world_" + index), 0, 64, 0));
                    Component message = Component.text("msg-" + index);
                    AsyncChatEvent event = event(player.player(), message);
                    listener.onChat(event);
                    return plain(event.renderer().render(player.player(), Component.text(name), message, null));
                }));
            }
            for (int i = 0; i < tasks; i++) {
                String expected = (i % 2 == 0)
                        ? "[VIP] Vip" + i + ": msg-" + i
                        : "Guest" + i + ": msg-" + i;
                assertEquals(expected, futures.get(i).get(15, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static AsyncChatEvent event(Player player, Component message) {
        return new AsyncChatEvent(true, player, Set.of(), ChatRenderer.defaultRenderer(),
                message, message, null);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static boolean hasColor(Component component, TextColor color) {
        return color.equals(component.color())
                || component.children().stream().anyMatch(child -> hasColor(child, color));
    }
}
