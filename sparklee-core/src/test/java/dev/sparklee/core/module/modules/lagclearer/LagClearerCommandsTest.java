package dev.sparklee.core.module.modules.lagclearer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.module.modules.lagclearer.LagTestFixtures.FakeItem;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LagClearerCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.lagclearer.commands");

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private TestScheduler scheduler;
    private Messages messages;
    private LagClearerCommands commands;
    private FakeItem item;
    private World worldWithItem;

    @BeforeEach
    void setUp() {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle("lagclearer");
        scheduler = new TestScheduler();
        item = LagTestFixtures.item();
        List<Chunk> chunks = new ArrayList<>();
        worldWithItem = LagTestFixtures.world("world", chunks);
        chunks.add(LagTestFixtures.chunk(worldWithItem, 0, 0, item.entity));
        LagClearer clearer = new LagClearer(scheduler, LOGGER, () -> List.of(worldWithItem));
        commands = new LagClearerCommands(clearer, messages, scheduler);
    }

    private boolean runAs(CommandSender sender, String name, String... args) {
        return commands.onCommand(sender, command(name), name, args);
    }

    @Test
    void permissionIsCheckedBeforeAnyWork() {
        FakePlayer guest = new FakePlayer("Guest");
        assertTrue(runAs(guest.player(), "lagclear"));
        assertEquals(List.of("You do not have permission to clear dropped items."), guest.takeMessages());
        assertFalse(item.removed);
        assertTrue(scheduler.atLocations().isEmpty());
        assertEquals("sparklee.lagclearer.admin", LagClearerCommands.PERMISSION);
    }

    @Test
    void extraArgumentsShowUsageWithoutClearing() {
        FakePlayer admin = new FakePlayer("Admin").grant(LagClearerCommands.PERMISSION);
        assertTrue(runAs(admin.player(), "lagclear", "now"));
        assertEquals(List.of("Usage: /lagclear"), admin.takeMessages());
        assertFalse(item.removed);
    }

    @Test
    void consoleClearsDroppedItemsAndReportsSummary() {
        FakePlayer.Sender console = new FakePlayer.Sender("Console").grant(LagClearerCommands.PERMISSION);
        assertTrue(runAs(console.sender(), "lagclear"));

        assertTrue(item.removed);
        assertEquals(List.of("Clearing dropped items...", "Cleared 1 dropped item(s) from 1 chunk(s)."),
                console.takeMessages());
        assertEquals(1, scheduler.atLocations().size());
    }

    @Test
    void playerGetsSummaryAndEmptyWorldsReportZeroes() {
        FakePlayer admin = new FakePlayer("Admin").grant(LagClearerCommands.PERMISSION);
        runAs(admin.player(), "lagclear");
        assertTrue(item.removed);
        assertEquals(List.of("Clearing dropped items...", "Cleared 1 dropped item(s) from 1 chunk(s)."),
                admin.takeMessages());

        World empty = LagTestFixtures.world("empty", new ArrayList<>());
        List<World> worlds = new ArrayList<>();
        worlds.add(empty);
        Supplier<? extends Collection<? extends World>> supplier = () -> worlds;
        LagClearer emptyClearer = new LagClearer(scheduler, LOGGER, supplier);
        LagClearerCommands emptyCommands = new LagClearerCommands(emptyClearer, messages, scheduler);
        assertTrue(emptyCommands.onCommand(admin.player(), command("lagclear"), "lagclear", new String[0]));
        assertEquals(List.of("Clearing dropped items...", "Cleared 0 dropped item(s) from 0 chunk(s)."),
                admin.takeMessages());

        // Admin permissions are not wildcard: an unrelated grant stays denied.
        FakePlayer other = new FakePlayer("Other").grant("sparklee.broadcast.use");
        assertTrue(emptyCommands.onCommand(other.player(), command("lagclear"), "lagclear", new String[0]));
        assertEquals(List.of("You do not have permission to clear dropped items."), other.takeMessages());
    }

    @Test
    void unknownCommandIsIgnoredAfterPermissionCheck() {
        FakePlayer admin = new FakePlayer("Admin").grant(LagClearerCommands.PERMISSION);
        assertFalse(runAs(admin.player(), "other"));
        assertTrue(admin.takeMessages().isEmpty());
        assertFalse(item.removed);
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
