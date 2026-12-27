package dev.sparklee.core.module.modules.rtp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.module.modules.rtp.RtpMenuModel.Type;
import dev.sparklee.core.module.modules.rtp.RtpTestSupport.Harness;
import dev.sparklee.core.testsupport.FakePlayer;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.command.Command;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Command routing for /rtp (alias /wild), /rtp reload and /adminrtp. */
class RtpCommandsTest {

    @TempDir
    Path dir;

    private Harness harness;

    private static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(org.bukkit.command.CommandSender sender, String label, String[] args) {
                return false;
            }

            @Override
            public String toString() {
                return "FakeCommand(" + name + ")";
            }
        };
    }

    private RtpCommands commands(RtpCommands.Reloader reloader) {
        return new RtpCommands(harness.stateRef::get, harness.controller, harness.scheduler, reloader);
    }

    private RtpCommands commands() {
        return commands(sender -> true);
    }

    @Test
    void rtpWithoutArgumentsOpensMenuForPlayers() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        FakePlayer player = harness.user("Alex");

        assertTrue(commands().onCommand(player.player(), command("rtp"), "rtp", new String[0]));

        assertEquals(1, harness.view.openings.size());
        RtpTestSupport.FakeMenuView.MenuOpen open = harness.view.last();
        assertEquals(player.player(), open.player());
        assertEquals(Type.MAIN, open.model().type());
        assertTrue(player.takeMessages().isEmpty());
        assertTrue(player.teleports().isEmpty());
    }

    @Test
    void wildAliasUsesTheSameHandlerName() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        FakePlayer player = harness.user("Alex");
        RtpCommands commands = commands();

        // Bukkit passes the declaring command name ("rtp") with the alias as label.
        assertTrue(commands.onCommand(player.player(), command("rtp"), "wild", new String[0]));
        assertEquals(1, harness.view.openings.size());
        assertTrue(commands.onCommand(player.player(), command("rtp"), "wild", new String[] {"overworld"}));
        assertEquals(1, player.teleports().size());
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());

        // A command object named with the alias itself is not routed.
        assertFalse(commands.onCommand(player.player(), command("wild"), "wild", new String[0]));
        assertEquals(1, harness.view.openings.size());
    }

    @Test
    void rtpWithDestinationTeleportsDirectlyAndUnknownIsExplained() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 0
                """, null);
        FakePlayer player = harness.user("Alex");
        RtpCommands commands = commands();

        assertTrue(commands.onCommand(player.player(), command("rtp"), "rtp", new String[] {"overworld"}));
        assertEquals(0, harness.view.openings.size(), "direct teleport does not open the menu");
        assertEquals(1, player.teleports().size());
        assertEquals("world", player.teleports().get(0).getWorld().getName());
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());

        // Destination ids are matched case-insensitively by the controller.
        assertTrue(commands.onCommand(player.player(), command("rtp"), "rtp", new String[] {"NETHER"}));
        assertEquals(2, player.teleports().size());
        assertEquals("world_nether", player.teleports().get(1).getWorld().getName());
        assertEquals(List.of("Teleported to Nether."), player.takeMessages());

        assertTrue(commands.onCommand(player.player(), command("rtp"), "rtp", new String[] {"nope"}));
        assertEquals(List.of("Unknown destination nope. Use /rtp to see all destinations."),
                player.takeMessages());
        assertEquals(2, player.teleports().size());
        assertTrue(commands.onCommand(player.player(), command("rtp"), "rtp",
                new String[] {"overworld", "ignored"}));
        assertEquals(3, player.teleports().size(), "extra arguments are ignored");
    }

    @Test
    void consoleCannotOpenMenusOrTeleport() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        RtpCommands commands = commands();
        FakePlayer.Sender console = new FakePlayer.Sender("CONSOLE").grant("*");

        assertTrue(commands.onCommand(console.sender(), command("rtp"), "rtp", new String[0]));
        assertEquals(List.of("Only players can use this command."), console.takeMessages());
        assertEquals(0, harness.view.openings.size());

        assertTrue(commands.onCommand(console.sender(), command("rtp"), "rtp", new String[] {"overworld"}));
        assertEquals(List.of("Only players can use this command."), console.takeMessages());
        assertTrue(harness.access.chunkRequests.isEmpty());

        FakePlayer.Sender bare = new FakePlayer.Sender("CONSOLE");
        assertTrue(commands.onCommand(bare.sender(), command("rtp"), "wild", new String[0]));
        assertEquals(List.of("Only players can use this command."), bare.takeMessages());

        // /adminrtp checks permission first, then player-only.
        assertTrue(commands.onCommand(bare.sender(), command("adminrtp"), "adminrtp", new String[0]));
        assertEquals(List.of("You don't have permission to do that."), bare.takeMessages());
        FakePlayer.Sender adminConsole = new FakePlayer.Sender("CONSOLE").grant(RtpController.PERM_ADMIN);
        assertTrue(commands.onCommand(adminConsole.sender(), command("adminrtp"), "adminrtp", new String[0]));
        assertEquals(List.of("Only players can use this command."), adminConsole.takeMessages());
        assertEquals(0, harness.view.openings.size());
    }

    @Test
    void adminRtpRequiresPermissionAndOpensAdminListForAdmins() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        RtpCommands commands = commands();

        FakePlayer guest = harness.user("Guest");
        assertTrue(commands.onCommand(guest.player(), command("adminrtp"), "adminrtp", new String[0]));
        assertEquals(List.of("You don't have permission to do that."), guest.takeMessages());
        assertEquals(0, harness.view.openings.size());

        FakePlayer user = harness.user("Alex");
        assertTrue(commands.onCommand(user.player(), command("adminrtp"), "adminrtp", new String[0]));
        assertEquals(List.of("You don't have permission to do that."), user.takeMessages());
        assertEquals(0, harness.view.openings.size());

        FakePlayer admin = harness.admin("Op");
        assertTrue(commands.onCommand(admin.player(), command("adminrtp"), "adminrtp", new String[0]));
        assertEquals(1, harness.view.openings.size());
        RtpTestSupport.FakeMenuView.MenuOpen open = harness.view.last();
        assertEquals(admin.player(), open.player());
        assertEquals(Type.ADMIN_LIST, open.model().type());
        assertEquals("overworld", open.model().entryAt(11).destinationId());
        assertTrue(admin.takeMessages().isEmpty());
    }

    @Test
    void reloadIsAdminOnlyAndReportsWhetherItWorked() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);

        AtomicInteger calls = new AtomicInteger();
        boolean[] outcome = {true};
        RtpCommands commands = commands(sender -> {
            calls.incrementAndGet();
            return outcome[0];
        });

        FakePlayer user = harness.user("Alex");
        assertTrue(commands.onCommand(user.player(), command("rtp"), "rtp", new String[] {"reload"}));
        assertEquals(List.of("You don't have permission to do that."), user.takeMessages());
        assertEquals(0, calls.get());
        assertEquals(0, harness.view.openings.size());

        assertTrue(commands.onCommand(user.player(), command("rtp"), "wild", new String[] {"RELOAD"}));
        assertEquals(List.of("You don't have permission to do that."), user.takeMessages());
        assertEquals(0, calls.get());

        FakePlayer.Sender bareConsole = new FakePlayer.Sender("CONSOLE");
        assertTrue(commands.onCommand(bareConsole.sender(), command("rtp"), "rtp", new String[] {"reload"}));
        assertEquals(List.of("You don't have permission to do that."), bareConsole.takeMessages());
        assertEquals(0, calls.get());

        // Console and admin players reach the reloader and keep true as the command result.
        FakePlayer.Sender adminConsole = new FakePlayer.Sender("CONSOLE").grant(RtpController.PERM_ADMIN);
        assertTrue(commands.onCommand(adminConsole.sender(), command("rtp"), "rtp", new String[] {"reload"}));
        assertEquals(1, calls.get());

        FakePlayer adminPlayer = harness.admin("Op");
        assertTrue(commands.onCommand(adminPlayer.player(), command("rtp"), "wild", new String[] {"reload"}));
        assertEquals(2, calls.get());
        assertTrue(adminPlayer.teleports().isEmpty());
        assertEquals(0, harness.view.openings.size(), "reload never opens the menu");

        // A failed reload still returns true: the message comes from the module, not the command.
        outcome[0] = false;
        assertTrue(commands.onCommand(adminConsole.sender(), command("rtp"), "rtp", new String[] {"reload"}));
        assertEquals(3, calls.get());
    }

    @Test
    void reloadUsesTheCurrentStateMessages() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        RtpCommands commands = commands(sender -> {
            harness.state().messages().send(sender, "reload.success", "destinations", "3");
            return true;
        });
        FakePlayer admin = harness.admin("Op");
        assertTrue(commands.onCommand(admin.player(), command("rtp"), "rtp", new String[] {"reload"}));
        assertEquals(List.of("RTP reloaded: 3 destinations."), admin.takeMessages());
    }

    @Test
    void tabCompletionListsDestinationsAndReloadOnlyForAdmins() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                  nether:
                    display-name: "Nether"
                    world: world_nether
                    enabled: true
                    slot: 13
                  end:
                    display-name: "End"
                    world: world_the_end
                    enabled: true
                    slot: 15
                  spawn:
                    display-name: "Spawn"
                    world: world
                    enabled: true
                    slot: 16
                """, null);
        RtpCommands commands = commands();
        FakePlayer user = harness.user("Alex");
        FakePlayer admin = harness.admin("Op");
        FakePlayer.Sender console = new FakePlayer.Sender("CONSOLE");
        FakePlayer.Sender adminConsole = new FakePlayer.Sender("CONSOLE").grant(RtpController.PERM_ADMIN);

        // All destinations, alphabetical, no reload for regular players.
        assertEquals(List.of("end", "nether", "overworld", "spawn"),
                commands.onTabComplete(user.player(), command("rtp"), "rtp", new String[] {""}));
        // Admins see reload in the sorted list.
        assertEquals(List.of("end", "nether", "overworld", "reload", "spawn"),
                commands.onTabComplete(admin.player(), command("rtp"), "rtp", new String[] {""}));
        assertEquals(List.of("end", "nether", "overworld", "spawn"),
                commands.onTabComplete(console.sender(), command("rtp"), "rtp", new String[] {""}));
        assertEquals(List.of("end", "nether", "overworld", "reload", "spawn"),
                commands.onTabComplete(adminConsole.sender(), command("rtp"), "rtp", new String[] {""}));

        // Prefix filtering is case-insensitive and matches ids only.
        assertEquals(List.of("nether"),
                commands.onTabComplete(user.player(), command("rtp"), "rtp", new String[] {"n"}));
        assertEquals(List.of("nether"),
                commands.onTabComplete(user.player(), command("rtp"), "rtp", new String[] {"N"}));
        assertEquals(List.of("nether"),
                commands.onTabComplete(user.player(), command("rtp"), "wild", new String[] {"ne"}));
        assertEquals(List.of("overworld"),
                commands.onTabComplete(admin.player(), command("rtp"), "rtp", new String[] {"o"}));
        assertEquals(List.of("nether"),
                commands.onTabComplete(admin.player(), command("rtp"), "rtp", new String[] {"n"}),
                "prefix n matches only nether");
        assertEquals(List.of("reload"),
                commands.onTabComplete(admin.player(), command("rtp"), "rtp", new String[] {"re"}));
        assertEquals(List.of(), commands.onTabComplete(user.player(), command("rtp"), "rtp", new String[] {"re"}));
        assertEquals(List.of("spawn"),
                commands.onTabComplete(user.player(), command("rtp"), "rtp", new String[] {"sp"}));
        assertEquals(List.of(), commands.onTabComplete(user.player(), command("rtp"), "rtp", new String[] {"zzz"}));

        // Only a single argument is completed, and never for /adminrtp or unknown commands.
        assertEquals(List.of(), commands.onTabComplete(user.player(), command("rtp"), "rtp",
                new String[] {"overworld", "extra"}));
        assertEquals(List.of(), commands.onTabComplete(admin.player(), command("adminrtp"), "adminrtp",
                new String[] {""}));
        assertEquals(List.of(), commands.onTabComplete(user.player(), command("wild"), "wild",
                new String[] {""}));
    }
}
