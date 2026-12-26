package dev.sparklee.core.module.modules.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionGuiAndCommandsTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.auctionhouse.gui");
    private static final long START = 1_700_000_000_000L;
    private static final long HOUR = 3_600_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    @TempDir
    Path dataFolder;

    private DatabaseService database;
    private TestScheduler scheduler;
    private AuctionStore store;
    private FakeEconomy money;
    private AtomicLong clock;
    private List<Player> online;
    private AuctionService service;
    private Messages messages;
    private RecordingView view;
    private AuctionGuiController gui;
    private AuctionHouseCommands commands;
    private FakePlayer seller;
    private FakePlayer buyer;

    @BeforeEach
    void setUp() throws Exception {
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle("auctionhouse");
        database = new DatabaseService(dataFolder, LOGGER, DatabaseConfig.defaults(), scheduler = new TestScheduler());
        database.start();
        store = new AuctionStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
        money = new FakeEconomy();
        clock = new AtomicLong(START);
        online = new ArrayList<>();
        service = new AuctionService(store, money, scheduler,
                new AuctionHouseConfig(1_000_000.0, 10, 2.0, 0.0, 48), LOGGER, clock::get, () -> online);
        service.recover().get(5, TimeUnit.SECONDS);
        view = new RecordingView();
        gui = new AuctionGuiController(service, messages, scheduler, LOGGER, view);
        commands = new AuctionHouseCommands(service, gui, messages, scheduler, LOGGER);
        seller = new FakePlayer("Seller").grant(AuctionHouseCommands.PERMISSION_USE);
        buyer = new FakePlayer("Buyer").grant(AuctionHouseCommands.PERMISSION_USE);
        money.set(seller.id(), 1000.0).set(buyer.id(), 10_000.0);
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    private AuctionListing listed(String tag, int amount, double price) throws Exception {
        seller.mainHand(new StubItem(tag, amount));
        AuctionService.SellResult result = service.sell(seller.player(), price).get(5, TimeUnit.SECONDS);
        assertEquals(AuctionService.SellOutcome.LISTED, result.outcome(), result.error());
        return result.listing();
    }

    private boolean run(CommandSender sender, String name, String... args) {
        Command command = new Command(name) {
            @Override
            public boolean execute(CommandSender commandSender, String label, String[] commandArgs) {
                return false;
            }

            @Override
            public List<String> tabComplete(CommandSender commandSender, String alias, String[] commandArgs) {
                return List.of();
            }
        };
        return commands.onCommand(sender, command, name, args);
    }

    // ---- pure menu model --------------------------------------------------

    @Test
    void menuModelRoutesBrowseAndConfirmClicks() {
        AuctionListing listing = new AuctionListing("l1", seller.id(), "Seller", "item", 10, 0.2,
                START, START + HOUR, ListingStatus.ACTIVE, null, null, null);
        AuctionMenu browse = AuctionMenu.browse(0, 2, 46, List.of(listing), START);

        assertEquals(AuctionMenu.SIZE, browse.size());
        assertEquals(AuctionMenu.ActionType.OPEN_CONFIRM_BUY, browse.actionFor(buyer.id(), 0).type());
        assertEquals(listing, browse.actionFor(buyer.id(), 0).listing());
        assertEquals(AuctionMenu.ActionType.OPEN_CONFIRM_CANCEL, browse.actionFor(seller.id(), 0).type());
        assertEquals(AuctionMenu.ActionType.NONE, browse.actionFor(buyer.id(), 5).type());
        assertEquals(AuctionMenu.ActionType.NONE, browse.actionFor(buyer.id(), -1).type());
        assertEquals(AuctionMenu.ActionType.NONE, browse.actionFor(buyer.id(), AuctionMenu.PREV_SLOT).type());
        assertEquals(AuctionMenu.ActionType.NEXT, browse.actionFor(buyer.id(), AuctionMenu.NEXT_SLOT).type());
        assertEquals(AuctionMenu.ActionType.CLAIMS, browse.actionFor(buyer.id(), AuctionMenu.CLAIMS_SLOT).type());
        assertEquals(AuctionMenu.ActionType.NONE, browse.actionFor(buyer.id(), AuctionMenu.PAGE_SLOT).type());

        AuctionMenu lastPage = AuctionMenu.browse(1, 2, 46, List.of(), START);
        assertEquals(AuctionMenu.ActionType.PREVIOUS, lastPage.actionFor(buyer.id(), AuctionMenu.PREV_SLOT).type());
        assertEquals(AuctionMenu.ActionType.NONE, lastPage.actionFor(buyer.id(), AuctionMenu.NEXT_SLOT).type());

        AuctionMenu confirmBuy = AuctionMenu.confirmBuy(listing, 3, START);
        assertEquals(AuctionMenu.CONFIRM_SIZE, confirmBuy.size());
        assertEquals(AuctionMenu.ActionType.CONFIRM_BUY,
                confirmBuy.actionFor(buyer.id(), AuctionMenu.CONFIRM_BUTTON_SLOT).type());
        assertEquals(listing, confirmBuy.actionFor(buyer.id(), AuctionMenu.CONFIRM_BUTTON_SLOT).listing());
        assertEquals(AuctionMenu.ActionType.BACK,
                confirmBuy.actionFor(buyer.id(), AuctionMenu.CANCEL_BUTTON_SLOT).type());
        assertEquals(AuctionMenu.ActionType.NONE,
                confirmBuy.actionFor(buyer.id(), AuctionMenu.CONFIRM_ITEM_SLOT).type());

        AuctionMenu confirmCancel = AuctionMenu.confirmCancel(listing, 1, START);
        assertEquals(AuctionMenu.ActionType.CONFIRM_CANCEL,
                confirmCancel.actionFor(seller.id(), AuctionMenu.CONFIRM_BUTTON_SLOT).type());
        assertEquals(AuctionMenu.ActionType.BACK,
                confirmCancel.actionFor(seller.id(), AuctionMenu.CANCEL_BUTTON_SLOT).type());

        assertEquals("0s", AuctionMenu.formatTimeLeft(-5));
        assertEquals("9s", AuctionMenu.formatTimeLeft(9_900));
        assertEquals("3m 12s", AuctionMenu.formatTimeLeft(3 * 60_000 + 12_500));
        assertEquals("2h 5m", AuctionMenu.formatTimeLeft(2 * HOUR + 5 * 60_000));
        assertEquals("1d 3h", AuctionMenu.formatTimeLeft(27 * HOUR + 59 * 60_000));
    }

    // ---- GUI controller ---------------------------------------------------

    @Test
    void browseClickOpensConfirmAndConfirmedPurchaseBuysThenRefreshes() throws Exception {
        AuctionListing listing = listed("sword", 1, 100.0);

        gui.openBrowse(buyer.player(), 0);
        assertEquals(1, view.opened.size());
        AuctionMenu browse = view.last().menu();
        assertEquals(AuctionMenu.Screen.BROWSE, browse.screen());
        assertEquals(1, browse.totalListings());
        assertEquals(1, browse.listings().size());

        // Opening the confirm step does not move any money.
        gui.handleClick(buyer.player(), browse, 0);
        AuctionMenu confirm = view.last().menu();
        assertEquals(AuctionMenu.Screen.CONFIRM_BUY, confirm.screen());
        assertEquals(listing.id(), confirm.selected().id());
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9);
        assertTrue(buyer.takeMessages().isEmpty());

        // Back returns to the same page without buying.
        gui.handleClick(buyer.player(), confirm, AuctionMenu.CANCEL_BUTTON_SLOT);
        assertEquals(AuctionMenu.Screen.BROWSE, view.last().menu().screen());
        assertEquals(buyer.id(), view.last().player().getUniqueId());
        assertEquals(10_000.0, money.balanceOf(buyer.id()), 1e-9);

        // Confirm buy closes the menu, buys the item and refreshes the browse page.
        gui.handleClick(buyer.player(), view.last().menu(), 0);
        gui.handleClick(buyer.player(), view.last().menu(), AuctionMenu.CONFIRM_BUTTON_SLOT);
        assertEquals(1, buyer.closedInventoryCount());
        assertEquals(1, buyer.countTag("sword"));
        assertEquals(9_900.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(1_098.0, money.balanceOf(seller.id()), 1e-9);
        assertEquals(List.of("You bought the item for $100.00 from Seller."), buyer.takeMessages());
        assertEquals(AuctionMenu.Screen.BROWSE, view.last().menu().screen());
        assertEquals(0, view.last().menu().totalListings());
    }

    @Test
    void ownListingClickOpensCancelConfirmAndCancellingReturnsItem() throws Exception {
        listed("apple", 2, 50.0);

        gui.openBrowse(seller.player(), 0);
        gui.handleClick(seller.player(), view.last().menu(), 0);
        AuctionMenu confirm = view.last().menu();
        assertEquals(AuctionMenu.Screen.CONFIRM_CANCEL, confirm.screen());

        gui.handleClick(seller.player(), confirm, AuctionMenu.CONFIRM_BUTTON_SLOT);

        assertEquals(1, seller.closedInventoryCount());
        assertEquals(2, seller.countTag("apple"));
        assertEquals(999.0, money.balanceOf(seller.id()), 1e-9, "cancel does not refund the listing fee");
        assertEquals(List.of("Listing cancelled and your item returned to your inventory."),
                seller.takeMessages());
        assertEquals(AuctionMenu.Screen.BROWSE, view.last().menu().screen());
        assertEquals(0, view.last().menu().totalListings());
    }

    @Test
    void guiShowsFailureMessagesAndClaimsButton() throws Exception {
        listed("sword", 1, 100.0);
        money.set(buyer.id(), 10.0);

        gui.openBrowse(buyer.player(), 0);
        gui.handleClick(buyer.player(), view.last().menu(), 0);
        gui.handleClick(buyer.player(), view.last().menu(), AuctionMenu.CONFIRM_BUTTON_SLOT);

        assertEquals(List.of("You do not have enough money to buy that item for $100.00."),
                buyer.takeMessages());
        assertEquals(10.0, money.balanceOf(buyer.id()), 1e-9);
        assertEquals(1, view.last().menu().totalListings(), "failed purchase refreshes and keeps listing");

        // Claims button closes the menu, reports nothing to claim and reopens browse.
        int closedBefore = buyer.closedInventoryCount();
        gui.handleClick(buyer.player(), view.last().menu(), AuctionMenu.CLAIMS_SLOT);
        assertEquals(closedBefore + 1, buyer.closedInventoryCount());
        assertEquals(List.of("You have no items or payments to claim."), buyer.takeMessages());
        assertEquals(AuctionMenu.Screen.BROWSE, view.last().menu().screen());

        // Clicks on decorations and outside the menu do nothing.
        int openedBefore = view.opened.size();
        gui.handleClick(buyer.player(), view.last().menu(), AuctionMenu.PAGE_SLOT);
        gui.handleClick(buyer.player(), view.last().menu(), -1);
        assertEquals(openedBefore, view.opened.size());
    }

    // ---- commands ---------------------------------------------------------

    @Test
    void permissionsPlayerOnlyAndUnknownSubcommandsAreHandled() {
        FakePlayer guest = new FakePlayer("Guest");
        assertTrue(run(guest.player(), "auctionhouse"));
        assertEquals(List.of("You do not have permission to use the auction house."), guest.takeMessages());
        assertTrue(view.opened.isEmpty());

        FakePlayer.Sender console = new FakePlayer.Sender("Console").grant(AuctionHouseCommands.PERMISSION_USE);
        assertTrue(run(console.sender(), "auctionhouse"));
        assertEquals(List.of("Only players can use that auction house command."), console.takeMessages());
        assertTrue(run(console.sender(), "ah", "sell", "5"));
        assertEquals(List.of("Only players can use that auction house command."), console.takeMessages());
        assertTrue(run(console.sender(), "ah", "claims"));
        assertEquals(List.of("Only players can use that auction house command."), console.takeMessages());

        assertTrue(run(buyer.player(), "ah", "bogus"));
        assertEquals(List.of("Usage: /ah [browse|sell <price>|claims|help]"), buyer.takeMessages());
        assertTrue(run(buyer.player(), "ah", "browse", "extra"));
        assertEquals(List.of("Usage: /ah [browse|sell <price>|claims|help]"), buyer.takeMessages());
        assertTrue(run(buyer.player(), "ah", "sell"));
        assertEquals(List.of("Usage: /ah sell <price>"), buyer.takeMessages());

        assertFalse(run(buyer.player(), "other"));
        assertTrue(run(buyer.player(), "ah", "help"));
        assertEquals(List.of("Auction House commands:",
                        "/ah - open the auction house menu",
                        "/ah sell <price> - list the item in your main hand",
                        "/ah claims - collect returned items and queued payments"), buyer.takeMessages());
    }

    @Test
    void helpAndBrowseCommandsReplyOnEntityThreadThroughScheduler() {
        assertTrue(run(buyer.player(), "auctionhouse", "help"));
        List<String> help = buyer.takeMessages();
        assertEquals(4, help.size());
        assertTrue(help.get(0).contains("Auction House commands"));
        assertTrue(help.get(1).contains("/ah"));

        assertTrue(run(buyer.player(), "ah"));
        assertEquals(AuctionMenu.Screen.BROWSE, view.last().menu().screen());
        assertEquals(buyer.id(), view.last().player().getUniqueId());

        assertTrue(run(buyer.player(), "auctionhouse", "browse"));
        assertEquals(AuctionMenu.Screen.BROWSE, view.last().menu().screen());
    }

    @Test
    void sellCommandValidatesPriceAndListsHeldItem() throws Exception {
        seller.mainHand(new StubItem("sword", 2));

        assertTrue(run(seller.player(), "ah", "sell", "abc"));
        assertTrue(seller.takeMessages().get(0)
                .contains("Enter a valid price greater than zero and no more than $1000000.00."));
        assertTrue(run(seller.player(), "ah", "sell", "0"));
        assertTrue(seller.takeMessages().get(0).contains("Enter a valid price"));
        assertTrue(run(seller.player(), "ah", "sell", "1000000.01"));
        assertTrue(seller.takeMessages().get(0).contains("Enter a valid price"));
        assertTrue(run(seller.player(), "ah", "sell", "-5"));
        assertTrue(seller.takeMessages().get(0).contains("Enter a valid price"));
        assertEquals(1000.0, money.balanceOf(seller.id()), 1e-9);

        assertTrue(run(seller.player(), "ah", "sell", "100"));
        assertEquals(List.of("Listed your item for $100.00. Listing fee: $2.00."), seller.takeMessages());
        assertEquals(998.0, money.balanceOf(seller.id()), 1e-9);
        assertNull(seller.mainHand());
        assertEquals(1, service.browse(0).get(5, TimeUnit.SECONDS).totalListings());

        // No item in hand for the next listing.
        assertTrue(run(seller.player(), "ah", "sell", "100"));
        assertEquals(List.of("Hold the item you want to sell in your main hand."), seller.takeMessages());
    }

    @Test
    void claimsCommandExpiresDueListingAndDeliversClaim() throws Exception {
        assertTrue(run(seller.player(), "ah", "claims"));
        assertEquals(List.of("You have no items or payments to claim."), seller.takeMessages());

        listed("sword", 2, 100.0);
        clock.addAndGet(48 * HOUR + 1);

        assertTrue(run(seller.player(), "ah", "claims"));
        assertEquals(List.of("Claimed 1 item(s)."), seller.takeMessages());
        assertEquals(2, seller.countTag("sword"));
        assertTrue(store.claimsForOwner(seller.id()).get(5, TimeUnit.SECONDS).isEmpty());
    }

    @Test
    void priceParserAcceptsPlainDecimalsOnly() {
        assertEquals(10.0, AuctionHouseCommands.parsePrice("10", 100));
        assertEquals(10.5, AuctionHouseCommands.parsePrice(" 10.5 ", 100));
        assertEquals(0.01, AuctionHouseCommands.parsePrice("0.01", 100));
        assertNull(AuctionHouseCommands.parsePrice(null, 100));
        assertNull(AuctionHouseCommands.parsePrice("", 100));
        assertNull(AuctionHouseCommands.parsePrice("abc", 100));
        assertNull(AuctionHouseCommands.parsePrice("-1", 100));
        assertNull(AuctionHouseCommands.parsePrice("0", 100));
        assertNull(AuctionHouseCommands.parsePrice("1e3", 100));
        assertNull(AuctionHouseCommands.parsePrice("1,000", 100));
        assertNull(AuctionHouseCommands.parsePrice("1,5", 100));
        assertNull(AuctionHouseCommands.parsePrice("100.01", 100));
        assertNull(AuctionHouseCommands.parsePrice("10.", 100));
    }

    private record Opened(Player player, AuctionMenu menu) {
    }

    private static final class RecordingView implements MenuView {
        private final List<Opened> opened = new ArrayList<>();

        @Override
        public void open(Player player, AuctionMenu menu) {
            opened.add(new Opened(player, menu));
        }

        Opened last() {
            return opened.get(opened.size() - 1);
        }
    }
}
