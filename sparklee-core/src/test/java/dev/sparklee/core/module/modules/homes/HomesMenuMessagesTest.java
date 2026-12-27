package dev.sparklee.core.module.modules.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks that every menu and controller message exists in English and Polish. */
class HomesMenuMessagesTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.homes.messages");

    @TempDir
    Path dataFolder;

    private Messages bundle(String locale) {
        TextService text = new TextService(dataFolder.resolve(locale), LOGGER, locale);
        text.load();
        return text.bundle(HomesModule.ID);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void everyMenuAndControllerKeyExistsInEnglishAndPolish() {
        Set<String> keys = new LinkedHashSet<>();
        for (HomesMenu.Kind kind : HomesMenu.Kind.values()) {
            keys.add(HomesMenuIcons.nameKey(kind));
            String lore = HomesMenuIcons.loreKey(kind);
            if (lore != null) {
                keys.add(lore);
            }
        }
        keys.addAll(List.of(
                "menu.empty-slot", "menu.new-home-exists",
                "sethome.saved", "sethome.limit", "error",
                "home.not-found", "home.world-missing", "home.teleporting",
                "home.teleported", "home.teleport-failed",
                "player-only", "homes.usage", "homes.empty", "homes.list"));

        for (String locale : new String[] {"en", "pl"}) {
            Messages messages = bundle(locale);
            for (String key : keys) {
                String raw = messages.raw(key);
                assertNotNull(raw, locale + " is missing " + key);
                if (key.equals("menu.filler-name")) {
                    assertEquals(" ", raw, "filler has a blank tooltip title");
                } else {
                    assertFalse(raw.isBlank(), locale + " " + key + " must not be blank");
                    assertFalse(raw.contains("[missing message"), locale + " " + key + " must render");
                }
            }
        }
    }

    @Test
    void englishAndPolishMessagesRenderWithPlainTextPlaceholders() {
        Messages en = bundle("en");
        assertEquals("New home", plain(en.get("menu.new-home-name")));
        assertEquals("Primary home", plain(en.get("menu.primary-dye-name")));
        assertEquals("Home slot", plain(en.get("menu.other-dye-name")));
        assertEquals(" ", plain(en.get("menu.filler-name")));
        assertEquals("home", plain(en.get("menu.primary-bed-name", "home", "home")));
        assertEquals("vault", plain(en.get("menu.bed-name", "home", "vault")));
        assertEquals("Go to page 3 of 3.", plain(en.get("menu.next-page-lore", "page", "3", "pages", "3")));
        assertEquals("Go to page 1 of 2.", plain(en.get("menu.previous-page-lore", "page", "1", "pages", "2")));
        assertEquals("You already have a home named home. Use /sethome [name] to add another, "
                        + "or /sethome home to move it.",
                plain(en.get("menu.new-home-exists", "home", "home")));
        assertEquals("This home slot is empty. Click the banner to save your current position.",
                plain(en.get("menu.empty-slot")));

        Messages pl = bundle("pl");
        assertEquals("Nowy dom", plain(pl.get("menu.new-home-name")));
        assertEquals("Miejsce na dom", plain(pl.get("menu.other-dye-name")));
        assertEquals("To miejsce na dom jest puste. Kliknij sztandar, aby zapisać obecną pozycję.",
                plain(pl.get("menu.empty-slot")));
        assertTrue(plain(pl.get("menu.new-home-exists", "home", "home"))
                .startsWith("Masz już dom o nazwie home."));
        assertEquals("Przejdź do strony 2 z 3.", plain(pl.get("menu.next-page-lore", "page", "2", "pages", "3")));
    }
}
