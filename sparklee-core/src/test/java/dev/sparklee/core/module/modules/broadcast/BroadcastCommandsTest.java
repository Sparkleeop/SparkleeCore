package dev.sparklee.core.module.modules.broadcast;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BroadcastCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.broadcast.commands");

    @TempDir
    Path dataFolder;

    private final List<FakePlayer> online = new ArrayList<>();
    private BroadcastCommands commands;
    private FakePlayer admin;
    private FakePlayer alice;
    private FakePlayer bob;

    @BeforeEach
    void setUp() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        Messages messages = text.bundle("broadcast");
        alice = new FakePlayer("Alice");
        bob = new FakePlayer("Bob");
        online.add(alice);
        online.add(bob);
        admin = new FakePlayer("Admin").grant(BroadcastCommands.PERMISSION);
        commands = new BroadcastCommands(
                new BroadcastConfig(BroadcastConfig.DEFAULT_FORMAT),
                messages, new TestScheduler(), LOGGER,
                () -> online.stream().map(FakePlayer::player).toList());
    }

    @Test
    void permissionIsCheckedBeforeSending() {
        FakePlayer guest = new FakePlayer("Guest");
        commands.onCommand(guest.player(), command(), "broadcast", new String[] {"Hello"});
        assertEquals(List.of("You do not have permission to broadcast."), guest.takeMessages());
        assertEquals(List.of(), alice.takeMessages());
        assertEquals(List.of(), bob.takeMessages());
    }

    @Test
    void sendsFormattedBroadcastToEveryoneAndConfirmsCount() {
        commands.onCommand(admin.player(), command(), "broadcast", new String[] {"Hello", "world"});

        assertEquals(List.of("[Broadcast] Hello world"), alice.takeMessages());
        assertEquals(List.of("[Broadcast] Hello world"), bob.takeMessages());
        assertEquals(List.of("Broadcast sent to 2 player(s)."), admin.takeMessages());
    }

    @Test
    void messageContentIsPlainTextNeverFormatting() {
        commands.onCommand(admin.player(), command(), "broadcast", new String[] {"Hi", "<red>there"});

        assertEquals(List.of("[Broadcast] Hi <red>there"), alice.takeMessages());
        assertEquals(List.of("[Broadcast] Hi <red>there"), bob.takeMessages());
        admin.takeMessages();
    }

    @Test
    void usageIsShownForMissingOrBlankMessage() {
        commands.onCommand(admin.player(), command(), "broadcast", new String[0]);
        assertEquals(List.of("Usage: /broadcast <message>"), admin.takeMessages());
        commands.onCommand(admin.player(), command(), "broadcast", new String[] {"   "});
        assertEquals(List.of("Usage: /broadcast <message>"), admin.takeMessages());
        assertEquals(List.of(), alice.takeMessages());
        assertEquals(List.of(), bob.takeMessages());
    }

    @Test
    void consoleCanBroadcastAndCustomFormatUsesSenderAndMessagePlaceholders() {
        TextService text = new TextService(dataFolder.resolve("custom"), LOGGER, "en");
        text.load();
        Messages messages = text.bundle("broadcast");
        BroadcastCommands custom = new BroadcastCommands(
                new BroadcastConfig("&e<player>&7: &f%message%"),
                messages, new TestScheduler(), LOGGER,
                () -> online.stream().map(FakePlayer::player).toList());

        FakePlayer.Sender console = new FakePlayer.Sender("Console").grant(BroadcastCommands.PERMISSION);
        custom.onCommand(console.sender(), command(), "broadcast", new String[] {"Server", "restart", "soon"});

        assertEquals(List.of("Console: Server restart soon"), alice.takeMessages());
        assertEquals(List.of("Console: Server restart soon"), bob.takeMessages());
        assertEquals(List.of("Broadcast sent to 2 player(s)."), console.takeMessages());
    }

    private static Command command() {
        return new Command("broadcast") {
            @Override
            public boolean execute(CommandSender sender, String commandLabel, String[] args) {
                return false;
            }
        };
    }
}
