package dev.sparklee.core.module.modules.warps;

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

class WarpsCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.warps.commands");

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private WarpStore store;
    private WarpsCommands commands;
    private World world;
    private FakePlayer player;

    @BeforeEach
    void setUp() throws Exception {
        TestScheduler inline = new TestScheduler(Runnable::run);
        database = new DatabaseService(dataFolder.resolve("data"), LOGGER, DatabaseConfig.defaults(), inline);
        database.start();
        store = new WarpStore(database);
        store.ready().get(5, TimeUnit.SECONDS);

        TextService text = new TextService(dataFolder.resolve("data"), LOGGER, "en");
        text.load();
        Messages messages = text.bundle("warps");

        world = FakeWorld.named("world");
        player = new FakePlayer("Alex")
                .grant(WarpsCommands.PERMISSION_USE, WarpsCommands.PERMISSION_ADMIN)
                .at(new Location(world, 10.0, 64.0, -5.0, 90.0f, 15.0f));
        commands = new WarpsCommands(store, messages, inline, LOGGER,
                name -> name.equals("world") ? world : null);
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
    void permissionsAreCheckedBeforeDoingWork() throws Exception {
        FakePlayer noPerms = new FakePlayer("Guest");
        runAs(noPerms.player(), "warp", "spawn");
        assertEquals(List.of("You do not have permission to use this command."), noPerms.takeMessages());
        runAs(noPerms.player(), "warps");
        assertEquals(List.of("You do not have permission to use this command."), noPerms.takeMessages());
        runAs(noPerms.player(), "setwarp", "spawn");
        assertEquals(List.of("You do not have permission to use this command."), noPerms.takeMessages());
        runAs(noPerms.player(), "delwarp", "spawn");
        assertEquals(List.of("You do not have permission to use this command."), noPerms.takeMessages());

        FakePlayer userOnly = new FakePlayer("User").grant(WarpsCommands.PERMISSION_USE)
                .at(new Location(world, 0, 70, 0));
        runAs(userOnly.player(), "setwarp", "spawn");
        assertEquals(List.of("You do not have permission to use this command."), userOnly.takeMessages());
        runAs(userOnly.player(), "delwarp", "spawn");
        assertEquals(List.of("You do not have permission to use this command."), userOnly.takeMessages());

        FakePlayer.Sender console = new FakePlayer.Sender("Console").grant("*");
        runAs(console.sender(), "warps");
        assertEquals(List.of("Only players can use this command."), console.takeMessages());
        assertEquals(List.of(), store.list().get(5, TimeUnit.SECONDS));
    }

    @Test
    void setListOverwriteDeleteAndValidation() throws Exception {
        run("setwarp", "Spawn");
        assertEquals(List.of("Warp spawn set."), player.takeMessages());
        run("setwarp", "Market");
        assertEquals(List.of("Warp market set."), player.takeMessages());

        run("warps");
        assertEquals(List.of("Warps (2): market, spawn"), player.takeMessages());
        run("warps", "extra");
        assertEquals(List.of("Usage: /warps"), player.takeMessages());

        Warp spawn = store.find("spawn").get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals("world", spawn.world());
        assertEquals(10.0, spawn.x());
        assertEquals(64.0, spawn.y());
        assertEquals(-5.0, spawn.z());
        assertEquals(90.0f, spawn.yaw());
        assertEquals(15.0f, spawn.pitch());

        // Moving an existing warp replaces it and keeps the count at two.
        player.at(new Location(world, 1.0, 70.0, 2.0, 0.0f, 0.0f));
        run("setwarp", "spawn");
        assertEquals(List.of("Warp spawn set."), player.takeMessages());
        assertEquals(1.0, store.find("spawn").get(5, TimeUnit.SECONDS).orElseThrow().x());
        assertEquals(2, store.list().get(5, TimeUnit.SECONDS).size());

        run("setwarp", "bad name");
        assertEquals(List.of("Warp names may only use letters, digits, _ and - (1 to 24 characters)."), player.takeMessages());
        run("setwarp");
        assertEquals(List.of("Usage: /setwarp <name>"), player.takeMessages());
        run("setwarp", "a", "b");
        assertEquals(List.of("Usage: /setwarp <name>"), player.takeMessages());

        run("delwarp");
        assertEquals(List.of("Usage: /delwarp <name>"), player.takeMessages());
        run("delwarp", "missing");
        assertEquals(List.of("There is no warp named missing."), player.takeMessages());
        run("delwarp", "bad name");
        assertEquals(List.of("Warp names may only use letters, digits, _ and - (1 to 24 characters)."), player.takeMessages());
        run("delwarp", "SPAWN");
        assertEquals(List.of("Warp spawn deleted."), player.takeMessages());
        run("delwarp", "spawn");
        assertEquals(List.of("There is no warp named spawn."), player.takeMessages());
        run("delwarp", "market");
        assertEquals(List.of("Warp market deleted."), player.takeMessages());
        run("warps");
        assertEquals(List.of("There are no warps yet."), player.takeMessages());
    }

    @Test
    void warpTeleportsAndReportsMissingWarpsWorldsAndFailures() throws Exception {
        run("warp");
        assertEquals(List.of("Usage: /warp <name>"), player.takeMessages());
        run("warp", "spawn");
        assertEquals(List.of("There is no warp named spawn."), player.takeMessages());
        run("warp", "bad name");
        assertEquals(List.of("Warp names may only use letters, digits, _ and - (1 to 24 characters)."), player.takeMessages());
        run("warp", "a", "b");
        assertEquals(List.of("Usage: /warp <name>"), player.takeMessages());

        store.save(new Warp("Spawn", "world", 1.5, 70.0, -2.5, 45.0f, 10.0f)).get(5, TimeUnit.SECONDS);
        player.takeMessages();
        player.teleports().clear();
        run("warp", "SPAWN");
        assertEquals(List.of("Teleporting to spawn...", "Welcome to spawn."), player.takeMessages());
        assertEquals(1, player.teleports().size());
        Location target = player.teleports().get(0);
        assertEquals(world, target.getWorld());
        assertEquals(1.5, target.getX());
        assertEquals(70.0, target.getY());
        assertEquals(-2.5, target.getZ());
        assertEquals(45.0f, target.getYaw());
        assertEquals(10.0f, target.getPitch());

        store.save(new Warp("other", "world_missing", 1, 2, 3, 0, 0)).get(5, TimeUnit.SECONDS);
        player.teleports().clear();
        run("warp", "other");
        assertEquals(List.of("Warp other is in world world_missing, which is not loaded."), player.takeMessages());
        assertTrue(player.teleports().isEmpty());

        player.teleportResult(CompletableFuture.completedFuture(false));
        player.takeMessages();
        run("warp", "spawn");
        assertEquals(List.of("Teleporting to spawn...", "Could not teleport to spawn."), player.takeMessages());

        player.teleportResult(CompletableFuture.failedFuture(new IllegalStateException("teleport boom")));
        player.takeMessages();
        run("warp", "spawn");
        assertEquals(List.of("Teleporting to spawn...", "Could not teleport to spawn."), player.takeMessages());
    }

    @Test
    void databaseFailuresShowTheGenericErrorMessage() throws Exception {
        run("setwarp", "spawn");
        player.takeMessages();
        database.close();

        run("setwarp", "market");
        assertEquals(List.of("Something went wrong while loading warps. Please try again in a moment."), player.takeMessages());
        run("warp", "spawn");
        assertEquals(List.of("Something went wrong while loading warps. Please try again in a moment."), player.takeMessages());
        run("delwarp", "spawn");
        assertEquals(List.of("Something went wrong while loading warps. Please try again in a moment."), player.takeMessages());
        run("warps");
        assertEquals(List.of("Something went wrong while loading warps. Please try again in a moment."), player.takeMessages());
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
