package dev.sparklee.core.module.modules.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.FakeWorld;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpawnCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.spawn.commands");

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private SpawnStore store;
    private SpawnCommands commands;
    private World world;
    private World worldNether;
    private FakePlayer player;

    @BeforeEach
    void setUp() throws Exception {
        TestScheduler inline = new TestScheduler(Runnable::run);
        database = new DatabaseService(dataFolder.resolve("data"), LOGGER, DatabaseConfig.defaults(), inline);
        database.start();
        store = new SpawnStore(database);
        store.ready().get(5, TimeUnit.SECONDS);

        TextService text = new TextService(dataFolder.resolve("data"), LOGGER, "en");
        text.load();
        Messages messages = text.bundle("spawn");

        world = FakeWorld.named("world");
        worldNether = FakeWorld.named("world_nether");
        player = new FakePlayer("Alex")
                .grant(SpawnCommands.PERMISSION_USE, SpawnCommands.PERMISSION_ADMIN)
                .at(new Location(world, 10.0, 64.0, -5.0, 90.0f, 15.0f));
        commands = new SpawnCommands(store, messages, inline, LOGGER,
                name -> switch (name) {
                    case "world" -> world;
                    case "world_nether" -> worldNether;
                    default -> null;
                });
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private void run(String name, String... args) {
        runAs(player.player(), name, args);
    }

    private void runAs(CommandSender sender, String name, String... args) {
        commands.onCommand(sender, command(name), name, args);
    }

    @Test
    void permissionsAndPlayerOnlyAreCheckedBeforeDoingWork() throws Exception {
        FakePlayer noPerms = new FakePlayer("Guest");
        runAs(noPerms.player(), "spawn");
        assertEquals(List.of("You do not have permission to use this command."), noPerms.takeMessages());
        runAs(noPerms.player(), "setspawn");
        assertEquals(List.of("You do not have permission to use this command."), noPerms.takeMessages());

        FakePlayer userOnly = new FakePlayer("User").grant(SpawnCommands.PERMISSION_USE)
                .at(new Location(world, 0, 70, 0));
        runAs(userOnly.player(), "setspawn");
        assertEquals(List.of("You do not have permission to use this command."), userOnly.takeMessages());
        assertEquals(List.of(), store.get().get(5, TimeUnit.SECONDS).map(List::of).orElse(List.of()));

        FakePlayer.Sender consoleNoPerms = new FakePlayer.Sender("Console");
        runAs(consoleNoPerms.sender(), "spawn");
        assertEquals(List.of("You do not have permission to use this command."), consoleNoPerms.takeMessages());
        FakePlayer.Sender console = new FakePlayer.Sender("Console").grant("*");
        runAs(console.sender(), "spawn");
        assertEquals(List.of("Only players can use this command."), console.takeMessages());
        runAs(console.sender(), "setspawn");
        assertEquals(List.of("Only players can use this command."), console.takeMessages());
        assertTrue(store.get().get(5, TimeUnit.SECONDS).isEmpty(), "console never saved a spawn");
    }

    @Test
    void setSpawnValidatesUsageAndStoresAndOverwritesLocation() throws Exception {
        run("setspawn", "extra");
        assertEquals(List.of("Usage: /setspawn"), player.takeMessages());

        run("setspawn");
        assertEquals(List.of("Spawn set at your current location."), player.takeMessages());
        SpawnPoint saved = store.get().get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals("world", saved.world());
        assertEquals(10.0, saved.x());
        assertEquals(64.0, saved.y());
        assertEquals(-5.0, saved.z());
        assertEquals(90.0f, saved.yaw());
        assertEquals(15.0f, saved.pitch());

        player.at(new Location(worldNether, 1.0, 70.0, 2.0, 180.0f, -10.0f));
        run("setspawn");
        assertEquals(List.of("Spawn set at your current location."), player.takeMessages());
        SpawnPoint moved = store.get().get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals("world_nether", moved.world());
        assertEquals(1.0, moved.x());
        assertEquals(2.0, moved.z());
        assertEquals(180.0f, moved.yaw());
        assertEquals(-10.0f, moved.pitch());
    }

    @Test
    void spawnTeleportsAndReportsMissingSpawnWorldsAndFailures() throws Exception {
        run("spawn");
        assertEquals(List.of("No spawn has been set yet. An admin can set one with /setspawn."), player.takeMessages());
        run("spawn", "extra");
        assertEquals(List.of("Usage: /spawn"), player.takeMessages());

        run("setspawn");
        player.takeMessages();
        run("spawn");
        assertEquals(List.of("Teleporting to spawn...", "Welcome to spawn."), player.takeMessages());
        assertEquals(1, player.teleports().size());
        Location target = player.teleports().get(0);
        assertEquals(world, target.getWorld());
        assertEquals(10.0, target.getX());
        assertEquals(64.0, target.getY());
        assertEquals(-5.0, target.getZ());
        assertEquals(90.0f, target.getYaw());
        assertEquals(15.0f, target.getPitch());

        store.save(new SpawnPoint("world_missing", 1, 2, 3, 0, 0)).get(5, TimeUnit.SECONDS);
        player.teleports().clear();
        run("spawn");
        assertEquals(List.of("Spawn is in world world_missing, which is not loaded."), player.takeMessages());
        assertTrue(player.teleports().isEmpty());

        run("setspawn");
        player.takeMessages();
        player.teleports().clear();
        player.teleportResult(CompletableFuture.completedFuture(false));
        run("spawn");
        assertEquals(List.of("Teleporting to spawn...", "Could not teleport to spawn."), player.takeMessages());

        player.teleportResult(CompletableFuture.failedFuture(new IllegalStateException("teleport boom")));
        run("spawn");
        assertEquals(List.of("Teleporting to spawn...", "Could not teleport to spawn."), player.takeMessages());
    }

    @Test
    void databaseFailuresShowTheGenericErrorMessage() throws Exception {
        run("setspawn");
        player.takeMessages();
        database.close();

        run("spawn");
        assertEquals(List.of("Something went wrong while loading the spawn point. Please try again in a moment."),
                player.takeMessages());
        run("setspawn");
        assertEquals(List.of("Something went wrong while loading the spawn point. Please try again in a moment."),
                player.takeMessages());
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
