package dev.sparklee.core.module.modules.homes;

import dev.sparklee.core.testsupport.TestScheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HomesCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.homes.commands");

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private HomeStore store;
    private HomesCommands commands;

    private final List<Component> sent = new ArrayList<>();
    private final List<Component> consoleSent = new ArrayList<>();
    private final List<Location> teleports = new ArrayList<>();
    private final UUID playerId = UUID.randomUUID();

    private CommandSender console;
    private Player player;
    private World world;
    private Location playerLocation;
    private CompletableFuture<Boolean> teleportResult = CompletableFuture.completedFuture(true);

    @BeforeEach
    void setUp() throws Exception {
        // Everything runs inline in this test so command replies are ready when onCommand returns.
        TestScheduler inline = new TestScheduler(Runnable::run);
        database = new DatabaseService(dataFolder.resolve("data"), LOGGER, DatabaseConfig.defaults(), inline);
        database.start();
        store = new HomeStore(database);
        store.ready().get(5, TimeUnit.SECONDS);

        TextService text = new TextService(dataFolder.resolve("data"), LOGGER, "en");
        text.load();
        Messages messages = text.bundle("homes");

        world = world("world");
        playerLocation = new Location(world, 10.0, 64.0, -5.0, 90.0f, 15.0f);

        player = fakePlayer();
        console = fakeConsole();
        commands = new HomesCommands(store, messages, inline, LOGGER, 2, name -> {
            if (name.equals("world")) {
                return world;
            }
            return null;
        });
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    @Test
    void consoleCannotUsePlayerCommands() throws Exception {
        boolean handled = commands.onCommand(console, command("sethome"), "sethome", new String[0]);

        assertTrue(handled);
        assertEquals(List.of("Only players can use this command."), consoleText());
        assertEquals(0, store.count(playerId).get(5, TimeUnit.SECONDS));
    }

    @Test
    void setListOverwriteLimitAndDelete() throws Exception {
        run("sethome");
        assertEquals(List.of("Home home saved."), text());
        assertEquals(1, store.count(playerId).get(5, TimeUnit.SECONDS));

        run("sethome", "Base");
        assertEquals(List.of("Home base saved."), text());
        run("sethome", "farm");
        assertEquals(List.of("You already have the maximum of 2 homes. Delete one with /delhome first."), text());
        assertEquals(2, store.count(playerId).get(5, TimeUnit.SECONDS));

        // Saving an existing name moves that home and does not count as a new one.
        playerLocation = new Location(world, 1.0, 70.0, 2.0, 0.0f, 0.0f);
        run("sethome", "HOME");
        assertEquals(List.of("Home home saved."), text());
        Home moved = store.find(playerId, "home").get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals(1.0, moved.x());
        assertEquals(70.0, moved.y());
        assertEquals(2, store.count(playerId).get(5, TimeUnit.SECONDS));

        run("homes");
        assertEquals(List.of("Your homes (2): base, home"), text());

        run("sethome", "bad name");
        assertEquals(List.of("Home names may only use letters, digits, _ and - (1 to 24 characters)."), text());
        run("sethome", "a", "b");
        assertEquals(List.of("Usage: /sethome [name]"), text());

        run("delhome");
        assertEquals(List.of("Usage: /delhome <name>"), text());
        run("delhome", "missing");
        assertEquals(List.of("You have no home named missing."), text());
        run("delhome", "BASE");
        assertEquals(List.of("Home base deleted."), text());
        run("delhome", "base");
        assertEquals(List.of("You have no home named base."), text());
        run("delhome", "bad name");
        assertEquals(List.of("Home names may only use letters, digits, _ and - (1 to 24 characters)."), text());

        run("homes", "extra");
        assertEquals(List.of("Usage: /homes"), text());
        run("delhome", "home");
        assertEquals(List.of("Home home deleted."), text());
        run("homes");
        assertEquals(List.of("You have no homes yet. Set one with /sethome."), text());
        assertEquals(0, store.count(playerId).get(5, TimeUnit.SECONDS));
    }

    @Test
    void homeTeleportsAndReportsMissingHomesAndWorlds() throws Exception {
        run("home");
        assertEquals(List.of("You have no home named home. Set one with /sethome."), text());

        run("sethome", "Home");
        sent.clear();
        run("home");
        assertEquals(List.of("Teleporting to home...", "Welcome to home."), text());
        assertEquals(1, teleports.size());
        Location target = teleports.get(0);
        assertEquals(world, target.getWorld());
        assertEquals(10.0, target.getX());
        assertEquals(64.0, target.getY());
        assertEquals(-5.0, target.getZ());
        assertEquals(90.0f, target.getYaw());
        assertEquals(15.0f, target.getPitch());

        // A home in a world that is not loaded reports the world name instead of teleporting.
        Home other = new Home(playerId, "other", "world_missing", 1, 2, 3, 0, 0);
        store.save(other).get(5, TimeUnit.SECONDS);
        sent.clear();
        teleports.clear();
        run("home", "other");
        assertEquals(List.of("Home other is in world world_missing, which is not loaded."), text());
        assertTrue(teleports.isEmpty());

        sent.clear();
        run("home", "bad name");
        assertEquals(List.of("Home names may only use letters, digits, _ and - (1 to 24 characters)."), text());
        run("home", "a", "b");
        assertEquals(List.of("Usage: /home [name]"), text());

        // A teleport refused or failing reports back to the player.
        teleportResult = CompletableFuture.completedFuture(false);
        sent.clear();
        run("home");
        assertEquals(List.of("Teleporting to home...", "Could not teleport to home."), text());

        teleportResult = CompletableFuture.failedFuture(new IllegalStateException("teleport boom"));
        sent.clear();
        run("home");
        assertEquals(List.of("Teleporting to home...", "Could not teleport to home."), text());
    }

    @Test
    void databaseFailuresShowTheGenericErrorMessage() throws Exception {
        run("sethome", "base");
        assertNotNull(store.find(playerId, "base").get(5, TimeUnit.SECONDS).orElse(null));
        database.close();
        sent.clear();

        run("sethome", "second");
        assertEquals(List.of("Something went wrong while loading your homes. Please try again in a moment."), text());
        sent.clear();
        run("home", "base");
        assertEquals(List.of("Something went wrong while loading your homes. Please try again in a moment."), text());
        sent.clear();
        run("delhome", "base");
        assertEquals(List.of("Something went wrong while loading your homes. Please try again in a moment."), text());
        sent.clear();
        run("homes");
        assertEquals(List.of("Something went wrong while loading your homes. Please try again in a moment."), text());
    }

    private void run(String commandName, String... args) {
        commands.onCommand(player, command(commandName), commandName, args);
    }

    private List<String> text() {
        List<String> out = new ArrayList<>();
        for (Component component : sent) {
            out.add(plain(component));
        }
        sent.clear();
        return out;
    }

    private List<String> consoleText() {
        List<String> out = new ArrayList<>();
        for (Component component : consoleSent) {
            out.add(plain(component));
        }
        consoleSent.clear();
        return out;
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String commandLabel, String[] args) {
                return false;
            }
        };
    }

    private static World world(String name) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "toString" -> "World(" + name + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private CommandSender fakeConsole() {
        return (CommandSender) Proxy.newProxyInstance(
                CommandSender.class.getClassLoader(),
                new Class<?>[] {CommandSender.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "sendMessage" -> {
                        capture(consoleSent, args);
                        yield null;
                    }
                    case "getName" -> "console";
                    case "toString" -> "FakeConsole";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private Player fakePlayer() {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "sendMessage" -> {
                        capture(sent, args);
                        yield null;
                    }
                    case "getUniqueId" -> playerId;
                    case "getName" -> "Tester";
                    case "getLocation" -> playerLocation.clone();
                    case "getWorld" -> playerLocation.getWorld();
                    case "teleportAsync" -> {
                        teleports.add((Location) args[0]);
                        yield teleportResult;
                    }
                    case "isOnline" -> true;
                    case "toString" -> "FakePlayer";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static void capture(List<Component> target, Object[] args) {
        if (args != null && args.length == 1 && args[0] instanceof Component component) {
            target.add(component);
        }
    }
}
