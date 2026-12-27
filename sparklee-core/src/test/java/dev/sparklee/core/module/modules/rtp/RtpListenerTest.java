package dev.sparklee.core.module.modules.rtp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.module.modules.rtp.RtpTestSupport.EconomyServiceLike;
import dev.sparklee.core.module.modules.rtp.RtpTestSupport.FakeEconomy;
import dev.sparklee.core.module.modules.rtp.RtpTestSupport.Harness;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Bukkit event routing for the RTP listeners: menu clicks/drags/closes, warmup move/damage and quit. */
class RtpListenerTest {

    @TempDir
    Path dir;

    private Harness harness;

    private static final InventoryHolder FOREIGN_HOLDER = new InventoryHolder() {
        @Override
        public Inventory getInventory() {
            return null;
        }
    };

    private static Inventory inventory(InventoryHolder holder, int size) {
        return (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(),
                new Class<?>[] {Inventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getHolder" -> holder;
                    case "getSize" -> size;
                    case "getType" -> InventoryType.CHEST;
                    case "getItem" -> null;
                    case "getMaxStackSize" -> 64;
                    case "getViewers" -> List.of();
                    case "getLocation" -> null;
                    case "toString" -> "FakeRtpInventory(" + size + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static InventoryView view(Inventory top, Inventory bottom, Player player) {
        int topSize = top.getSize();
        return (InventoryView) Proxy.newProxyInstance(
                InventoryView.class.getClassLoader(),
                new Class<?>[] {InventoryView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getTopInventory" -> top;
                    case "getBottomInventory" -> bottom;
                    case "getPlayer" -> player;
                    case "getInventory" -> args != null && args.length == 1 && args[0] instanceof Integer raw
                            ? (raw >= 0 && raw < topSize ? top : bottom) : null;
                    case "getType" -> InventoryType.CHEST;
                    case "getSlotType" -> InventoryType.SlotType.CONTAINER;
                    case "getTitle", "getOriginalTitle" -> "RTP";
                    case "convertSlot" -> args != null && args.length == 1 ? args[0] : 0;
                    case "countSlots" -> topSize + bottom.getSize();
                    case "toString" -> "FakeRtpView";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static InventoryClickEvent click(InventoryView view, int rawSlot) {
        return new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot, ClickType.LEFT,
                InventoryAction.PICKUP_ALL);
    }

    private static InventoryDragEvent drag(InventoryView view) {
        return new InventoryDragEvent(view, null, new StubItem("OLD"), false,
                Map.of(0, new StubItem("NEW", 1)));
    }

    private Location startLocation(FakePlayer player) {
        return player.player().getLocation();
    }

    private RtpListeners listeners() {
        return new RtpListeners(harness.controller);
    }

    /** Damage event with an explicit null DamageSource: the convenience constructor touches the server registry. */
    private static EntityDamageEvent damage(FakePlayer player) {
        return new EntityDamageEvent(player.player(), EntityDamageEvent.DamageCause.FIRE,
                (org.bukkit.damage.DamageSource) null, 1.0);
    }

    @Test
    void topClicksInRtpMenusAreCancelledAndRoutedToTheController() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                """, null);
        RtpListeners listeners = listeners();
        FakePlayer alice = harness.user("Alice");
        Inventory bottom = alice.player().getInventory();

        harness.controller.openMenu(alice.player());
        RtpMenuHolder mainHolder = harness.view.last().holder();
        Inventory top = inventory(mainHolder, 27);
        InventoryView view = view(top, bottom, alice.player());

        // A top click on a destination is cancelled, routed, starts the warmup and closes the menu.
        InventoryClickEvent destination = click(view, 11);
        listeners.onClick(destination);
        assertTrue(destination.isCancelled(), "every click inside an RTP menu is cancelled");
        assertTrue(harness.controller.isWarmingUp(alice.id()));
        assertEquals(1, harness.warmup.scheduledCount());
        assertEquals(1, alice.closedInventoryCount(), "controller.handleClick closes the menu on a destination click");
        assertFalse(harness.controller.isOpen(alice.id()));
        assertEquals(List.of("Teleporting to Overworld in 5s. Don't move!"), alice.takeMessages());
        assertEquals(List.of("Teleporting in 5s - don't move"), alice.takeActionBars());

        // A filler click in a freshly opened menu is cancelled but starts nothing.
        harness.controller.openMenu(alice.player());
        RtpMenuHolder secondHolder = harness.view.last().holder();
        Inventory secondTop = inventory(secondHolder, 27);
        InventoryView secondView = view(secondTop, bottom, alice.player());
        alice.takeMessages();
        alice.takeActionBars();
        InventoryClickEvent filler = click(secondView, 0);
        listeners.onClick(filler);
        assertTrue(filler.isCancelled());
        assertEquals(1, harness.warmup.scheduledCount(), "filler click starts no new warmup");
        assertTrue(alice.takeMessages().isEmpty(), "filler click routes nothing to the controller");
        assertTrue(alice.takeActionBars().isEmpty());
        assertTrue(harness.controller.isOpen(alice.id()), "filler click keeps the menu tracked");

        // A click in the player's own inventory while the menu is open is cancelled and not routed.
        InventoryClickEvent bottomClick = click(secondView, 27 + 3);
        listeners.onClick(bottomClick);
        assertTrue(bottomClick.isCancelled(), "bottom clicks inside an RTP view are still cancelled");
        assertEquals(1, harness.warmup.scheduledCount());
        assertTrue(alice.takeMessages().isEmpty());
        assertTrue(harness.controller.isOpen(alice.id()));

        // Negative and out-of-range raw slots are cancelled and never routed.
        InventoryClickEvent negative = click(secondView, -1);
        listeners.onClick(negative);
        assertTrue(negative.isCancelled());
        InventoryClickEvent oversized = click(secondView, 99);
        listeners.onClick(oversized);
        assertTrue(oversized.isCancelled());
        assertEquals(1, harness.warmup.scheduledCount());
        assertTrue(alice.takeMessages().isEmpty());
        assertTrue(harness.controller.isOpen(alice.id()));

        // Closing the tracked menu by clicking the same holder still routes for in-range top clicks.
        InventoryClickEvent secondDestination = click(secondView, 13);
        listeners.onClick(secondDestination);
        assertTrue(secondDestination.isCancelled());
        assertEquals(List.of("You already have a teleport in progress."), alice.takeMessages(),
                "the top click reached controller.handleClick");
        assertEquals(1, harness.warmup.scheduledCount());
    }

    @Test
    void foreignInventoriesAreNeverTouchedOrRouted() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                """, null);
        RtpListeners listeners = listeners();
        FakePlayer alice = harness.user("Alice");
        harness.controller.openMenu(alice.player());
        Inventory bottom = alice.player().getInventory();
        Inventory foreignTop = inventory(FOREIGN_HOLDER, 27);
        InventoryView foreignView = view(foreignTop, bottom, alice.player());

        InventoryClickEvent foreignClick = click(foreignView, 0);
        listeners.onClick(foreignClick);
        assertFalse(foreignClick.isCancelled(), "a foreign inventory is not ours to cancel");
        assertTrue(alice.takeMessages().isEmpty());
        assertEquals(0, harness.warmup.scheduledCount());
        assertTrue(harness.controller.isOpen(alice.id()));

        InventoryDragEvent foreignDrag = drag(foreignView);
        listeners.onDrag(foreignDrag);
        assertFalse(foreignDrag.isCancelled());

        listeners.onClose(new InventoryCloseEvent(foreignView));
        assertTrue(harness.controller.isOpen(alice.id()), "closing a foreign view leaves the RTP menu open");
    }

    @Test
    void dragsAreCancelledOnlyForRtpMenus() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        RtpListeners listeners = listeners();
        FakePlayer admin = harness.admin("Op");
        harness.controller.openAdmin(admin.player());
        Inventory bottom = admin.player().getInventory();
        Inventory top = inventory(harness.view.last().holder(), 27);

        InventoryDragEvent rtpDrag = drag(view(top, bottom, admin.player()));
        listeners.onDrag(rtpDrag);
        assertTrue(rtpDrag.isCancelled());
        assertTrue(harness.adminStore.writes.isEmpty());
        assertEquals(0, admin.closedInventoryCount());

        InventoryDragEvent foreignDrag = drag(view(inventory(FOREIGN_HOLDER, 9), bottom, admin.player()));
        listeners.onDrag(foreignDrag);
        assertFalse(foreignDrag.isCancelled());
    }

    @Test
    void closeEventsOnlyUntrackRtpMenusAndDoNotRouteClicks() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        RtpListeners listeners = listeners();
        FakePlayer alice = harness.user("Alice");
        FakePlayer admin = harness.admin("Op");
        Inventory bottom = alice.player().getInventory();

        harness.controller.openMenu(alice.player());
        RtpMenuHolder mainHolder = harness.view.last().holder();
        listeners.onClose(new InventoryCloseEvent(view(inventory(FOREIGN_HOLDER, 27), bottom, alice.player())));
        assertTrue(harness.controller.isOpen(alice.id()));
        listeners.onClose(new InventoryCloseEvent(view(inventory(mainHolder, 27), bottom, alice.player())));
        assertFalse(harness.controller.isOpen(alice.id()), "closing the RTP menu stops tracking it");

        // Closing again is a harmless no-op.
        listeners.onClose(new InventoryCloseEvent(view(inventory(mainHolder, 27), bottom, alice.player())));

        // Admin screens are tracked as well; closing untracks them without changing state.
        harness.controller.openAdmin(admin.player());
        RtpMenuHolder listHolder = harness.view.last().holder();
        assertTrue(harness.controller.isOpen(admin.id()));
        listeners.onClose(new InventoryCloseEvent(view(inventory(listHolder, 27), admin.player().getInventory(),
                admin.player())));
        assertFalse(harness.controller.isOpen(admin.id()));
        assertTrue(harness.adminStore.writes.isEmpty());
        assertEquals(0, admin.closedInventoryCount());
    }

    @Test
    void adminListAndEditClicksRouteThroughTheListener() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 0
                """, null);
        RtpListeners listeners = listeners();
        FakePlayer admin = harness.admin("Op");
        Inventory bottom = admin.player().getInventory();

        harness.controller.openAdmin(admin.player());
        RtpMenuHolder listHolder = harness.view.last().holder();
        InventoryClickEvent listClick = click(view(inventory(listHolder, 27), bottom, admin.player()), 11);
        listeners.onClick(listClick);
        assertTrue(listClick.isCancelled());
        assertEquals(RtpMenuModel.Type.ADMIN_EDIT, harness.view.last().model().type());
        assertEquals("overworld", harness.view.last().model().destinationId());
        assertEquals(List.of(), admin.takeMessages(), "entering the edit screen starts no teleport and sends nothing");

        RtpMenuHolder editHolder = harness.view.last().holder();
        InventoryClickEvent toggleClick = click(view(inventory(editHolder, 27), bottom, admin.player()), 10);
        listeners.onClick(toggleClick);
        assertTrue(toggleClick.isCancelled());
        assertEquals(1, harness.adminStore.writes.size());
        assertFalse(harness.adminStore.writes.get(0).enabled());
        assertEquals(RtpMenuModel.Type.ADMIN_EDIT, harness.view.last().model().type(),
                "a successful save reopens the edit screen");
        assertEquals(List.of("Saved settings for Overworld."), admin.takeMessages());

        // The list's filler slots never route; the Back button goes back to the list.
        InventoryClickEvent backHolder = click(view(inventory(editHolder, 27), bottom, admin.player()), 22);
        listeners.onClick(backHolder);
        assertTrue(backHolder.isCancelled());
        assertEquals(RtpMenuModel.Type.ADMIN_LIST, harness.view.last().model().type());
        assertEquals(1, harness.adminStore.writes.size(), "Back never writes");
    }

    @Test
    void moveEventsCancelWarmupOnlyWhileCountingDown() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                  move-tolerance: 0.5
                """, null);
        RtpListeners listeners = listeners();
        FakePlayer alice = harness.user("Alice");
        FakePlayer bob = harness.user("Bob");
        Location from = startLocation(alice);

        // No warmup: movement is ignored entirely.
        listeners.onMove(new PlayerMoveEvent(alice.player(), from, from.clone().add(50, 0, 0)));
        assertTrue(alice.takeMessages().isEmpty());

        harness.controller.teleport(alice.player(), "overworld");
        alice.takeMessages();
        alice.takeActionBars();

        // Small movement inside tolerance keeps the countdown.
        listeners.onMove(new PlayerMoveEvent(alice.player(), from, from.clone().add(0.2, 0, 0.1)));
        assertTrue(harness.controller.isWarmingUp(alice.id()));
        assertTrue(alice.takeMessages().isEmpty());
        assertTrue(alice.teleports().isEmpty());

        // Another player moving is ignored while Alice warms up.
        Location bobFrom = startLocation(bob);
        listeners.onMove(new PlayerMoveEvent(bob.player(), bobFrom, bobFrom.clone().add(100, 0, 0)));
        assertTrue(harness.controller.isWarmingUp(alice.id()));
        assertTrue(bob.takeMessages().isEmpty());

        // Moving beyond tolerance cancels the warmup with the move message.
        Location far = from.clone().add(2, 0, 0);
        listeners.onMove(new PlayerMoveEvent(alice.player(), from, far));
        assertFalse(harness.controller.isWarmingUp(alice.id()));
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(List.of("Teleport cancelled because you moved."), alice.takeMessages());
        assertTrue(harness.warmup.last().cancelled);
        assertTrue(alice.teleports().isEmpty());

        // After the cancel, further movement does nothing and sends nothing.
        listeners.onMove(new PlayerMoveEvent(alice.player(), far, far.clone().add(5, 0, 0)));
        assertTrue(alice.takeMessages().isEmpty());
        assertEquals(0, harness.warmup.runNext(), "cancelled countdown ticks never run");
        assertTrue(alice.teleports().isEmpty());

        // A world change cancels through the listener too.
        harness.controller.teleport(alice.player(), "overworld");
        alice.takeMessages();
        Location nether = new Location(RtpTestSupport.world("world_nether"), from.getX(), from.getY(), from.getZ());
        listeners.onMove(new PlayerMoveEvent(alice.player(), from, nether));
        assertFalse(harness.controller.isWarmingUp(alice.id()));
        assertEquals(List.of("Teleport cancelled because you moved."), alice.takeMessages());
    }

    @Test
    void damageEventsCancelWarmupOnlyWhileCountingDown() throws Exception {
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                  cancel-on-damage: true
                """, null);
        RtpListeners listeners = listeners();
        FakePlayer alice = harness.user("Alice");
        FakePlayer bob = harness.user("Bob");

        // Not warming up: damage is ignored.
        listeners.onDamage(damage(alice));
        assertTrue(alice.takeMessages().isEmpty());

        harness.controller.teleport(alice.player(), "overworld");
        alice.takeMessages();
        alice.takeActionBars();

        // Bob taking damage does not affect Alice's warmup.
        listeners.onDamage(damage(bob));
        assertTrue(harness.controller.isWarmingUp(alice.id()));
        assertTrue(bob.takeMessages().isEmpty());

        // Alice taking damage cancels her warmup with the damage message.
        listeners.onDamage(damage(alice));
        assertFalse(harness.controller.isWarmingUp(alice.id()));
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(List.of("Teleport cancelled because you took damage."), alice.takeMessages());
        assertTrue(harness.warmup.last().cancelled);
        assertTrue(alice.teleports().isEmpty());

        // Further damage after the cancel is a no-op.
        listeners.onDamage(damage(alice));
        assertTrue(alice.takeMessages().isEmpty());
        assertTrue(alice.teleports().isEmpty());

        // With cancel-on-damage false the countdown survives hits.
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                  cancel-on-damage: false
                """, null);
        RtpListeners relaxed = listeners();
        FakePlayer tank = harness.user("Tank");
        harness.controller.teleport(tank.player(), "overworld");
        tank.takeMessages();
        tank.takeActionBars();
        relaxed.onDamage(damage(tank));
        assertTrue(harness.controller.isWarmingUp(tank.id()));
        assertTrue(tank.takeMessages().isEmpty());
        for (int i = 0; i < 5; i++) {
            assertEquals(1, harness.warmup.runNext());
        }
        assertFalse(harness.controller.isWarmingUp(tank.id()));
        assertEquals(1, tank.teleports().size());
        assertEquals(List.of("Teleported to Overworld."), tank.takeMessages());
    }

    @Test
    void quitCancelsWarmupSilentlyRefundsCostAndClearsMenus() throws Exception {
        FakeEconomy provider = new FakeEconomy().balance(100);
        harness = new Harness(dir);
        harness.start("""
                enabled: true
                settings:
                  warmup-seconds: 5
                  default-cooldown-seconds: 0
                destinations:
                  overworld:
                    display-name: "Overworld"
                    world: world
                    enabled: true
                    slot: 11
                    cost: 25.0
                """, EconomyServiceLike.of(provider));
        RtpListeners listeners = listeners();
        FakePlayer alice = harness.user("Alice");
        FakePlayer bob = harness.user("Bob");

        harness.controller.openMenu(alice.player());
        harness.controller.teleport(alice.player(), "overworld");
        harness.controller.teleport(bob.player(), "overworld");
        assertEquals(50.0, provider.balanceValue);
        assertEquals(2, harness.controller.activeAttempts(), "both players are warming up");
        assertTrue(harness.controller.isWarmingUp(alice.id()));
        assertTrue(harness.controller.isWarmingUp(bob.id()));
        alice.takeMessages();
        alice.takeActionBars();
        bob.takeMessages();
        bob.takeActionBars();
        harness.controller.openMenu(bob.player());

        listeners.onQuit(new PlayerQuitEvent(alice.player(), "left"));

        assertFalse(harness.controller.isWarmingUp(alice.id()));
        assertFalse(harness.controller.isOpen(alice.id()), "Alice's open menu is dropped on quit");
        assertTrue(alice.takeMessages().isEmpty(), "quitting is silent");
        assertEquals(1, provider.depositCalls, "the in-flight cost is refunded on quit");
        assertEquals(75.0, provider.balanceValue);
        assertTrue(harness.warmup.all.stream()
                .filter(p -> p.player == alice.player()).allMatch(p -> p.cancelled), "Alice's tick is cancelled");
        assertEquals(1, harness.controller.activeAttempts(), "only Bob's warmup continues");
        assertTrue(harness.controller.isWarmingUp(bob.id()));
        assertTrue(harness.controller.isOpen(bob.id()));
        assertTrue(alice.teleports().isEmpty());
        assertTrue(bob.teleports().isEmpty());

        // Bob's countdown completes normally after Alice quit.
        for (int i = 0; i < 5; i++) {
            assertEquals(1, harness.warmup.runNext(), "only Bob's ticks remain pending");
        }
        assertFalse(harness.controller.isWarmingUp(bob.id()));
        assertEquals(1, bob.teleports().size());
        assertEquals(List.of("Teleported to Overworld.", "Charged $25.00 for this teleport."),
                bob.takeMessages());
        assertEquals(0, harness.controller.activeAttempts());
        assertEquals(1, provider.depositCalls, "only Alice's cancelled attempt was refunded");
        assertEquals(75.0, provider.balanceValue, "Bob paid 25 and Alice got her 25 back");
    }
}
