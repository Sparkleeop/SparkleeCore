package dev.sparklee.core.module.modules.rtp;

import static dev.sparklee.core.module.modules.rtp.RtpController.PERM_ADMIN;
import static dev.sparklee.core.module.modules.rtp.RtpController.PERM_BYPASS_COOLDOWN;
import static dev.sparklee.core.module.modules.rtp.RtpController.PERM_BYPASS_COST;
import static dev.sparklee.core.module.modules.rtp.RtpController.PERM_BYPASS_WARMUP;
import static dev.sparklee.core.module.modules.rtp.RtpController.PERM_BYPASS_WORLDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.rtp.RtpMenuModel.Kind;
import dev.sparklee.core.module.modules.rtp.RtpMenuModel.Type;
import dev.sparklee.core.module.modules.rtp.RtpMenuRenderer.RenderedIcon;
import dev.sparklee.core.module.modules.rtp.RtpTestSupport.EconomyServiceLike;
import dev.sparklee.core.module.modules.rtp.RtpTestSupport.FakeAdminStore;
import dev.sparklee.core.module.modules.rtp.RtpTestSupport.FakeEconomy;
import dev.sparklee.core.module.modules.rtp.RtpTestSupport.Harness;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.TestScheduler;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fake-player tests for the RTP controller: menus and click routing, teleport
 * flow, warmup, cooldowns (memory, SQLite and failing stores), blocked worlds,
 * permissions, costs and refunds, landing searches and /adminrtp edits.
 */
class RtpControllerTest {

    private static final ClickType LEFT = ClickType.LEFT;
    private static final ClickType RIGHT = ClickType.RIGHT;

    @TempDir
    Path dir;

    private Harness harness;

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static List<String> plain(List<Component> components) {
        List<String> out = new ArrayList<>(components.size());
        for (Component component : components) {
            out.add(plain(component));
        }
        return out;
    }

    /** Default config with instant teleports (no warmup). */
    private RtpState startInstant() throws IOException {
        harness = new Harness(dir);
        return harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
    }

    /** Admin store backed by the real config file so edits really save and refresh the state. */
    private RtpAdminStore fileStore(Harness owner) {
        return new RtpAdminStore() {
            @Override
            public CompletableFuture<Void> write(Destination updated) {
                FakeAdminStore fake = owner.adminStore;
                fake.writes.add(updated);
                CompletableFuture<Void> base;
                if (fake.pending != null) {
                    base = fake.pending;
                } else if (fake.failWrite) {
                    base = CompletableFuture.failedFuture(new IllegalStateException(fake.writeError));
                } else {
                    base = CompletableFuture.completedFuture(null);
                }
                return base.thenRun(() -> {
                    try {
                        RtpConfig.writeDestination(owner.configFile(), updated);
                    } catch (IOException ex) {
                        throw new UncheckedIOException(ex);
                    }
                });
            }

            @Override
            public void refresh() throws Exception {
                owner.adminStore.refreshes++;
                if (owner.adminStore.failRefresh) {
                    throw new IllegalStateException(owner.adminStore.refreshError);
                }
                owner.refreshState();
            }
        };
    }

    // ---- main menu and click routing ---------------------------------------

    @Test
    void mainMenuListsDestinationsAsClickableIconsWithLore() throws Exception {
        RtpState state = startInstant();
        FakePlayer player = harness.user("Alex");

        harness.controller.openMenu(player.player());

        HarnessMenu menu = lastMenu();
        assertEquals(Type.MAIN, menu.model().type());
        assertEquals("&bRandom Teleport", menu.model().title());
        assertEquals(27, menu.model().size());
        assertEquals("Random Teleport", plain(RtpMenuRenderer.title(state, menu.model(), player.player())));
        assertEquals(Kind.DESTINATION, menu.model().entryAt(11).kind());
        assertEquals("overworld", menu.model().entryAt(11).destinationId());
        assertEquals("nether", menu.model().entryAt(13).destinationId());
        assertEquals("end", menu.model().entryAt(15).destinationId());
        assertEquals(Kind.FILLER, menu.model().entryAt(0).kind());
        assertNull(menu.model().entryAt(0).destinationId());
        assertEquals(Kind.FILLER, menu.model().entryAt(12).kind());
        assertEquals(Kind.FILLER, menu.model().entryAt(26).kind());
        assertEquals(Map.of("overworld", 0L, "nether", 0L, "end", 0L), menu.model().cooldownLeftMillis());

        RenderedIcon overworld = RtpMenuRenderer.render(state, menu.model(), menu.model().entryAt(11), player.player());
        assertEquals(Material.GRASS_BLOCK, overworld.material());
        assertEquals("Overworld", plain(overworld.name()));
        assertEquals(List.of("World: world", "Range: 100 - 1500 blocks", "Cooldown: Ready", "Cost: Free"),
                plain(overworld.lore()));

        RenderedIcon nether = RtpMenuRenderer.render(state, menu.model(), menu.model().entryAt(13), player.player());
        assertEquals(Material.NETHERRACK, nether.material());
        assertEquals("Nether", plain(nether.name()));
        assertEquals(List.of("World: world_nether", "Range: 100 - 1000 blocks", "Cooldown: Ready", "Cost: Free"),
                plain(nether.lore()));

        RenderedIcon end = RtpMenuRenderer.render(state, menu.model(), menu.model().entryAt(15), player.player());
        assertEquals(Material.END_STONE, end.material());
        assertEquals("End", plain(end.name()));
        assertEquals(List.of("World: world_the_end", "Range: 200 - 1000 blocks", "Cooldown: Ready", "Cost: Free"),
                plain(end.lore()));

        RenderedIcon filler = RtpMenuRenderer.render(state, menu.model(), menu.model().entryAt(0), player.player());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, filler.material());
        assertEquals(" ", plain(filler.name()));
        assertEquals(List.of(), filler.lore());
        assertEquals(3, harness.memoryStore.findCalls, "each destination cooldown row is read when the menu opens");
    }

    @Test
    void menuShowsLiveCooldownStatusAndConfigurablePlaceholders() throws Exception {
        harness = new Harness(dir);
        RtpState state = harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 300
                menu:
                  title: "&dChoose &f<player>"
                  size: 36
                  filler:
                    material: BLACK_STAINED_GLASS_PANE
                    name: "&8."
                destinations:
                  overworld:
                    display-name: "&aOverworld"
                    world: world
                    enabled: true
                    slot: 20
                    min-radius: 100
                    max-radius: 1500
                    icon:
                      material: DIAMOND
                      name: "&b<destination> &7(<id>)"
                      lore:
                        - "status=<status>"
                        - "left=<cooldown_left>"
                        - "cooldown=<cooldown>"
                        - "cost=<cost>"
                        - "world=<world> range=<range>"
                        - "player=<player>"
                """, null);
        FakePlayer player = harness.user("Alex");
        long now = harness.clock.get();
        harness.memoryStore.put(player.id(), "overworld", "Alex", now + 65_000L);

        harness.controller.openMenu(player.player());

        HarnessMenu menu = lastMenu();
        assertEquals(36, menu.model().size());
        assertEquals("Choose Alex", plain(RtpMenuRenderer.title(state, menu.model(), player.player())));
        assertEquals(Kind.FILLER, menu.model().entryAt(0).kind());
        assertEquals(Kind.DESTINATION, menu.model().entryAt(20).kind());
        assertEquals("overworld", menu.model().entryAt(20).destinationId());
        assertEquals(Map.of("overworld", 65_000L), menu.model().cooldownLeftMillis());
        assertEquals(RtpMenuStatus.COOLDOWN, RtpMenu.status(state, player.player(),
                state.config().destinations().get("overworld"), 65_000L));
        assertEquals(RtpMenuStatus.AVAILABLE, RtpMenu.status(state, player.player(),
                state.config().destinations().get("overworld"), 0L));

        RenderedIcon filler = RtpMenuRenderer.render(state, menu.model(), menu.model().entryAt(0), player.player());
        assertEquals(Material.BLACK_STAINED_GLASS_PANE, filler.material());
        assertEquals(".", plain(filler.name()));

        RenderedIcon icon = RtpMenuRenderer.render(state, menu.model(), menu.model().entryAt(20), player.player());
        assertEquals(Material.DIAMOND, icon.material());
        assertEquals("Overworld (overworld)", plain(icon.name()));
        assertEquals(List.of(
                "status=On cooldown",
                "left=1m 5s",
                "cooldown=1m 5s",
                "cost=Free",
                "world=world range=100 - 1500",
                "player=Alex"), plain(icon.lore()));

        // Bypassing the cooldown hides the timer in the menu as well.
        FakePlayer bypass = harness.user("Sam", PERM_BYPASS_COOLDOWN);
        harness.memoryStore.put(bypass.id(), "overworld", "Sam", now + 65_000L);
        harness.controller.openMenu(bypass.player());
        HarnessMenu bypassMenu = lastMenu();
        assertEquals(Map.of("overworld", 0L), bypassMenu.model().cooldownLeftMillis());
        RenderedIcon bypassIcon = RtpMenuRenderer.render(state, bypassMenu.model(),
                bypassMenu.model().entryAt(20), bypass.player());
        assertTrue(plain(bypassIcon.lore()).contains("status=Available"), plain(bypassIcon.lore()).toString());
        assertTrue(plain(bypassIcon.lore()).contains("left=0s"), plain(bypassIcon.lore()).toString());
    }

    @Test
    void menuDeniedWithoutPermissionOrInBlockedWorld() throws Exception {
        startInstant();
        FakePlayer guest = RtpTestSupport.player("Guest", "world");
        harness.controller.openMenu(guest.player());
        assertEquals(List.of("You don't have permission to do that."), guest.takeMessages());
        assertEquals(0, harness.view.openings.size());

        // A player standing in a blocked world is refused; the bypass permission ignores the list.
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  blocked-worlds:
                    - world
                """, null);
        FakePlayer blocked = harness.user("Alex");
        harness.controller.openMenu(blocked.player());
        assertEquals(List.of("Random teleport is blocked in world world."), blocked.takeMessages());
        assertEquals(0, harness.view.openings.size());
        harness.controller.teleport(blocked.player(), "overworld");
        assertEquals(List.of("Random teleport is blocked in world world."), blocked.takeMessages());
        assertTrue(blocked.teleports().isEmpty());
        assertEquals(0, harness.memoryStore.findCalls, "no cooldown lookup happens for a blocked world");

        FakePlayer bypass = harness.user("Vip", PERM_BYPASS_WORLDS);
        harness.controller.openMenu(bypass.player());
        assertEquals(1, harness.view.openings.size(), "bypass.worlds opens the menu");
        harness.controller.teleport(bypass.player(), "nether");
        assertEquals(1, bypass.teleports().size());
        assertEquals("world_nether", bypass.teleports().get(0).getWorld().getName());
    }

    @Test
    void mainMenuClickClosesItsOwnMenuAndTeleportsOnlyForDestinations() throws Exception {
        startInstant();
        FakePlayer player = harness.user("Alex");
        harness.controller.openMenu(player.player());
        HarnessMenu menu = lastMenu();
        assertEquals(Kind.DESTINATION, menu.model().entryAt(11).kind());

        // Filler, outside slots and negative slots do nothing.
        harness.controller.handleClick(player.player(), menu.holder(), 0, LEFT);
        harness.controller.handleClick(player.player(), menu.holder(), 12, LEFT);
        harness.controller.handleClick(player.player(), menu.holder(), 99, LEFT);
        harness.controller.handleClick(player.player(), menu.holder(), -1, LEFT);
        assertTrue(player.teleports().isEmpty());
        assertEquals(0, player.closedInventoryCount());
        assertTrue(harness.controller.isOpen(player.id()), "menu stays open after a filler click");

        harness.controller.handleClick(player.player(), menu.holder(), 11, LEFT);
        assertEquals(1, player.closedInventoryCount(), "clicking a destination closes the chest menu");
        assertEquals(1, player.teleports().size());
        Location target = player.teleports().get(0);
        assertEquals("world", target.getWorld().getName());
        assertEquals(64.0, target.getY());
        assertEquals(target.getBlockX() + 0.5, target.getX(), 1.0e-9, "spot is centered in the block");
        assertEquals(target.getBlockZ() + 0.5, target.getZ(), 1.0e-9, "spot is centered in the block");
        assertEquals(90f, target.getYaw());
        assertEquals(10f, target.getPitch());
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
        assertFalse(harness.controller.isOpen(player.id()), "menu is no longer tracked after closing");
        assertEquals(0, harness.controller.activeAttempts());

        // A stale holder from a menu that is no longer tracked closes nothing but may still route.
        harness.controller.handleClose(player.player(), menu.holder());
        harness.controller.handleClose(player.player(), menu.holder());
        assertFalse(harness.controller.isOpen(player.id()));
    }

    @Test
    void mainMenuExplainsDisabledLockedAndBlockedDestinationsOnClick() throws Exception {
        harness = new Harness(dir);
        RtpState state = harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  blocked-worlds:
                    - world_nether
                destinations:
                  locked:
                    display-name: "&6Locked"
                    world: world
                    enabled: true
                    slot: 10
                    permission: sparklee.rtp.locked
                  closed:
                    display-name: "&7Closed"
                    world: world
                    enabled: false
                    slot: 11
                  nether:
                    display-name: "&cNether"
                    world: world_nether
                    enabled: true
                    slot: 12
                  open:
                    display-name: "&aOpen"
                    world: world
                    enabled: true
                    slot: 13
                """, null);
        FakePlayer player = harness.user("Alex");
        Destination locked = state.config().destinations().get("locked");
        Destination closed = state.config().destinations().get("closed");
        Destination nether = state.config().destinations().get("nether");
        Destination open = state.config().destinations().get("open");
        assertEquals(RtpMenuStatus.LOCKED, RtpMenu.status(state, player.player(), locked, 0L));
        assertEquals(RtpMenuStatus.DISABLED, RtpMenu.status(state, player.player(), closed, 0L));
        assertEquals(RtpMenuStatus.WORLD_BLOCKED, RtpMenu.status(state, player.player(), nether, 0L));
        assertEquals(RtpMenuStatus.AVAILABLE, RtpMenu.status(state, player.player(), open, 0L));

        harness.controller.openMenu(player.player());
        HarnessMenu menu = lastMenu();
        assertEquals("locked", menu.model().entryAt(10).destinationId());
        assertEquals("closed", menu.model().entryAt(11).destinationId());
        assertEquals("nether", menu.model().entryAt(12).destinationId());
        assertEquals("open", menu.model().entryAt(13).destinationId());

        harness.controller.handleClick(player.player(), menu.holder(), 10, LEFT);
        assertEquals(List.of("You don't have access to destination Locked."), player.takeMessages());
        harness.controller.handleClick(player.player(), menu.holder(), 11, LEFT);
        assertEquals(List.of("Destination Closed is disabled."), player.takeMessages());
        harness.controller.handleClick(player.player(), menu.holder(), 12, LEFT);
        assertEquals(List.of("Destination Nether is disabled because its world world_nether is blocked."),
                player.takeMessages());
        assertTrue(player.teleports().isEmpty());
        assertEquals(0, player.closedInventoryCount(), "refused clicks leave the menu open");
        assertTrue(harness.controller.isOpen(player.id()));

        // Direct commands give the same explanations.
        harness.controller.teleport(player.player(), "locked");
        assertEquals(List.of("You don't have access to destination Locked."), player.takeMessages());
        harness.controller.teleport(player.player(), "closed");
        assertEquals(List.of("Destination Closed is disabled."), player.takeMessages());
        harness.controller.teleport(player.player(), "nether");
        assertEquals(List.of("Destination Nether is disabled because its world world_nether is blocked."),
                player.takeMessages());
        harness.controller.teleport(player.player(), "missing");
        assertEquals(List.of("Unknown destination missing. Use /rtp to see all destinations."),
                player.takeMessages());
        assertTrue(player.teleports().isEmpty());

        // With the extra permission the locked destination works, and the open one always does.
        FakePlayer vip = harness.user("Vip", "sparklee.rtp.locked");
        harness.controller.teleport(vip.player(), "locked");
        assertEquals(1, vip.teleports().size());
        harness.controller.teleport(player.player(), "open");
        assertEquals(1, player.teleports().size());
        assertEquals(List.of("Teleported to Open."), player.takeMessages());
    }

    // ---- admin screens and renderer ----------------------------------------

    @Test
    void adminListAndEditScreensOpenAndRouteThroughFakeView() throws Exception {
        RtpState state = startInstant();

        FakePlayer plainUser = harness.user("Alex");
        harness.controller.openAdmin(plainUser.player());
        assertEquals(List.of("You don't have permission to do that."), plainUser.takeMessages());
        assertEquals(0, harness.view.openings.size());

        FakePlayer admin = harness.admin("Op");
        harness.controller.openAdmin(admin.player());
        HarnessMenu list = lastMenu();
        assertEquals(Type.ADMIN_LIST, list.model().type());
        assertEquals("RTP settings", plain(RtpMenuRenderer.title(state, list.model(), admin.player())));
        assertEquals(27, list.model().size());
        assertEquals("overworld", list.model().entryAt(11).destinationId());
        assertEquals("nether", list.model().entryAt(13).destinationId());
        assertEquals("end", list.model().entryAt(15).destinationId());
        assertEquals(Kind.FILLER, list.model().entryAt(0).kind());
        assertEquals(state.config().menu().filler().material(), state.config().admin().filler().material());

        // Only admins may use the admin list clicks.
        FakePlayer sneak = harness.user("Sneak");
        harness.controller.handleClick(sneak.player(), list.holder(), 11, LEFT);
        assertEquals(List.of("You don't have permission to do that."), sneak.takeMessages());
        assertTrue(harness.adminStore.writes.isEmpty());
        assertEquals(1, harness.view.openings.size());

        harness.controller.handleClick(admin.player(), list.holder(), 11, LEFT);
        HarnessMenu edit = lastMenu();
        assertEquals(Type.ADMIN_EDIT, edit.model().type());
        assertEquals("overworld", edit.model().destinationId());
        assertEquals("&bRTP settings: <destination>", edit.model().title());
        assertEquals("RTP settings: Overworld", plain(RtpMenuRenderer.title(state, edit.model(), admin.player())));
        assertEquals(27, edit.model().size());
        assertEquals(Kind.TOGGLE, edit.model().entryAt(10).kind());
        assertEquals("overworld", edit.model().entryAt(10).destinationId());
        assertEquals(Kind.MIN_RADIUS, edit.model().entryAt(11).kind());
        assertEquals(Kind.MAX_RADIUS, edit.model().entryAt(12).kind());
        assertEquals(Kind.COOLDOWN, edit.model().entryAt(13).kind());
        assertEquals(Kind.BACK, edit.model().entryAt(22).kind());
        assertEquals(Kind.FILLER, edit.model().entryAt(0).kind());
        assertNull(edit.model().entryAt(0).destinationId());

        // Fillers do nothing; Back returns to the admin list.
        int before = harness.view.openings.size();
        harness.controller.handleClick(admin.player(), edit.holder(), 0, LEFT);
        harness.controller.handleClick(admin.player(), edit.holder(), 21, LEFT);
        assertEquals(before, harness.view.openings.size());

        // Non-admin clicks on the edit screen are refused before any save.
        harness.controller.handleClick(sneak.player(), edit.holder(), 10, LEFT);
        assertEquals(List.of("You don't have permission to do that."), sneak.takeMessages());
        assertTrue(harness.adminStore.writes.isEmpty());

        harness.controller.handleClick(admin.player(), edit.holder(), 22, LEFT);
        assertEquals(Type.ADMIN_LIST, lastMenu().model().type());

        // Clicking an unknown destination in the admin list reopens the list; an edit screen
        // for a destination that vanished falls back to the list as well.
        RtpMenuHolder ghostList = new RtpMenuHolder(new RtpMenuModel(Type.ADMIN_LIST, "&bRTP settings", 27, null,
                List.of(new RtpMenuModel.Entry(11, Kind.DESTINATION, "ghost")), Map.of()));
        harness.controller.handleClick(admin.player(), ghostList, 11, LEFT);
        assertEquals(Type.ADMIN_LIST, lastMenu().model().type());

        RtpMenuModel ghostModel = new RtpMenuModel(Type.ADMIN_EDIT, "&bRTP settings: <destination>", 27, "ghost",
                List.of(new RtpMenuModel.Entry(10, Kind.TOGGLE, "ghost")), Map.of());
        harness.controller.handleClick(admin.player(), new RtpMenuHolder(ghostModel), 10, LEFT);
        assertEquals(Type.ADMIN_LIST, lastMenu().model().type());
        assertTrue(harness.adminStore.writes.isEmpty());
    }

    @Test
    void rendererShowsAdminEditButtonsAndPlaceholders() throws Exception {
        harness = new Harness(dir);
        RtpState state = harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                destinations:
                  open:
                    display-name: "Open"
                    world: world
                    enabled: true
                    slot: 11
                  closed:
                    display-name: "Closed"
                    world: world
                    enabled: false
                    slot: 12
                """, null);
        Destination open = state.config().destinations().get("open");
        Destination closed = state.config().destinations().get("closed");
        assertNotNull(open);
        assertNotNull(closed);
        FakePlayer admin = harness.admin("Op");
        RtpMenuModel model = RtpMenu.adminEdit(state, open);
        assertEquals("RTP settings: Open", plain(RtpMenuRenderer.title(state, model, admin.player())));

        RenderedIcon toggle = RtpMenuRenderer.render(state, model, model.entryAt(10), admin.player());
        assertEquals(Material.LIME_DYE, toggle.material());
        assertEquals("Enabled: Enabled", plain(toggle.name()));
        assertEquals(List.of("Click to turn this destination on or off."), plain(toggle.lore()));

        RenderedIcon min = RtpMenuRenderer.render(state, model, model.entryAt(11), admin.player());
        assertEquals(Material.PAPER, min.material());
        assertEquals("Min radius: 100 blocks", plain(min.name()));
        assertEquals(List.of("Left-click: -100", "Right-click: +100"), plain(min.lore()));

        RenderedIcon max = RtpMenuRenderer.render(state, model, model.entryAt(12), admin.player());
        assertEquals(Material.PAPER, max.material());
        assertEquals("Max radius: 1500 blocks", plain(max.name()));
        assertEquals(List.of("Left-click: -100", "Right-click: +100"), plain(max.lore()));

        RenderedIcon cooldown = RtpMenuRenderer.render(state, model, model.entryAt(13), admin.player());
        assertEquals(Material.CLOCK, cooldown.material());
        assertEquals("Cooldown: 300s", plain(cooldown.name()));
        assertEquals(List.of("Left-click: -30s", "Right-click: +30s"), plain(cooldown.lore()));

        RenderedIcon back = RtpMenuRenderer.render(state, model, model.entryAt(22), admin.player());
        assertEquals(Material.ARROW, back.material());
        assertEquals("Back", plain(back.name()));
        assertEquals(List.of("Back to the destination list."), plain(back.lore()));

        RenderedIcon filler = RtpMenuRenderer.render(state, model, model.entryAt(0), admin.player());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, filler.material());
        assertEquals(" ", plain(filler.name()));

        // A disabled destination shows the disabled-material and state text.
        RtpMenuModel disabledModel = RtpMenu.adminEdit(state, closed);
        assertEquals("RTP settings: Closed", plain(RtpMenuRenderer.title(state, disabledModel, admin.player())));
        RenderedIcon disabled = RtpMenuRenderer.render(state, disabledModel, disabledModel.entryAt(10), admin.player());
        assertEquals(Material.GRAY_DYE, disabled.material());
        assertEquals("Enabled: Disabled", plain(disabled.name()));
    }

    // ---- teleport flow and warmup ------------------------------------------

    @Test
    void warmupCountsDownOnActionBarThenTeleports() throws Exception {
        harness = new Harness(dir);
        RtpState state = harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                """, null);
        assertNotNull(state);
        FakePlayer player = harness.user("Alex");

        harness.controller.teleport(player.player(), "overworld");

        assertTrue(harness.controller.isWarmingUp(player.id()));
        assertEquals(1, harness.controller.activeAttempts());
        assertTrue(player.teleports().isEmpty(), "no teleport while warming up");
        assertEquals(List.of("Teleporting to Overworld in 5s. Don't move!"), player.takeMessages());
        assertEquals(List.of("Teleporting in 5s - don't move"), player.takeActionBars());
        assertEquals(1, harness.warmup.scheduledCount());
        assertEquals(20L, harness.warmup.last().delayTicks, "one tick per second delay");
        assertEquals(player.player(), harness.warmup.last().player);
        assertTrue(harness.warmup.hasPending());
        assertEquals(0, harness.access.chunkRequests.size(), "chunks are only loaded after the countdown");

        for (int expected = 4; expected >= 1; expected--) {
            assertEquals(1, harness.warmup.runNext(), "one countdown tick at a time");
            assertTrue(harness.controller.isWarmingUp(player.id()));
            assertEquals(List.of("Teleporting in " + expected + "s - don't move"), player.takeActionBars());
            assertTrue(player.takeMessages().isEmpty(), "no chat spam while counting down");
            assertTrue(player.teleports().isEmpty());
        }
        assertEquals(5, harness.warmup.scheduledCount(), "initial schedule plus four follow-up ticks");
        for (var pending : harness.warmup.all) {
            assertEquals(20L, pending.delayTicks);
        }

        assertEquals(1, harness.warmup.runNext(), "the final tick starts the search");
        assertFalse(harness.controller.isWarmingUp(player.id()));
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(1, player.teleports().size());
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
        assertTrue(player.takeActionBars().isEmpty(), "no action bar after the countdown finishes");
        assertEquals(1, harness.access.chunkRequests.size());
        assertEquals(1, harness.access.findSpotCalls);
        assertEquals(1, harness.access.runAtLocations.size());
        assertEquals(Material.GRASS_BLOCK, state.config().destinations().get("overworld").icon().material());
    }

    @Test
    void shorterWarmupAndBypassSkipAsExpected() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 2
                  default-cooldown-seconds: 0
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
                    warmup-seconds: 0
                """, null);

        // A destination can turn the countdown off.
        FakePlayer direct = harness.user("Direct");
        harness.controller.teleport(direct.player(), "nether");
        assertTrue(direct.takeMessages().equals(List.of("Teleported to Nether.")));
        assertFalse(harness.controller.isWarmingUp(direct.id()));
        assertEquals(0, harness.warmup.scheduledCount());

        // Bypass warmup skips the global countdown too.
        FakePlayer bypass = harness.user("Vip", PERM_BYPASS_WARMUP);
        harness.controller.teleport(bypass.player(), "overworld");
        assertFalse(harness.controller.isWarmingUp(bypass.id()));
        assertEquals(0, harness.warmup.scheduledCount());
        assertEquals(List.of("Teleported to Overworld."), bypass.takeMessages());
        assertEquals(1, bypass.teleports().size());

        // One second of warmup still uses a single tick of delay 20.
        FakePlayer normal = harness.user("Sam");
        harness.controller.teleport(normal.player(), "overworld");
        assertEquals(List.of("Teleporting to Overworld in 2s. Don't move!"), normal.takeMessages());
        assertEquals(List.of("Teleporting in 2s - don't move"), normal.takeActionBars());
        assertEquals(1, harness.warmup.scheduledCount());
        assertEquals(20L, harness.warmup.last().delayTicks, "tick delays are capped at one second");
        assertEquals(1, harness.warmup.runNext());
        assertTrue(harness.controller.isWarmingUp(normal.id()));
        assertEquals(List.of("Teleporting in 1s - don't move"), normal.takeActionBars());
        assertEquals(20L, harness.warmup.last().delayTicks);
        assertEquals(1, harness.warmup.runNext());
        assertFalse(harness.controller.isWarmingUp(normal.id()));
        assertEquals(1, normal.teleports().size());
        assertEquals(List.of("Teleported to Overworld."), normal.takeMessages());
    }

    @Test
    void warmupCancelsOnMoveBeyondToleranceOrWorldChangeAndCanBeDisabled() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                  move-tolerance: 0.5
                """, null);
        FakePlayer player = harness.user("Alex");
        Location from = player.player().getLocation();

        harness.controller.teleport(player.player(), "overworld");
        player.takeMessages();
        player.takeActionBars();

        // Tiny movements inside the tolerance keep the countdown alive.
        harness.controller.handleMove(player.player(), from, from.clone().add(0.3, 0, 0.25));
        assertTrue(harness.controller.isWarmingUp(player.id()));
        assertTrue(player.takeMessages().isEmpty());
        // Null locations and missing attempts are ignored.
        harness.controller.handleMove(player.player(), null, from);
        harness.controller.handleMove(player.player(), from, null);
        assertTrue(harness.controller.isWarmingUp(player.id()));

        // Moving further than the tolerance cancels and refunds nothing (free destination).
        Location tooFar = from.clone().add(0.4, 0, 0.4);
        harness.controller.handleMove(player.player(), from, tooFar);
        assertFalse(harness.controller.isWarmingUp(player.id()));
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(List.of("Teleport cancelled because you moved."), player.takeMessages());
        assertTrue(harness.warmup.last().cancelled, "pending countdown tick is cancelled");
        assertEquals(0, harness.warmup.runNext(), "cancelled tick never fires");
        assertTrue(player.teleports().isEmpty());
        assertTrue(harness.access.chunkRequests.isEmpty());

        // Moving a block is fine, changing worlds cancels even without moving.
        harness.controller.teleport(player.player(), "overworld");
        player.takeMessages();
        harness.controller.handleMove(player.player(), from, from.clone().add(0.2, 0, 0));
        assertTrue(harness.controller.isWarmingUp(player.id()));
        Location otherWorld = new Location(RtpTestSupport.world("world_nether"), from.getX(), from.getY(), from.getZ());
        harness.controller.handleMove(player.player(), from, otherWorld);
        assertFalse(harness.controller.isWarmingUp(player.id()));
        assertEquals(List.of("Teleport cancelled because you moved."), player.takeMessages());
        assertTrue(player.teleports().isEmpty());

        // A cancelled player can immediately try again, and listeners ignore non-warmup moves.
        player.takeMessages();
        harness.controller.handleMove(player.player(), from, tooFar);
        harness.controller.handleDamage(player.player());
        assertTrue(player.takeMessages().isEmpty(), "no attempt in flight: move and damage are ignored");

        // Cancel-on-move false keeps the countdown through any movement.
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                  cancel-on-move: false
                """, null);
        FakePlayer relaxed = harness.user("Relaxed");
        Location start = relaxed.player().getLocation();
        harness.controller.teleport(relaxed.player(), "overworld");
        relaxed.takeMessages();
        harness.controller.handleMove(relaxed.player(), start, start.clone().add(500, 0, -500));
        assertTrue(harness.controller.isWarmingUp(relaxed.id()));
        assertTrue(relaxed.takeMessages().isEmpty());
        harness.controller.handleMove(relaxed.player(), start, otherWorld);
        assertTrue(harness.controller.isWarmingUp(relaxed.id()));
        for (int i = 0; i < 5; i++) {
            assertEquals(1, harness.warmup.runNext());
        }
        assertFalse(harness.controller.isWarmingUp(relaxed.id()));
        assertEquals(1, relaxed.teleports().size());
    }

    @Test
    void warmupCancelsOnDamageConfigurableAndDisappearsWhenRetired() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                  cancel-on-damage: true
                """, null);
        FakePlayer player = harness.user("Alex");
        harness.controller.teleport(player.player(), "overworld");
        player.takeMessages();
        harness.controller.handleDamage(player.player());
        assertFalse(harness.controller.isWarmingUp(player.id()));
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(List.of("Teleport cancelled because you took damage."), player.takeMessages());
        assertTrue(harness.warmup.last().cancelled);
        assertTrue(player.teleports().isEmpty());
        // Repeated damage or movement afterwards does nothing.
        harness.controller.handleDamage(player.player());
        harness.controller.handleMove(player.player(), player.player().getLocation(),
                player.player().getLocation().add(10, 0, 0));
        assertTrue(player.takeMessages().isEmpty());

        // Cancel-on-damage false survives hits.
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                  cancel-on-damage: false
                """, null);
        FakePlayer tank = harness.user("Tank");
        harness.controller.teleport(tank.player(), "overworld");
        tank.takeMessages();
        harness.controller.handleDamage(tank.player());
        harness.controller.handleDamage(tank.player());
        assertTrue(harness.controller.isWarmingUp(tank.id()));
        assertTrue(tank.takeMessages().isEmpty());
        for (int i = 0; i < 5; i++) {
            assertEquals(1, harness.warmup.runNext());
        }
        assertEquals(1, tank.teleports().size());
        assertEquals(List.of("Teleported to Overworld."), tank.takeMessages());

        // When the scheduler retires a countdown (player removed), the attempt is dropped silently.
        harness.controller.teleport(tank.player(), "overworld");
        tank.takeMessages();
        assertTrue(harness.controller.isWarmingUp(tank.id()));
        harness.warmup.fireRetired();
        assertFalse(harness.controller.isWarmingUp(tank.id()));
        assertEquals(0, harness.controller.activeAttempts());
        assertTrue(harness.warmup.last().cancelled);
        assertTrue(tank.takeMessages().isEmpty(), "retiring is silent");
        assertTrue(tank.teleports().size() == 1, "no teleport from a retired warmup");
    }

    @Test
    void quitCancelsSilentlyAndForgetsMenusWhileOtherPlayersContinue() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                """, null);
        FakePlayer quitter = harness.user("Quitter");
        FakePlayer stayer = harness.user("Stayer");
        harness.controller.openMenu(quitter.player());
        assertTrue(harness.controller.isOpen(quitter.id()));
        harness.controller.teleport(quitter.player(), "overworld");
        harness.controller.teleport(stayer.player(), "nether");
        quitter.takeMessages();
        quitter.takeActionBars();
        stayer.takeMessages();
        stayer.takeActionBars();

        harness.controller.handleQuit(quitter.player());
        assertFalse(harness.controller.isOpen(quitter.id()));
        assertFalse(harness.controller.isWarmingUp(quitter.id()));
        assertEquals(1, harness.controller.activeAttempts(), "only the quitting player's attempt is dropped");
        assertTrue(quitter.takeMessages().isEmpty(), "quitting is silent");
        assertTrue(quitter.teleports().isEmpty());
        assertTrue(harness.controller.isWarmingUp(stayer.id()));

        // The remaining player's countdown still completes.
        for (int i = 0; i < 5; i++) {
            assertEquals(1, harness.warmup.runNext());
        }
        assertFalse(harness.controller.isWarmingUp(stayer.id()));
        assertEquals(1, stayer.teleports().size());
        assertTrue(stayer.teleports().get(0).getWorld().getName().equals("world_nether"));
    }

    @Test
    void moveAndDamageDoNotCancelOnceSearching() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 0
                """, null);
        CompletableFuture<Boolean> chunk = new CompletableFuture<>();
        harness.access.chunkAnswer = index -> chunk;
        FakePlayer player = harness.user("Alex");
        harness.controller.teleport(player.player(), "overworld");
        assertFalse(harness.controller.isWarmingUp(player.id()));
        assertEquals(1, harness.controller.activeAttempts());
        assertTrue(player.teleports().isEmpty());
        assertEquals(1, harness.access.chunkRequests.size(), "search started while the chunk loads asynchronously");
        assertTrue(player.takeMessages().isEmpty());

        Location from = player.player().getLocation();
        harness.controller.handleMove(player.player(), from, from.clone().add(50, 0, 0));
        harness.controller.handleDamage(player.player());
        assertEquals(1, harness.controller.activeAttempts(), "searching is not cancelled by move or damage");
        assertTrue(player.takeMessages().isEmpty());
        assertTrue(player.teleports().isEmpty());

        chunk.complete(true);
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(1, harness.access.findSpotCalls, "the column is scanned only after the chunk is ready");
        assertEquals(1, player.teleports().size());
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
    }

    // ---- landing search ----------------------------------------------------

    @Test
    void searchUsesCenterRadiusBoundsAndTeleportsToCenteredSpot() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 0
                  search-attempts: 10
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                    min-radius: 50
                    max-radius: 80
                    center-x: 1000
                    center-z: -2000
                """, null);
        harness.access.spotLookup = position -> Optional.of(new SafetyInspector.Spot(position[0], 70, position[1]));
        FakePlayer player = harness.user("Alex");
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(1, player.teleports().size(), "a safe spot was found on the first scan");
        assertEquals(1, harness.access.scans.size());
        int scanX = harness.access.scans.get(0)[0];
        int scanZ = harness.access.scans.get(0)[1];
        double distance = Math.hypot(scanX - 1000, scanZ + 2000);
        assertTrue(distance >= 50 - 1.5 && distance <= 80 + 1.5,
                "scan must sit in the configured annulus, distance was " + distance);
        assertEquals(1, harness.access.centerCalls);
        assertEquals(List.of("world"), harness.access.scannedWorlds);
        assertEquals(1, harness.access.runAtLocations.size());
        Location scanLocation = harness.access.runAtLocations.get(0);
        assertEquals("world", scanLocation.getWorld().getName());
        assertEquals(scanX, scanLocation.getBlockX());
        assertEquals(0, scanLocation.getBlockY());
        assertEquals(scanZ, scanLocation.getBlockZ());
        assertEquals(List.of("chunk", "runAt", "scan"), harness.access.events,
                "chunk load is requested before the region scan runs");
        assertTrue(harness.access.events.indexOf("runAt") < harness.access.events.indexOf("scan"));

        Location target = player.teleports().get(0);
        assertEquals("world", target.getWorld().getName());
        assertEquals(scanX + 0.5, target.getX(), 1e-9);
        assertEquals(70.0, target.getY());
        assertEquals(scanZ + 0.5, target.getZ(), 1e-9);
        assertEquals(90f, target.getYaw(), "yaw is kept from the player");
        assertEquals(10f, target.getPitch(), "pitch is kept from the player");
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());
    }

    @Test
    void searchFallsBackToWorldSpawnWhenNoCustomCenter() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 0
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                    min-radius: 100
                    max-radius: 1500
                """, null);
        World world = RtpTestSupport.world("world");
        harness.access.spawns.put("world", new Location(world, 300, 64, 400));
        FakePlayer player = harness.user("Alex");
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(1, harness.access.centerCalls);
        assertEquals(1, harness.access.scans.size());
        int scanX = harness.access.scans.get(0)[0];
        int scanZ = harness.access.scans.get(0)[1];
        double distance = Math.hypot(scanX - 300, scanZ - 400);
        assertTrue(distance >= 100 - 1.5 && distance <= 1500 + 1.5,
                "without center-x/center-z the world spawn is the center, distance was " + distance);
        assertEquals(1, player.teleports().size());
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
    }

    @Test
    void searchSkipsFailedChunksAndStopsAtAttemptCap() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 0
                  search-attempts: 3
                """, null);
        // Attempt 1 fails to load its chunk, attempt 2 reports not-ready, attempt 3 succeeds.
        harness.access.chunkAnswer = index -> switch (index) {
            case 0 -> CompletableFuture.failedFuture(new IllegalStateException("chunk load failed"));
            case 1 -> CompletableFuture.completedFuture(false);
            default -> CompletableFuture.completedFuture(true);
        };
        harness.access.spotLookup = position -> Optional.of(new SafetyInspector.Spot(position[0], 64, position[1]));
        FakePlayer lucky = harness.user("Lucky");
        harness.controller.teleport(lucky.player(), "overworld");
        assertEquals(3, harness.access.chunkRequests.size());
        assertEquals(1, harness.access.findSpotCalls, "only the ready chunk is scanned");
        assertEquals(1, lucky.teleports().size());
        assertEquals(List.of("Teleported to Overworld."), lucky.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());

        // When every chunk fails to load, the capped attempts still end with the no-safe-spot message.
        harness.access.chunkRequests.clear();
        harness.access.scans.clear();
        harness.access.chunkAnswer = index -> CompletableFuture.failedFuture(new IllegalStateException("down"));
        FakePlayer unlucky = harness.user("Unlucky");
        harness.controller.teleport(unlucky.player(), "overworld");
        assertEquals(3, harness.access.chunkRequests.size(), "capped at search-attempts");
        assertTrue(harness.access.scans.isEmpty());
        assertTrue(unlucky.teleports().isEmpty());
        assertEquals(List.of("Could not find a safe spot for Overworld after 3 attempts. Try again later."),
                unlucky.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());
    }

    @Test
    void searchRetriesUnsafeColumnsUpToTheCap() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 0
                  search-attempts: 5
                """, null);
        int[] calls = {0};
        harness.access.spotLookup = position -> {
            calls[0]++;
            if (calls[0] <= 3) {
                return Optional.empty();
            }
            return Optional.of(new SafetyInspector.Spot(position[0], 80, position[1]));
        };
        FakePlayer player = harness.user("Alex");
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(4, calls[0], "three unsafe columns then one safe column");
        assertEquals(4, harness.access.chunkRequests.size());
        assertEquals(4, harness.access.runAtLocations.size());
        assertEquals(1, player.teleports().size());
        assertEquals(80.0, player.teleports().get(0).getY());
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());

        // An inspector exception counts as an unsafe column and never breaks the attempt loop.
        harness.access.spotLookup = position -> {
            throw new IllegalStateException("column exploded");
        };
        harness.access.chunkRequests.clear();
        int findCallsBefore = harness.access.findSpotCalls;
        FakePlayer failing = harness.user("Failing");
        harness.controller.teleport(failing.player(), "overworld");
        assertEquals(5, harness.access.chunkRequests.size(), "cap reached even when scans throw");
        assertEquals(findCallsBefore + 5, harness.access.findSpotCalls);
        assertTrue(failing.teleports().isEmpty());
        assertEquals(List.of("Could not find a safe spot for Overworld after 5 attempts. Try again later."),
                failing.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());
    }

    @Test
    void worldMissingAndTeleportFailuresLeaveNoAttemptOrCooldown() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 300
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                  lost:
                    display-name: "&cLost"
                    world: missing
                    enabled: true
                    slot: 13
                """, null);
        FakePlayer player = harness.user("Alex");
        harness.controller.teleport(player.player(), "lost");
        assertEquals(List.of("Destination Lost points at world missing, which is not loaded."), player.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());
        assertTrue(harness.access.chunkRequests.isEmpty());
        assertEquals(0, harness.memoryStore.findCalls, "world check happens before any cooldown lookup");

        // teleportAsync completing with false -> failure message, no cooldown stored.
        player.teleportResult(CompletableFuture.completedFuture(false));
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not teleport to Overworld."), player.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(0, harness.memoryStore.setCalls, "no cooldown on a failed teleport");
        assertEquals(1, player.teleports().size());

        // teleportAsync failing exceptionally -> same clean failure.
        player.teleports().clear();
        player.teleportResult(CompletableFuture.failedFuture(new IllegalStateException("teleport broke")));
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not teleport to Overworld."), player.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(0, harness.memoryStore.setCalls);

        // A null future is treated like a refused teleport.
        player.teleports().clear();
        player.teleportResult(null);
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not teleport to Overworld."), player.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());

        // With a working teleport the same player succeeds and gets a cooldown row.
        player.teleports().clear();
        player.teleportResult(CompletableFuture.completedFuture(true));
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
        assertEquals(1, harness.memoryStore.setCalls);
    }

    @Test
    void onlyOneAttemptPerPlayerRunsAtATime() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                """, null);
        FakePlayer alex = harness.user("Alex");
        FakePlayer sam = harness.user("Sam");

        harness.controller.teleport(alex.player(), "overworld");
        alex.takeMessages();
        harness.controller.teleport(alex.player(), "overworld");
        assertEquals(List.of("You already have a teleport in progress."), alex.takeMessages());
        assertEquals(1, harness.warmup.scheduledCount(), "the second call must not start another countdown");
        assertEquals(1, harness.controller.activeAttempts());

        // Another player is independent.
        harness.controller.teleport(sam.player(), "nether");
        assertEquals(2, harness.controller.activeAttempts());
        assertEquals(2, harness.warmup.scheduledCount());
        assertEquals(List.of("Teleporting to Nether in 5s. Don't move!"), sam.takeMessages());

        finishWarmup(alex);
        assertEquals(1, alex.teleports().size());
        assertEquals(1, harness.controller.activeAttempts(), "Sam is still warming up");
        assertEquals(List.of("Teleported to Overworld."), alex.takeMessages());

        // Once done, Alex may teleport again; a pending search also blocks a second attempt.
        CompletableFuture<Boolean> chunk = new CompletableFuture<>();
        harness.access.chunkAnswer = index -> chunk;
        // Alex's fresh attempt first needs a warmup; finish it so it enters the search.
        harness.controller.teleport(alex.player(), "overworld");
        alex.takeMessages();
        alex.takeActionBars();
        finishWarmup(alex);
        assertEquals(List.of("Teleporting in 4s - don't move", "Teleporting in 3s - don't move",
                "Teleporting in 2s - don't move", "Teleporting in 1s - don't move"), alex.takeActionBars());
        assertEquals(2, harness.controller.activeAttempts(), "Alex is searching and Sam is warming up");
        harness.controller.teleport(alex.player(), "overworld");
        assertEquals(List.of("You already have a teleport in progress."), alex.takeMessages());
        assertTrue(alex.takeActionBars().isEmpty(), "no warmup action bar for the rejected call");
        assertTrue(alex.takeMessages().isEmpty());
        chunk.complete(true);
        assertEquals(2, alex.teleports().size(), "the pending search completes once its chunk is ready");
        assertEquals(1, harness.controller.activeAttempts(), "Sam is still counting down");

        finishWarmup(sam);
        assertEquals(1, sam.teleports().size());
        assertEquals(0, harness.controller.activeAttempts());
    }

    /** Drives only {@code player}'s pending warmup ticks until that player's countdown completes or cancels. */
    private void finishWarmup(FakePlayer player) {
        for (int guard = 0; guard < 100; guard++) {
            RtpTestSupport.FakeWarmupScheduler.Pending next = harness.warmup.all.stream()
                    .filter(p -> p.player == player.player() && !p.cancelled && !p.ran)
                    .findFirst().orElse(null);
            if (next == null) {
                return;
            }
            next.ran = true;
            next.task.run();
        }
        throw new AssertionError("warmup for " + player + " did not settle");
    }

    // ---- cooldowns ---------------------------------------------------------

    @Test
    void cooldownBlocksRepeatPerDestinationUntilExpiry() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 300
                """, null);
        FakePlayer player = harness.user("Alex");
        long start = harness.clock.get();

        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
        assertEquals(1, player.teleports().size());
        assertEquals(1, harness.memoryStore.setCalls);
        long expires = harness.memoryStore.rows.get(player.id() + "/overworld").expiresAt();
        assertEquals(start + 300_000L, expires);

        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("You must wait 5m before using Overworld again."), player.takeMessages());
        assertEquals(1, player.teleports().size(), "blocked by cooldown");

        harness.clock.set(start + 299_000L);
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("You must wait 1s before using Overworld again."), player.takeMessages());
        assertEquals(1, player.teleports().size());

        // Another destination and another player are independent.
        harness.controller.teleport(player.player(), "nether");
        assertEquals(List.of("Teleported to Nether."), player.takeMessages());
        assertEquals(2, player.teleports().size());
        FakePlayer sam = harness.user("Sam");
        harness.controller.teleport(sam.player(), "overworld");
        assertEquals(List.of("Teleported to Overworld."), sam.takeMessages());

        // At the exact expiry instant the destination becomes usable again.
        harness.clock.set(expires);
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
        assertEquals(3, player.teleports().size());
        assertEquals(expires + 300_000L, harness.memoryStore.rows.get(player.id() + "/overworld").expiresAt());
        assertEquals(start + 299_000L + 300_000L, harness.memoryStore.rows.get(player.id() + "/nether").expiresAt(),
                "the other destination row keeps its own expiry");
    }

    @Test
    void perDestinationCooldownOverridesAndBypassPermission() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 300
                destinations:
                  short:
                    display-name: "Short"
                    world: world
                    enabled: true
                    slot: 11
                    cooldown-seconds: 30
                  instant:
                    display-name: "Instant"
                    world: world
                    enabled: true
                    slot: 12
                    cooldown-seconds: 0
                  inherit:
                    display-name: "Inherit"
                    world: world
                    enabled: true
                    slot: 13
                """, null);
        FakePlayer player = harness.user("Alex");
        long start = harness.clock.get();

        harness.controller.teleport(player.player(), "short");
        assertEquals(start + 30_000L, harness.memoryStore.rows.get(player.id() + "/short").expiresAt());
        assertEquals(List.of("Teleported to Short."), player.takeMessages());
        harness.controller.teleport(player.player(), "short");
        assertEquals(List.of("You must wait 30s before using Short again."), player.takeMessages());
        harness.controller.teleport(player.player(), "inherit");
        assertEquals(start + 300_000L, harness.memoryStore.rows.get(player.id() + "/inherit").expiresAt());
        assertEquals(List.of("Teleported to Inherit."), player.takeMessages());
        harness.controller.teleport(player.player(), "inherit");
        assertEquals(List.of("You must wait 5m before using Inherit again."), player.takeMessages());

        // cooldown-seconds 0 never blocks, never stores a row and never even reads the store.
        int findBefore = harness.memoryStore.findCalls;
        int setBefore = harness.memoryStore.setCalls;
        harness.controller.teleport(player.player(), "instant");
        assertEquals(List.of("Teleported to Instant."), player.takeMessages());
        harness.controller.teleport(player.player(), "instant");
        assertEquals(List.of("Teleported to Instant."), player.takeMessages());
        assertEquals(findBefore, harness.memoryStore.findCalls, "zero cooldown skips the lookup");
        assertEquals(setBefore, harness.memoryStore.setCalls, "zero cooldown stores nothing");

        // Bypassing the cooldown ignores an active row and stores no new one.
        FakePlayer vip = harness.user("Vip", PERM_BYPASS_COOLDOWN);
        harness.memoryStore.put(vip.id(), "short", "Vip", harness.clock.get() + 10_000L);
        int vipFindBefore = harness.memoryStore.findCalls;
        harness.controller.teleport(vip.player(), "short");
        assertEquals(List.of("Teleported to Short."), vip.takeMessages());
        harness.controller.teleport(vip.player(), "short");
        assertEquals(List.of("Teleported to Short."), vip.takeMessages());
        assertEquals(2, vip.teleports().size());
        assertEquals(vipFindBefore, harness.memoryStore.findCalls, "bypass skips the cooldown lookup");
        assertEquals(setBefore, harness.memoryStore.setCalls, "bypass stores no cooldown row");
    }

    @Test
    void cooldownPersistsThroughRealSqliteAndAFreshController() throws Exception {
        TestScheduler scheduler = new TestScheduler();
        DatabaseService database = new DatabaseService(dir.resolve("db"), RtpTestSupport.LOGGER,
                DatabaseConfig.defaults(), scheduler);
        database.start();
        try {
            RtpStore store = new RtpStore(database);
            store.ready().get(5, TimeUnit.SECONDS);
            harness = new Harness(dir);
            harness.start("""
                    enabled: true
                    settings:
                      warmup-seconds: 0
                      default-cooldown-seconds: 300
                    """, null, store);
            FakePlayer player = harness.user("Alex");
            long first = harness.clock.get();

            harness.controller.teleport(player.player(), "overworld");
            assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
            Long persisted = database.queryOne(
                    "SELECT expires_at FROM sparklee_rtp_cooldowns WHERE player = ? AND destination = ?",
                    row -> row.getLong(1), player.id().toString(), "overworld").get(5, TimeUnit.SECONDS).orElse(null);
            assertEquals(first + 300_000L, persisted, "cooldown row is stored in SQLite");
            String name = database.queryOne(
                    "SELECT player_name FROM sparklee_rtp_cooldowns WHERE player = ? AND destination = ?",
                    row -> row.getString(1), player.id().toString(), "overworld").get(5, TimeUnit.SECONDS).orElse(null);
            assertEquals("Alex", name);

            // A fresh controller has an empty memory map, exactly like after a restart.
            harness.controller = harness.build(harness.adminStore, store);
            assertFalse(harness.controller.isWarmingUp(player.id()));
            harness.controller.teleport(player.player(), "overworld");
            assertEquals(List.of("You must wait 5m before using Overworld again."), player.takeMessages());
            assertEquals(1, player.teleports().size(), "the database row blocks the repeat after a restart");

            // Opening the menu reads the persisted cooldown too.
            harness.controller.openMenu(player.player());
            HarnessMenu menu = lastMenu();
            assertEquals(300_000L, menu.model().cooldownLeftMillis().get("overworld"));
            assertEquals(0L, menu.model().cooldownLeftMillis().get("nether"));

            // Once expired the row no longer blocks and a new expiry replaces it.
            harness.clock.set(first + 300_000L);
            harness.controller.teleport(player.player(), "overworld");
            assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
            assertEquals(2, player.teleports().size());
            Long updated = database.queryOne(
                    "SELECT expires_at FROM sparklee_rtp_cooldowns WHERE player = ? AND destination = ?",
                    row -> row.getLong(1), player.id().toString(), "overworld").get(5, TimeUnit.SECONDS).orElse(null);
            assertEquals(first + 600_000L, updated);
            Integer rows = database.queryOne("SELECT COUNT(*) FROM sparklee_rtp_cooldowns", row -> row.getInt(1))
                    .get(5, TimeUnit.SECONDS).orElse(-1);
            assertEquals(1, rows, "the cooldown row is updated in place");
            assertEquals(first + 600_000L,
                    store.findForPlayer(player.id()).get(5, TimeUnit.SECONDS).get("overworld"));
        } finally {
            database.close();
        }
    }

    @Test
    void cooldownDatabaseFailuresAreReportedAndMemoryKeepsEnforcing() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 300
                """, null);
        FakePlayer player = harness.user("Alex");

        // A failed lookup refuses the teleport, does not charge and does not start a search.
        harness.memoryStore.failFind = true;
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not read your cooldowns right now. Please try again in a moment."),
                player.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());
        assertTrue(player.teleports().isEmpty());
        assertEquals(0, harness.memoryStore.setCalls);
        assertTrue(harness.access.chunkRequests.isEmpty());

        // A failed menu lookup reports the same error instead of opening an empty chest.
        harness.controller.openMenu(player.player());
        assertEquals(List.of("Could not read your cooldowns right now. Please try again in a moment."),
                player.takeMessages());
        assertEquals(0, harness.view.openings.size());

        harness.memoryStore.failFind = false;
        harness.controller.openMenu(player.player());
        assertEquals(1, harness.view.openings.size(), "the menu opens once lookups work again");
        player.takeMessages();

        // A failed cooldown write still teleports and the cooldown stays enforced in memory.
        harness.memoryStore.failSet = true;
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Teleported to Overworld."), player.takeMessages());
        assertEquals(1, player.teleports().size());
        assertEquals(1, harness.memoryStore.setCalls);
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("You must wait 5m before using Overworld again."), player.takeMessages());
        assertEquals(1, player.teleports().size(), "memory enforces the cooldown after a failed write");
        harness.memoryStore.failSet = false;

        // A memory entry is merged with (and outlives) the database row.
        FakePlayer sam = harness.user("Sam");
        long now = harness.clock.get();
        harness.memoryStore.put(sam.id(), "overworld", "Sam", now + 10_000L);
        harness.controller.teleport(sam.player(), "overworld");
        assertEquals(List.of("You must wait 10s before using Overworld again."), sam.takeMessages());
        harness.memoryStore.rows.remove(sam.id() + "/overworld");
        harness.clock.set(now + 3_000L);
        harness.controller.teleport(sam.player(), "overworld");
        assertEquals(List.of("You must wait 7s before using Overworld again."), sam.takeMessages());
        assertTrue(sam.teleports().isEmpty());
        harness.clock.set(now + 10_000L);
        harness.controller.teleport(sam.player(), "overworld");
        assertEquals(List.of("Teleported to Overworld."), sam.takeMessages());
        assertEquals(1, sam.teleports().size());
    }

    // ---- costs and refunds -------------------------------------------------

    private static final String COST_CONFIG = """
            enabled: true
            settings:
              warmup-seconds: 5
              default-cooldown-seconds: 0
              move-tolerance: 0.5
            destinations:
              overworld:
                display-name: "Overworld"
                world: world
                enabled: true
                slot: 11
                cost: 25.0
              nether:
                display-name: "Nether"
                world: world_nether
                enabled: true
                slot: 13
                cost: 25.0
              end:
                display-name: "End"
                world: world_the_end
                enabled: true
                slot: 15
              free:
                display-name: "Free"
                world: world
                enabled: true
                slot: 14
                warmup-seconds: 0
            """;

    @Test
    void costIsChargedBeforeWarmupAndRefundedExactlyOnceOnEveryCancellation() throws Exception {
        FakeEconomy provider = new FakeEconomy().balance(100);
        harness = new Harness(dir);
        harness.start(COST_CONFIG, EconomyServiceLike.of(provider));
        FakePlayer player = harness.user("Alex");

        harness.controller.teleport(player.player(), "overworld");
        assertEquals(1, provider.withdrawCalls, "cost is taken before the countdown starts");
        assertEquals(25.0, provider.withdrawnTotal);
        assertEquals(75.0, provider.balanceValue);
        assertEquals(0, provider.depositCalls, "nothing is refunded while the teleport is in progress");
        assertTrue(harness.controller.isWarmingUp(player.id()));
        assertEquals(List.of("Teleporting to Overworld in 5s. Don't move!"), player.takeMessages());

        // Cancel by moving.
        Location from = player.player().getLocation();
        harness.controller.handleMove(player.player(), from, from.clone().add(5, 0, 0));
        assertEquals(List.of("Teleport cancelled because you moved."), player.takeMessages());
        assertEquals(1, provider.depositCalls);
        assertEquals(25.0, provider.depositedTotal);
        assertEquals(100.0, provider.balanceValue);
        assertEquals(0, harness.controller.activeAttempts());
        // Duplicate cancels never refund twice.
        harness.controller.handleMove(player.player(), from, from.clone().add(5, 0, 0));
        harness.controller.handleDamage(player.player());
        assertEquals(1, provider.depositCalls);

        // Cancel by damage.
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(75.0, provider.balanceValue);
        assertEquals(List.of("Teleporting to Overworld in 5s. Don't move!"), player.takeMessages());
        harness.controller.handleDamage(player.player());
        assertEquals(List.of("Teleport cancelled because you took damage."), player.takeMessages());
        assertEquals(2, provider.depositCalls);
        assertEquals(100.0, provider.balanceValue);

        // Retired by the scheduler.
        harness.controller.teleport(player.player(), "overworld");
        player.takeMessages();
        harness.warmup.fireRetired();
        assertEquals(3, provider.depositCalls);
        assertEquals(100.0, provider.balanceValue);
        assertTrue(player.takeMessages().isEmpty(), "retiring is silent");

        // Quitting.
        harness.controller.teleport(player.player(), "overworld");
        player.takeMessages();
        harness.controller.handleQuit(player.player());
        assertEquals(4, provider.depositCalls);
        assertEquals(100.0, provider.balanceValue);
        assertTrue(player.takeMessages().isEmpty(), "quitting is silent");
        assertEquals(0, harness.controller.activeAttempts());

        // Module disable refunds everything still in flight.
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(75.0, provider.balanceValue);
        player.takeMessages();
        harness.controller.deactivate();
        assertEquals(5, provider.depositCalls);
        assertEquals(100.0, provider.balanceValue);
        assertEquals(0, harness.controller.activeAttempts());
        assertTrue(player.teleports().isEmpty(), "no cancellation ever teleported");
        assertEquals(5, provider.withdrawCalls);
    }

    @Test
    void costIsChargedOnceOnSuccessWithMessageAndBypassSkipsIt() throws Exception {
        FakeEconomy provider = new FakeEconomy().balance(100);
        harness = new Harness(dir);
        harness.start(COST_CONFIG.replace("warmup-seconds: 5", "warmup-seconds: 0"), EconomyServiceLike.of(provider));
        FakePlayer player = harness.user("Alex");

        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Teleported to Overworld.", "Charged $25.00 for this teleport."),
                player.takeMessages());
        assertEquals(1, provider.withdrawCalls);
        assertEquals(25.0, provider.withdrawnTotal);
        assertEquals(0, provider.depositCalls, "successful teleports are never refunded");
        assertEquals(75.0, provider.balanceValue);
        assertEquals(1, player.teleports().size());

        // Bypassing the cost skips both the charge and the charged message.
        FakePlayer vip = harness.user("Vip", PERM_BYPASS_COST);
        harness.controller.teleport(vip.player(), "nether");
        assertEquals(List.of("Teleported to Nether."), vip.takeMessages());
        assertEquals(1, provider.withdrawCalls, "no withdrawal for the bypassing player");
        assertEquals(0, provider.depositCalls);

        // A destination with cost 0 never touches the economy.
        provider.balanceCalls = 0;
        harness.controller.teleport(vip.player(), "free");
        assertEquals(List.of("Teleported to Free."), vip.takeMessages());
        assertEquals(0, provider.balanceCalls);
        assertEquals(1, provider.withdrawCalls);
        assertEquals(0, provider.depositCalls);
    }

    @Test
    void insufficientFundsAndPaymentFailuresNeverTeleportOrCharge() throws Exception {
        FakeEconomy provider = new FakeEconomy().balance(10);
        harness = new Harness(dir);
        harness.start(COST_CONFIG.replace("warmup-seconds: 5", "warmup-seconds: 0"), EconomyServiceLike.of(provider));
        FakePlayer player = harness.user("Alex");

        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Destination Overworld costs $25.00 but you only have $10.00."),
                player.takeMessages());
        assertEquals(0, provider.withdrawCalls);
        assertEquals(10.0, provider.balanceValue);
        assertEquals(0, harness.controller.activeAttempts());
        assertTrue(player.teleports().isEmpty());

        // Balance backend failure.
        provider.failBalance = true;
        provider.balanceValue = 100;
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not charge the teleport cost. You were not charged."), player.takeMessages());
        assertEquals(0, provider.withdrawCalls);
        provider.failBalance = false;

        // Withdraw throwing.
        provider.failWithdraw = true;
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not charge the teleport cost. You were not charged."), player.takeMessages());
        assertEquals(0, provider.depositCalls, "an unpaid attempt is never refunded");
        provider.failWithdraw = false;

        // Withdraw returning false.
        provider.returnFalseWithdraw = true;
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not charge the teleport cost. You were not charged."), player.takeMessages());
        assertEquals(0, provider.depositCalls);
        provider.returnFalseWithdraw = false;
        assertTrue(player.teleports().isEmpty());
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(0, harness.memoryStore.setCalls);

        // Exactly enough money succeeds and charges once.
        provider.balanceValue = 25;
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Teleported to Overworld.", "Charged $25.00 for this teleport."),
                player.takeMessages());
        assertEquals(0.0, provider.balanceValue);
        assertEquals(3, provider.withdrawCalls, "two failed attempts plus the successful one");
    }

    @Test
    void costWithoutProviderIsRefusedBeforeAnyCooldownLookup() throws Exception {
        FakeEconomy provider = new FakeEconomy().balance(100);
        harness = new Harness(dir);
        harness.start(COST_CONFIG.replace("warmup-seconds: 5", "warmup-seconds: 0"),
                EconomyServiceLike.of(provider));
        FakePlayer player = harness.user("Alex");
        harness.economy.service().clear(provider);

        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Destination Overworld costs 25.00 but no economy provider is available."),
                player.takeMessages());
        assertEquals(0, harness.memoryStore.findCalls);
        assertEquals(0, provider.balanceCalls);
        assertEquals(0, provider.withdrawCalls);
        assertTrue(player.teleports().isEmpty());
        assertEquals(0, harness.controller.activeAttempts());

        // Free destinations keep working without a provider.
        harness.controller.teleport(player.player(), "free");
        assertEquals(List.of("Teleported to Free."), player.takeMessages());
        assertEquals(1, player.teleports().size());
    }

    @Test
    void costIsRefundedOnSearchAndTeleportFailuresAndFailedRefundsNotify() throws Exception {
        FakeEconomy provider = new FakeEconomy().balance(100);
        // Search cap of 2 so the no-safe-spot path needs only two attempts.
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                  default-cooldown-seconds: 300
                  search-attempts: 2
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                    cost: 25.0
                """, EconomyServiceLike.of(provider));
        FakePlayer player = harness.user("Alex");

        // No safe spot: cost comes back and no cooldown is stored.
        harness.access.spotLookup = position -> Optional.empty();
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not find a safe spot for Overworld after 2 attempts. Try again later."),
                player.takeMessages());
        assertEquals(2, harness.access.chunkRequests.size());
        assertEquals(1, provider.withdrawCalls);
        assertEquals(1, provider.depositCalls);
        assertEquals(100.0, provider.balanceValue);
        assertEquals(0, harness.memoryStore.setCalls, "failed search stores no cooldown");
        assertEquals(0, harness.controller.activeAttempts());

        // Teleport refused (completed false): cost comes back.
        harness.access.spotLookup = position -> Optional.of(new SafetyInspector.Spot(position[0], 64, position[1]));
        player.teleportResult(CompletableFuture.completedFuture(false));
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not teleport to Overworld."), player.takeMessages());
        assertEquals(2, provider.withdrawCalls);
        assertEquals(2, provider.depositCalls);
        assertEquals(100.0, provider.balanceValue);
        assertEquals(0, harness.memoryStore.setCalls);

        // Teleport throwing: cost comes back.
        player.teleportResult(CompletableFuture.failedFuture(new IllegalStateException("boom")));
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not teleport to Overworld."), player.takeMessages());
        assertEquals(3, provider.withdrawCalls);
        assertEquals(3, provider.depositCalls);
        assertEquals(100.0, provider.balanceValue);

        // Refund backend throwing: the player is told, nothing is refunded twice.
        player.teleportResult(CompletableFuture.completedFuture(false));
        provider.failDeposit = true;
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not teleport to Overworld.",
                "Your teleport cost could not be refunded automatically. Please contact an administrator."),
                player.takeMessages());
        assertEquals(4, provider.depositCalls);
        assertEquals(75.0, provider.balanceValue);
        provider.failDeposit = false;

        // Refund returning false is reported the same way.
        provider.returnFalseDeposit = true;
        harness.controller.teleport(player.player(), "overworld");
        assertEquals(List.of("Could not teleport to Overworld.",
                "Your teleport cost could not be refunded automatically. Please contact an administrator."),
                player.takeMessages());
        assertEquals(5, provider.depositCalls);
        provider.returnFalseDeposit = false;
    }

    @Test
    void refundWhenProviderVanishesDuringWarmupIsReported() throws Exception {
        FakeEconomy provider = new FakeEconomy().balance(100);
        harness = new Harness(dir);
        harness.start(COST_CONFIG, EconomyServiceLike.of(provider));
        FakePlayer player = harness.user("Alex");

        harness.controller.teleport(player.player(), "overworld");
        assertEquals(75.0, provider.balanceValue);
        player.takeMessages();
        harness.economy.service().clear(provider);

        harness.controller.handleDamage(player.player());
        assertEquals(List.of("Teleport cancelled because you took damage.",
                "Your teleport cost could not be refunded automatically. Please contact an administrator."),
                player.takeMessages());
        assertEquals(0, provider.depositCalls, "no provider is left to receive the refund");
        assertEquals(0, harness.controller.activeAttempts());
    }

    // ---- /adminrtp edits with instant save --------------------------------

    @Test
    void adminEditSavesToggleRangesAndCooldownInstantlyToDisk() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        harness.controller = harness.build(fileStore(harness), harness.store);
        RtpConfig original = harness.state().config();
        FakePlayer admin = harness.admin("Op");

        harness.controller.openAdmin(admin.player());
        HarnessMenu list = lastMenu();
        assertEquals(Type.ADMIN_LIST, list.model().type());
        harness.controller.handleClick(admin.player(), list.holder(), 11, LEFT);
        HarnessMenu edit = lastMenu();
        assertEquals(Type.ADMIN_EDIT, edit.model().type());
        assertEquals("overworld", edit.model().destinationId());

        // Toggle the destination off: saved to disk, state swapped, edit screen reopened.
        harness.controller.handleClick(admin.player(), edit.holder(), 10, LEFT);
        assertEquals(1, harness.adminStore.writes.size());
        assertEquals(1, harness.adminStore.refreshes);
        assertFalse(harness.adminStore.writes.get(0).enabled());
        assertEquals(List.of("Saved settings for Overworld."), admin.takeMessages());
        RtpState toggled = harness.state();
        assertFalse(toggled.config().destinations().get("overworld").enabled());
        assertTrue(harness.state().config().destinations().get("overworld").icon()
                .equals(original.destinations().get("overworld").icon()), "icon is untouched");
        RtpConfig onDisk = RtpConfig.loadOrCreate(harness.configFile());
        assertFalse(onDisk.destinations().get("overworld").enabled());
        assertEquals(original.destinations().get("nether"), onDisk.destinations().get("nether"));
        assertEquals(original.destinations().get("end"), onDisk.destinations().get("end"));
        assertEquals(original.settings(), onDisk.settings());
        String savedText = Files.readString(harness.configFile(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(savedText.contains("# menu defaults:"), "appended section markers survive admin saves");
        assertTrue(savedText.contains("# admin-menu defaults:"));
        assertTrue(savedText.contains("# destinations defaults:"), "the destination block keeps its marker");
        assertFalse(savedText.contains("# settings defaults:"), "the existing settings block was not appended again");
        assertTrue(savedText.contains("warmup-seconds: 0"), "the existing settings block survives admin saves");
        assertTrue(savedText.contains("enabled: true"), "the core toggle survives admin saves");
        assertTrue(savedText.contains("world_nether"), "other destinations survive admin saves");
        HarnessMenu reopened = lastMenu();
        assertEquals(Type.ADMIN_EDIT, reopened.model().type());
        assertEquals("overworld", reopened.model().destinationId());
        assertEquals(Material.GRAY_DYE,
                RtpMenuRenderer.render(toggled, reopened.model(), reopened.model().entryAt(10), admin.player())
                        .material());
        assertEquals("Enabled: Disabled",
                plain(RtpMenuRenderer.render(toggled, reopened.model(), reopened.model().entryAt(10), admin.player())
                        .name()));

        // Toggle back on from the reopened screen.
        harness.controller.handleClick(admin.player(), reopened.holder(), 10, LEFT);
        assertEquals(List.of("Saved settings for Overworld."), admin.takeMessages());
        assertEquals(2, harness.adminStore.writes.size());
        assertEquals(2, harness.adminStore.refreshes);
        assertTrue(dest("overworld").enabled());
        assertTrue(RtpConfig.loadOrCreate(harness.configFile()).destinations().get("overworld").enabled());
        // The edit screen placeholder is substituted with the live destination name.
        assertEquals("RTP settings: Overworld",
                plain(RtpMenuRenderer.title(harness.state(), lastMenu().model(), admin.player())));
        assertEquals(Material.LIME_DYE,
                RtpMenuRenderer.render(harness.state(), lastMenu().model(), lastMenu().model().entryAt(10),
                        admin.player()).material());

        // Min radius: 100 -> 0 (clamped) -> 0 -> 100 -> 200 -> 100.
        clickSaves(admin, 11, LEFT);
        assertEquals(0, dest("overworld").minRadius());
        clickSaves(admin, 11, LEFT);
        assertEquals(0, dest("overworld").minRadius(), "min radius never goes below zero");
        clickSaves(admin, 11, RIGHT);
        assertEquals(100, dest("overworld").minRadius());
        clickSaves(admin, 11, RIGHT);
        assertEquals(200, dest("overworld").minRadius());
        clickSaves(admin, 11, LEFT);
        assertEquals(100, dest("overworld").minRadius());
        assertEquals(100, RtpConfig.loadOrCreate(harness.configFile()).destinations().get("overworld").minRadius());

        // Max radius: 1500 -> 1400 -> 1500 -> 1600 -> 1500 -> 1600.
        clickSaves(admin, 12, LEFT);
        assertEquals(1400, dest("overworld").maxRadius());
        clickSaves(admin, 12, RIGHT);
        assertEquals(1500, dest("overworld").maxRadius());
        clickSaves(admin, 12, RIGHT);
        assertEquals(1600, dest("overworld").maxRadius());
        assertEquals(1600, RtpConfig.loadOrCreate(harness.configFile()).destinations().get("overworld").maxRadius());

        // Cooldown: -1 inherits 300, stepping writes the absolute value; floor is zero and the cap holds.
        assertEquals(-1, dest("overworld").cooldownSeconds());
        clickSaves(admin, 13, LEFT);
        assertEquals(270, dest("overworld").cooldownSeconds());
        assertEquals(270, RtpConfig.loadOrCreate(harness.configFile()).destinations().get("overworld")
                .cooldownSeconds());
        clickSaves(admin, 13, RIGHT);
        assertEquals(300, dest("overworld").cooldownSeconds());
        for (int i = 0; i < 10; i++) {
            clickSaves(admin, 13, LEFT);
        }
        assertEquals(0, dest("overworld").cooldownSeconds());
        clickSaves(admin, 13, LEFT);
        assertEquals(0, dest("overworld").cooldownSeconds(), "cooldown never goes below zero");
        clickSaves(admin, 13, RIGHT);
        assertEquals(30, dest("overworld").cooldownSeconds());

        RtpConfig finalConfig = RtpConfig.loadOrCreate(harness.configFile());
        Destination finalOverworld = finalConfig.destinations().get("overworld");
        assertTrue(finalOverworld.enabled());
        assertEquals(100, finalOverworld.minRadius());
        assertEquals(1600, finalOverworld.maxRadius());
        assertEquals(30, finalOverworld.cooldownSeconds());
        assertEquals(original.destinations().get("nether"), finalConfig.destinations().get("nether"));
        assertEquals(original.destinations().get("end"), finalConfig.destinations().get("end"));

        // Fillers save nothing; Back returns to the list without saving.
        int writesAfterEdits = harness.adminStore.writes.size();
        int openingsAfterEdits = harness.view.openings.size();
        admin.takeMessages();
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 0, LEFT);
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 21, LEFT);
        assertEquals(writesAfterEdits, harness.adminStore.writes.size());
        assertEquals(openingsAfterEdits, harness.view.openings.size());
        assertTrue(admin.takeMessages().isEmpty());

        harness.controller.handleClick(admin.player(), lastMenu().holder(), 22, LEFT);
        assertEquals(Type.ADMIN_LIST, lastMenu().model().type());
        assertEquals(writesAfterEdits, harness.adminStore.writes.size());
        assertEquals(openingsAfterEdits + 1, harness.view.openings.size());

        // Non-admins cannot change anything through the admin screens either.
        FakePlayer guest = harness.user("Guest");
        int writesBeforeGuest = harness.adminStore.writes.size();
        int openingsBeforeGuest = harness.view.openings.size();
        RtpMenuHolder guestHolder = lastMenu().holder();
        harness.controller.handleClick(guest.player(), guestHolder, 11, LEFT);
        assertEquals(List.of("You don't have permission to do that."), guest.takeMessages());
        assertEquals(writesBeforeGuest, harness.adminStore.writes.size());
        assertEquals(openingsBeforeGuest, harness.view.openings.size());
    }

    private void clickSaves(FakePlayer admin, int slot, ClickType click) {
        HarnessMenu menu = lastMenu();
        assertEquals(Type.ADMIN_EDIT, menu.model().type(), "expected the edit screen to be open");
        int writesBefore = harness.adminStore.writes.size();
        int refreshesBefore = harness.adminStore.refreshes;
        harness.controller.handleClick(admin.player(), menu.holder(), slot, click);
        assertEquals(writesBefore + 1, harness.adminStore.writes.size(),
                "click on slot " + slot + " must save exactly once");
        assertEquals(refreshesBefore + 1, harness.adminStore.refreshes,
                "each save rebuilds the config and swaps the state");
        assertEquals(List.of("Saved settings for Overworld."), admin.takeMessages());
        assertEquals(Type.ADMIN_EDIT, lastMenu().model().type(), "the edit screen is reopened after saving");
    }

    private Destination dest(String id) {
        return harness.state().config().destinations().get(id);
    }

    @Test
    void adminStepperRejectsOutOfRangeValuesAndClampsAtBounds() throws Exception {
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
                    min-radius: 1450
                    max-radius: 1500
                  tiny:
                    display-name: "Tiny"
                    world: world
                    enabled: true
                    slot: 12
                    min-radius: 50
                    max-radius: 1500
                    cooldown-seconds: 0
                  huge:
                    display-name: "Huge"
                    world: world
                    enabled: true
                    slot: 13
                    min-radius: 0
                    max-radius: 30000000
                    cooldown-seconds: 2592000
                """, null);
        harness.controller = harness.build(fileStore(harness), harness.store);
        RtpState before = harness.state();
        FakePlayer admin = harness.admin("Op");
        harness.controller.openAdmin(admin.player());

        // Min would exceed max: refused with the bound in the message, nothing saved.
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        assertEquals(Type.ADMIN_EDIT, lastMenu().model().type());
        assertEquals("overworld", lastMenu().model().destinationId());
        int openings = harness.view.openings.size();
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, RIGHT);
        assertEquals(List.of("Min radius cannot be larger than max radius (1500)."), admin.takeMessages());
        assertEquals(0, harness.adminStore.writes.size());
        assertEquals(0, harness.adminStore.refreshes);
        assertEquals(openings, harness.view.openings.size(), "an invalid step does not reopen the screen");
        assertEquals(1450, dest("overworld").minRadius());
        assertSame(before, harness.state());

        // Max would drop below min: refused with the bound in the message, nothing saved.
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 12, LEFT);
        assertEquals(List.of("Max radius cannot be smaller than min radius (1450)."), admin.takeMessages());
        assertEquals(0, harness.adminStore.writes.size());
        assertEquals(1500, dest("overworld").maxRadius());
        assertSame(before, harness.state());

        // Lower min to 1350 (allowed) then max to 1400 (allowed), proving the bounds are live.
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        assertEquals(List.of("Saved settings for Overworld."), admin.takeMessages());
        assertEquals(1350, dest("overworld").minRadius());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        admin.takeMessages();
        assertEquals(1250, dest("overworld").minRadius());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        admin.takeMessages();
        assertEquals(1150, dest("overworld").minRadius());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 12, LEFT);
        admin.takeMessages();
        assertEquals(1400, dest("overworld").maxRadius());
        assertEquals(4, harness.adminStore.writes.size());

        // Tiny: min clamps at 0 instead of going negative; cooldown 0 cannot go negative either.
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 22, LEFT);
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 12, LEFT);
        assertEquals("tiny", lastMenu().model().destinationId());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        assertEquals(List.of("Saved settings for Tiny."), admin.takeMessages());
        assertEquals(0, dest("tiny").minRadius(), "50 - 100 clamps to zero");
        assertEquals(0, RtpConfig.loadOrCreate(harness.configFile()).destinations().get("tiny").minRadius());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 13, LEFT);
        assertEquals(List.of("Saved settings for Tiny."), admin.takeMessages());
        assertEquals(0, dest("tiny").cooldownSeconds());
        assertEquals(0, RtpConfig.loadOrCreate(harness.configFile()).destinations().get("tiny").cooldownSeconds());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 12, LEFT);
        assertEquals(List.of("Saved settings for Tiny."), admin.takeMessages());
        assertEquals(1400, dest("tiny").maxRadius(), "1500 - 100 stays above min 0");

        // Huge: the upper caps hold for max radius and cooldown; min radius floors at zero.
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 22, LEFT);
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 13, LEFT);
        assertEquals("huge", lastMenu().model().destinationId());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 12, RIGHT);
        assertEquals(List.of("Saved settings for Huge."), admin.takeMessages());
        assertEquals(30_000_000, dest("huge").maxRadius(), "max radius clamps to the supported maximum");
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 13, RIGHT);
        assertEquals(List.of("Saved settings for Huge."), admin.takeMessages());
        assertEquals(2_592_000, dest("huge").cooldownSeconds(), "cooldown clamps to the supported maximum");
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        assertEquals(List.of("Saved settings for Huge."), admin.takeMessages());
        assertEquals(0, dest("huge").minRadius(), "min radius floors at zero");

        RtpConfig onDisk = RtpConfig.loadOrCreate(harness.configFile());
        assertEquals(1150, onDisk.destinations().get("overworld").minRadius());
        assertEquals(1400, onDisk.destinations().get("overworld").maxRadius());
        assertEquals(0, onDisk.destinations().get("tiny").minRadius());
        assertEquals(1400, onDisk.destinations().get("tiny").maxRadius());
        assertEquals(0, onDisk.destinations().get("tiny").cooldownSeconds());
        assertEquals(0, onDisk.destinations().get("huge").minRadius());
        assertEquals(30_000_000, onDisk.destinations().get("huge").maxRadius());
        assertEquals(2_592_000, onDisk.destinations().get("huge").cooldownSeconds());
        assertEquals(10, harness.adminStore.writes.size(), "two rejected steps never reached the disk");
        assertEquals(10, harness.adminStore.refreshes);
    }

    @Test
    void adminWriteAndRefreshFailuresKeepOldStateAndExplainWhy() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        harness.controller = harness.build(fileStore(harness), harness.store);
        RtpState before = harness.state();
        FakePlayer admin = harness.admin("Op");
        harness.controller.openAdmin(admin.player());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        assertEquals(Type.ADMIN_EDIT, lastMenu().model().type());

        // Disk write failure: old state kept, nothing applied, reason shown, screen reopened from old state.
        harness.adminStore.failWrite = true;
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 10, LEFT);
        assertEquals(1, harness.adminStore.writes.size());
        assertEquals(0, harness.adminStore.refreshes, "refresh only runs after a successful write");
        assertEquals(List.of("Could not save settings: disk full"), admin.takeMessages());
        assertSame(before, harness.state(), "state reference is untouched when the write fails");
        assertTrue(dest("overworld").enabled());
        assertTrue(RtpConfig.loadOrCreate(harness.configFile()).destinations().get("overworld").enabled());
        assertEquals(Type.ADMIN_EDIT, lastMenu().model().type());
        assertEquals(Material.LIME_DYE,
                RtpMenuRenderer.render(harness.state(), lastMenu().model(), lastMenu().model().entryAt(10),
                        admin.player()).material());
        harness.adminStore.failWrite = false;

        // Write succeeds but rebuilding/validating the config fails: old state stays active.
        harness.adminStore.failRefresh = true;
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 10, LEFT);
        assertEquals(2, harness.adminStore.writes.size());
        assertEquals(1, harness.adminStore.refreshes);
        assertEquals(List.of("Could not save settings: bad config"), admin.takeMessages());
        assertSame(before, harness.state(), "state reference is untouched when the refresh fails");
        assertTrue(dest("overworld").enabled(), "old state still serves the enabled destination");
        assertFalse(RtpConfig.loadOrCreate(harness.configFile()).destinations().get("overworld").enabled(),
                "the file itself was written before the refresh failed");
        assertEquals(Material.LIME_DYE,
                RtpMenuRenderer.render(harness.state(), lastMenu().model(), lastMenu().model().entryAt(10),
                        admin.player()).material(), "the reopened screen renders the old state");
        harness.adminStore.failRefresh = false;

        // A store that throws while starting the write is reported the same way.
        RtpState second = harness.refreshState();
        RtpAdminStore throwing = new RtpAdminStore() {
            @Override
            public CompletableFuture<Void> write(Destination updated) {
                throw new IllegalStateException("sync write boom");
            }

            @Override
            public void refresh() {
                throw new AssertionError("refresh must not run when the write threw");
            }
        };
        harness.controller = harness.build(throwing, harness.store);
        harness.controller.openAdmin(admin.player());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        admin.takeMessages();
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 10, LEFT);
        assertEquals(List.of("Could not save settings: sync write boom"), admin.takeMessages());
        assertSame(second, harness.state());
        assertFalse(dest("overworld").enabled(), "the refreshed state reflects the file written by the earlier edit");
    }

    @Test
    void adminBusyGuardIgnoresRepeatedClicksUntilThePendingWriteCompletes() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        harness.controller = harness.build(fileStore(harness), harness.store);
        FakePlayer admin = harness.admin("Op");
        harness.controller.openAdmin(admin.player());
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 11, LEFT);
        HarnessMenu edit = lastMenu();
        assertEquals(Type.ADMIN_EDIT, edit.model().type());
        admin.takeMessages();

        CompletableFuture<Void> pending = new CompletableFuture<>();
        harness.adminStore.pending = pending;
        int openingsBefore = harness.view.openings.size();

        harness.controller.handleClick(admin.player(), edit.holder(), 10, LEFT);
        assertEquals(1, harness.adminStore.writes.size());
        assertEquals(0, harness.adminStore.refreshes, "refresh waits for the async write");
        assertTrue(admin.takeMessages().isEmpty(), "no success message before the write completes");
        assertTrue(dest("overworld").enabled(), "the old state is still active while saving");

        // Clicks while the write is pending are ignored: no second write, no message, no reopen.
        harness.controller.handleClick(admin.player(), edit.holder(), 10, LEFT);
        harness.controller.handleClick(admin.player(), edit.holder(), 11, RIGHT);
        assertEquals(1, harness.adminStore.writes.size(), "busy admin guard drops overlapping clicks");
        assertEquals(0, harness.adminStore.refreshes);
        assertEquals(openingsBefore, harness.view.openings.size());
        assertTrue(admin.takeMessages().isEmpty());

        // Completing the write applies the saved edit, tells the admin and reopens the edit screen.
        pending.complete(null);
        assertEquals(1, harness.adminStore.refreshes);
        assertEquals(List.of("Saved settings for Overworld."), admin.takeMessages());
        assertFalse(dest("overworld").enabled());
        assertFalse(RtpConfig.loadOrCreate(harness.configFile()).destinations().get("overworld").enabled());
        assertEquals(Type.ADMIN_EDIT, lastMenu().model().type());
        assertEquals(openingsBefore + 1, harness.view.openings.size());
        assertEquals(Material.GRAY_DYE,
                RtpMenuRenderer.render(harness.state(), lastMenu().model(), lastMenu().model().entryAt(10),
                        admin.player()).material());

        // The guard is released: the next click saves synchronously.
        harness.adminStore.pending = null;
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 10, LEFT);
        assertEquals(List.of("Saved settings for Overworld."), admin.takeMessages());
        assertEquals(2, harness.adminStore.writes.size());
        assertEquals(2, harness.adminStore.refreshes);
        assertTrue(dest("overworld").enabled());

        // A pending write that fails also releases the guard and reports the reason.
        harness.adminStore.pending = CompletableFuture.failedFuture(new IllegalStateException("timed out"));
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 10, LEFT);
        assertEquals(List.of("Could not save settings: timed out"), admin.takeMessages());
        assertEquals(3, harness.adminStore.writes.size());
        assertEquals(2, harness.adminStore.refreshes, "failed writes never refresh");
        assertTrue(dest("overworld").enabled(), "the failed write left the old state in place");
        harness.adminStore.pending = null;
        harness.controller.handleClick(admin.player(), lastMenu().holder(), 10, LEFT);
        assertEquals(List.of("Saved settings for Overworld."), admin.takeMessages());
        assertEquals(4, harness.adminStore.writes.size());
        assertEquals(3, harness.adminStore.refreshes);
        assertFalse(dest("overworld").enabled());
    }

    private record HarnessMenu(RtpMenuModel model, RtpMenuHolder holder) {
    }

    private HarnessMenu lastMenu() {
        RtpTestSupport.FakeMenuView.MenuOpen open = harness.view.last();
        assertNotNull(open, "expected a menu to have been opened");
        return new HarnessMenu(open.model(), open.holder());
    }
}
