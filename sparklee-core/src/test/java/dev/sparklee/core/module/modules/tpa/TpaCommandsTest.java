package dev.sparklee.core.module.modules.tpa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.FakeWorld;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TpaCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.tpa.commands");
    private static final long TIMEOUT = 60_000L;

    @TempDir
    Path dataFolder;

    private TpaRequests requests;
    private TpaCommands commands;
    private final Map<String, FakePlayer> byName = new HashMap<>();
    private final Map<UUID, FakePlayer> byId = new HashMap<>();
    private FakePlayer alice;
    private FakePlayer bob;
    private FakePlayer carol;
    private World worldA;
    private World worldB;

    @BeforeEach
    void setUp() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        Messages messages = text.bundle("tpa");
        requests = new TpaRequests();

        worldA = FakeWorld.named("world_a");
        worldB = FakeWorld.named("world_b");
        alice = player("Alice", new Location(worldA, 10.0, 64.0, 20.0, 90.0f, 10.0f));
        bob = player("Bob", new Location(worldB, -5.0, 70.0, 3.0, 180.0f, -5.0f));
        carol = player("Carol", new Location(worldA, 1.0, 80.0, 2.0, 0.0f, 0.0f));

        Function<String, FakePlayer> nameLookup = name -> byName.get(name.toLowerCase());
        Function<UUID, FakePlayer> idLookup = id -> byId.get(id);
        commands = new TpaCommands(requests, messages, new TestScheduler(), LOGGER, TIMEOUT,
                name -> nameLookup.apply(name) == null ? null : nameLookup.apply(name).player(),
                id -> idLookup.apply(id) == null ? null : idLookup.apply(id).player());
    }

    private FakePlayer player(String name, Location location) {
        FakePlayer fake = new FakePlayer(name).grant(TpaCommands.PERMISSION_USE).at(location);
        byName.put(name.toLowerCase(), fake);
        byId.put(fake.id(), fake);
        return fake;
    }

    private void run(FakePlayer sender, String name, String... args) {
        runAs(sender.player(), name, args);
    }

    private void runAs(CommandSender sender, String name, String... args) {
        commands.onCommand(sender, command(name), name, args);
    }

    @Test
    void permissionsAndPlayerOnlyAreChecked() {
        FakePlayer noPerms = new FakePlayer("Guest");
        runAs(noPerms.player(), "tpa", "Alice");
        assertEquals(List.of("You do not have permission to use this command."), noPerms.takeMessages());
        runAs(noPerms.player(), "tpaccept");
        assertEquals(List.of("You do not have permission to use this command."), noPerms.takeMessages());

        FakePlayer.Sender console = new FakePlayer.Sender("Console").grant("*");
        runAs(console.sender(), "tpa", "Alice");
        assertEquals(List.of("Only players can use this command."), console.takeMessages());
        assertEquals(0, requests.size());
    }

    @Test
    void tpaSendsRequestAndAcceptTeleportsRequesterToTarget() {
        run(alice, "tpa", "bob");
        assertEquals(List.of("Teleport request sent to Bob."), alice.takeMessages());
        assertEquals(List.of("Alice wants to teleport to you. Type /tpaccept to accept or /tpdeny to deny."),
                bob.takeMessages());
        assertEquals(1, requests.size());

        run(bob, "tpaccept");
        assertEquals(List.of("Accepted teleport request from Alice."), bob.takeMessages());
        assertEquals(List.of("Bob accepted your teleport request.", "Teleporting to Bob...", "Teleported to Bob."),
                alice.takeMessages());
        assertEquals(1, alice.teleports().size());
        Location target = alice.teleports().get(0);
        assertEquals(worldB, target.getWorld());
        assertEquals(-5.0, target.getX());
        assertEquals(70.0, target.getY());
        assertEquals(3.0, target.getZ());
        assertEquals(0, requests.size());

        run(bob, "tpaccept");
        assertEquals(List.of("You have no pending teleport request."), bob.takeMessages());
    }

    @Test
    void tpahereAcceptTeleportsTargetToRequester() {
        run(alice, "tpahere", "Bob");
        assertEquals(List.of("Asked Bob to teleport to you."), alice.takeMessages());
        assertEquals(List.of("Alice wants you to teleport to them. Type /tpaccept to accept or /tpdeny to deny."),
                bob.takeMessages());

        run(bob, "tpaccept");
        assertEquals(List.of("Accepted teleport request from Alice.", "Teleporting to Alice...", "Teleported to Alice."),
                bob.takeMessages());
        assertEquals(List.of("Bob accepted your teleport request."), alice.takeMessages());
        assertTrue(alice.teleports().isEmpty());
        assertEquals(1, bob.teleports().size());
        Location target = bob.teleports().get(0);
        assertEquals(worldA, target.getWorld());
        assertEquals(10.0, target.getX());
        assertEquals(64.0, target.getY());
        assertEquals(20.0, target.getZ());
        assertEquals(90.0f, target.getYaw());
    }

    @Test
    void targetCanPickRequesterAndDenyTheRest() {
        run(alice, "tpa", "bob");
        run(carol, "tpa", "bob");
        alice.takeMessages();
        carol.takeMessages();
        bob.takeMessages();

        run(bob, "tpaccept", "Alice");
        assertEquals(List.of("Accepted teleport request from Alice."), bob.takeMessages());
        assertEquals(List.of("Bob accepted your teleport request.", "Teleporting to Bob...", "Teleported to Bob."),
                alice.takeMessages());
        assertEquals(List.of(), carol.takeMessages());

        run(bob, "tpdeny", "carol");
        assertEquals(List.of("Denied teleport request from Carol."), bob.takeMessages());
        assertEquals(List.of("Bob denied your teleport request."), carol.takeMessages());
        assertEquals(0, requests.size());
    }

    @Test
    void cancelAndDenyNotifyBothPlayers() {
        run(alice, "tpa", "bob");
        alice.takeMessages();
        bob.takeMessages();

        run(alice, "tpcancel", "bob");
        assertEquals(List.of("Cancelled your teleport request to Bob."), alice.takeMessages());
        assertEquals(List.of("Alice cancelled their teleport request."), bob.takeMessages());
        assertEquals(0, requests.size());

        run(alice, "tpcancel");
        assertEquals(List.of("You have no outgoing teleport request."), alice.takeMessages());
        run(bob, "tpdeny");
        assertEquals(List.of("You have no pending teleport request."), bob.takeMessages());

        run(alice, "tpahere", "bob");
        alice.takeMessages();
        bob.takeMessages();
        run(bob, "tpdeny");
        assertEquals(List.of("Denied teleport request from Alice."), bob.takeMessages());
        assertEquals(List.of("Bob denied your teleport request."), alice.takeMessages());
        assertEquals(0, requests.size());
    }

    @Test
    void invalidArgumentsAndOfflineTargetsAreHandled() {
        run(alice, "tpa");
        assertEquals(List.of("Usage: /tpa <player>"), alice.takeMessages());
        run(alice, "tpa", "bob", "extra");
        assertEquals(List.of("Usage: /tpa <player>"), alice.takeMessages());
        run(alice, "tpa", "ghost");
        assertEquals(List.of("Player ghost is not online."), alice.takeMessages());
        run(alice, "tpa", "ALICE");
        assertEquals(List.of("You cannot send a teleport request to yourself."), alice.takeMessages());
        run(alice, "tpahere");
        assertEquals(List.of("Usage: /tpahere <player>"), alice.takeMessages());
        run(alice, "tpaccept", "a", "b");
        assertEquals(List.of("Usage: /tpaccept [player]"), alice.takeMessages());
        run(alice, "tpaccept", "ghost");
        assertEquals(List.of("Player ghost is not online."), alice.takeMessages());
        run(alice, "tpdeny", "a", "b");
        assertEquals(List.of("Usage: /tpdeny [player]"), alice.takeMessages());
        run(alice, "tpdeny", "ghost");
        assertEquals(List.of("Player ghost is not online."), alice.takeMessages());
        run(alice, "tpcancel", "a", "b");
        assertEquals(List.of("Usage: /tpcancel [player]"), alice.takeMessages());
        run(alice, "tpcancel", "ghost");
        assertEquals(List.of("Player ghost is not online."), alice.takeMessages());
        assertEquals(0, requests.size());
    }

    @Test
    void teleportFailuresAreReportedAndRequesterOfflineIsHandled() {
        alice.teleportResult(CompletableFuture.completedFuture(false));
        run(alice, "tpa", "bob");
        alice.takeMessages();
        bob.takeMessages();
        run(bob, "tpaccept");
        assertEquals(List.of("Accepted teleport request from Alice."), bob.takeMessages());
        assertEquals(List.of("Bob accepted your teleport request.", "Teleporting to Bob...", "Could not teleport to Bob."),
                alice.takeMessages());

        alice.teleportResult(CompletableFuture.failedFuture(new IllegalStateException("teleport boom")));
        run(alice, "tpa", "bob");
        alice.takeMessages();
        bob.takeMessages();
        run(bob, "tpaccept");
        assertEquals(List.of("Bob accepted your teleport request.", "Teleporting to Bob...", "Could not teleport to Bob."),
                alice.takeMessages());

        // Requester disappeared between sending the request and being accepted.
        run(alice, "tpa", "bob");
        alice.takeMessages();
        bob.takeMessages();
        byId.remove(alice.id());
        run(bob, "tpaccept");
        assertEquals(List.of("Alice is no longer online."), bob.takeMessages());
        assertEquals(0, requests.size());
    }

    @Test
    void tpcancelWithoutTargetCancelsThePendingRequest() {
        run(alice, "tpahere", "bob");
        alice.takeMessages();
        bob.takeMessages();

        run(alice, "tpcancel");
        assertEquals(List.of("Cancelled your teleport request to Bob."), alice.takeMessages());
        assertEquals(List.of("Alice cancelled their teleport request."), bob.takeMessages());
        assertEquals(0, requests.size());
    }

    private static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String commandLabel, String[] args) {
                return false;
            }
        };
    }
}
