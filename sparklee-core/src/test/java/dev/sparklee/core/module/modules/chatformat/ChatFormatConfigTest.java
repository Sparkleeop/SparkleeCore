package dev.sparklee.core.module.modules.chatformat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.testsupport.FakePlayer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChatFormatConfigTest {

    private static final String VIP_FORMAT = "&6[VIP] <player>: <message>";
    private static final String STAFF_FORMAT = "&4[Staff] <player>: <message>";

    @TempDir
    Path dir;

    @Test
    void appendsDefaultOnceAndKeepsTheToggle() throws Exception {
        Path file = dir.resolve("features/chatformat.yml");
        Files.createDirectories(file.getParent());
        String template = "# SparkleeCore feature toggle.\n# Set enabled to false to turn this feature off.\nenabled: true\n";
        Files.writeString(file, template, StandardCharsets.UTF_8);

        ChatFormatConfig config = ChatFormatConfig.loadOrCreate(file);
        assertEquals(ChatFormatConfig.DEFAULT_FORMAT, config.format());
        assertEquals(List.of(), config.permissionFormats());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(template), "the core's toggle comment and enabled line stay first");
        assertTrue(after.contains("format: \"&7<player>&8: &f<message>\""));
        assertTrue(after.contains("# permission-formats:"), "the commented example documents the list");
        assertEquals(1, activeKeyLines(after, "format"));
        assertEquals(0, activeKeyLines(after, "permission-formats"));

        assertEquals(config, ChatFormatConfig.loadOrCreate(file));
        assertEquals(after, Files.readString(file, StandardCharsets.UTF_8), "a second load adds nothing");
    }

    @Test
    void createsFileWithDefaultsWhenMissing() throws Exception {
        Path file = dir.resolve("chatformat.yml");

        ChatFormatConfig config = ChatFormatConfig.loadOrCreate(file);

        assertEquals(ChatFormatConfig.DEFAULT_FORMAT, config.format());
        assertEquals(List.of(), config.permissionFormats());
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.contains("<message>"));
        assertTrue(text.contains("MiniMessage"));
        assertTrue(text.contains("&#RRGGBB"));
        assertTrue(text.contains("permission-formats"));
    }

    @Test
    void readsCustomFormatAndPermissionFormatsWithoutRewritingTheFile() throws Exception {
        Path file = dir.resolve("chatformat.yml");
        String custom = "enabled: true\n"
                + "# my notes\n"
                + "format: \"&e<player>&7: &f%message%\"\n"
                + "permission-formats:\n"
                + "  - permission: \"group.vip\"\n"
                + "    format: \"&#12AB34[VIP] &f<player>&7: <message>\"\n"
                + "  - permission: \"group.admin\"\n"
                + "    format: \"<red>[Admin] <player>: <message>\"\n";
        Files.writeString(file, custom, StandardCharsets.UTF_8);

        ChatFormatConfig config = ChatFormatConfig.loadOrCreate(file);

        assertEquals("&e<player>&7: &f%message%", config.format());
        assertEquals(List.of(
                new ChatFormatConfig.PermissionFormat("group.vip", "&#12AB34[VIP] &f<player>&7: <message>"),
                new ChatFormatConfig.PermissionFormat("group.admin", "<red>[Admin] <player>: <message>")),
                config.permissionFormats());
        assertEquals(custom, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void appendsDefaultFormatWhenOnlyPermissionFormatsArePresent() throws Exception {
        Path file = dir.resolve("chatformat.yml");
        String existing = "enabled: true\npermission-formats:\n"
                + "  - permission: \"group.vip\"\n"
                + "    format: \"&6[VIP] <message>\"\n";
        Files.writeString(file, existing, StandardCharsets.UTF_8);

        ChatFormatConfig config = ChatFormatConfig.loadOrCreate(file);

        assertEquals(ChatFormatConfig.DEFAULT_FORMAT, config.format());
        assertEquals(List.of(new ChatFormatConfig.PermissionFormat("group.vip", "&6[VIP] <message>")),
                config.permissionFormats());
        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(after.startsWith(existing), "the owner's entries are kept");
        assertEquals(1, activeKeyLines(after, "format"), "the default format is appended at top level");
        assertTrue(after.contains("format: \"&7<player>&8: &f<message>\""));
    }

    @Test
    void blankPermissionFormatsKeyIsTreatedAsEmpty() throws Exception {
        Path file = dir.resolve("chatformat.yml");
        Files.writeString(file, "format: \"<message>\"\npermission-formats:\n", StandardCharsets.UTF_8);

        ChatFormatConfig config = ChatFormatConfig.loadOrCreate(file);

        assertEquals("<message>", config.format());
        assertEquals(List.of(), config.permissionFormats());
    }

    @Test
    void rejectsInvalidDefaultFormats() throws Exception {
        Path file = dir.resolve("chatformat.yml");
        for (String bad : new String[] {
            "enabled: true\nformat: \"\"\n",
            "enabled: true\nformat: \"   \"\n",
            "enabled: true\nformat: \"no placeholder here\"\n",
            "enabled: true\nformat: 42\n",
            "enabled: true\nformat: true\n",
            "enabled: true\nformat:\n"
        }) {
            Files.writeString(file, bad, StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> ChatFormatConfig.loadOrCreate(file), bad);
            assertTrue(ex.getMessage().contains("format"), ex.getMessage());
        }
    }

    @Test
    void rejectsBrokenYaml() throws Exception {
        Path file = dir.resolve("chatformat.yml");
        Files.writeString(file, "enabled: [broken\n", StandardCharsets.UTF_8);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ChatFormatConfig.loadOrCreate(file));
        assertTrue(ex.getMessage().contains("not valid YAML"), ex.getMessage());
    }

    @Test
    void rejectsMalformedPermissionFormats() throws Exception {
        Path file = dir.resolve("chatformat.yml");
        String base = "format: \"<message>\"\n";
        String[][] cases = {
            {"permission-formats: \"not-a-list\"\n", "permission-formats must be a list"},
            {"permission-formats:\n  - just-a-string\n", "entry 1 must have 'permission' and 'format'"},
            {"permission-formats:\n  - format: \"<message>\"\n", "entry 1 needs a permission node"},
            {"permission-formats:\n  - permission: \"   \"\n    format: \"<message>\"\n",
                    "entry 1 permission must be a non-blank permission node"},
            {"permission-formats:\n  - permission: 42\n    format: \"<message>\"\n",
                    "entry 1 needs a permission node"},
            {"permission-formats:\n  - permission: \"group.vip\"\n", "entry 1 format must be a text value"},
            {"permission-formats:\n  - permission: \"group.vip\"\n    format: \"\"\n",
                    "entry 1 format must not be blank"},
            {"permission-formats:\n  - permission: \"group.vip\"\n    format: \"no placeholder\"\n",
                    "entry 1 format must include <message>"},
            {"permission-formats:\n  - permission: \"group.vip\"\n    format: 42\n",
                    "entry 1 format must be a text value"},
            {"permission-formats:\n  - permission: \"group.vip\"\n    format: \"<message>\"\n"
                    + "  - permission: \"group.staff\"\n    format: \"oops\"\n",
                    "entry 2 format must include <message>"},
        };
        for (String[] bad : cases) {
            Files.writeString(file, base + bad[0], StandardCharsets.UTF_8);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> ChatFormatConfig.loadOrCreate(file), bad[0]);
            assertTrue(ex.getMessage().contains(bad[1]), ex.getMessage());
            assertTrue(ex.getMessage().contains("features/chatformat.yml"), ex.getMessage());
        }
    }

    @Test
    void firstMatchingPermissionFormatWins() {
        ChatFormatConfig config = new ChatFormatConfig(ChatFormatConfig.DEFAULT_FORMAT, List.of(
                new ChatFormatConfig.PermissionFormat("group.vip", VIP_FORMAT),
                new ChatFormatConfig.PermissionFormat("group.staff", STAFF_FORMAT)));

        FakePlayer guest = new FakePlayer("Guest");
        assertEquals(ChatFormatConfig.DEFAULT_FORMAT, config.selectFormat(guest.player()));

        FakePlayer vip = new FakePlayer("Vip").grant("group.vip");
        assertEquals(VIP_FORMAT, config.selectFormat(vip.player()));

        FakePlayer staff = new FakePlayer("Staff").grant("group.staff");
        assertEquals(STAFF_FORMAT, config.selectFormat(staff.player()));

        FakePlayer both = new FakePlayer("Both").grant("group.staff", "group.vip");
        assertEquals(VIP_FORMAT, config.selectFormat(both.player()), "list order wins, not grant order");

        FakePlayer op = new FakePlayer("Op").grant("*");
        assertEquals(VIP_FORMAT, config.selectFormat(op.player()));

        FakePlayer unrelated = new FakePlayer("Other").grant("group.other");
        assertEquals(ChatFormatConfig.DEFAULT_FORMAT, config.selectFormat(unrelated.player()));
        assertFalse(unrelated.hasPermission("group.vip"));
    }

    private static int activeKeyLines(String text, String key) {
        int count = 0;
        for (String line : text.split("\\R")) {
            if (line.startsWith(key + ":")) {
                count++;
            }
        }
        return count;
    }
}
