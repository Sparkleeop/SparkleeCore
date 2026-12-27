package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import io.papermc.paper.math.Position;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;

/**
 * Pending search and price input sessions for chat, sign and anvil prompts.
 * Only ids/strings are kept here; Bukkit calls happen on the player's entity
 * thread. Chat events arrive async and simply hand the text to the GUI
 * controller, which schedules the entity callback.
 */
public final class SearchInputManager {

    public enum Mode { CHAT, SIGN, ANVIL, PRICE }

    private record Pending(Mode mode, AuctionQuery query, String currencyId, String anvilText) {
    }

    private final AuctionService service;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private AuctionGuiController controller;

    public SearchInputManager(
            AuctionService service, Messages messages, SparkleeScheduler scheduler, Logger logger) {
        this.service = Objects.requireNonNull(service, "service");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    void bindController(AuctionGuiController controller) {
        this.controller = controller;
    }

    private AuctionGuiController controller() {
        if (controller == null) {
            throw new IllegalStateException("search input manager is not bound to a GUI controller");
        }
        return controller;
    }

    public boolean hasPending(Player player) {
        return pending.containsKey(player.getUniqueId());
    }

    public void cancel(Player player) {
        pending.remove(player.getUniqueId());
    }

    public void beginChat(Player player, AuctionQuery query) {
        pending.put(player.getUniqueId(), new Pending(Mode.CHAT, query, "", ""));
        messages.send(player, "search.prompt-chat");
    }

    public void beginPrice(Player player, AuctionQuery query, String currencyId) {
        pending.put(player.getUniqueId(), new Pending(Mode.PRICE, query, currencyId, ""));
        CurrencyWallet wallet = service.currencies().walletOrDefault(currencyId);
        messages.send(player, "sell.prompt-price",
                "currency", wallet.settings().displayName(),
                "max", wallet.formatExact(wallet.settings().maxPrice()));
    }

    public void beginSign(Player player, AuctionQuery query) {
        pending.put(player.getUniqueId(), new Pending(Mode.SIGN, query, "", ""));
        messages.send(player, "search.prompt-sign");
        scheduler.executeForEntity(player, () -> {
            try {
                player.openVirtualSign(Position.fine(player.getLocation()), org.bukkit.block.sign.Side.FRONT);
            } catch (Throwable error) {
                pending.remove(player.getUniqueId());
                logger.log(Level.WARNING, "auctionhouse: could not open virtual search sign", error);
                messages.send(player, "search.unavailable");
                controller().openBrowse(player, query, 0);
            }
        });
    }

    public void beginAnvil(Player player, AuctionQuery query) {
        pending.put(player.getUniqueId(), new Pending(Mode.ANVIL, query, "", ""));
        messages.send(player, "search.prompt-anvil");
        scheduler.executeForEntity(player, () -> {
            try {
                Inventory inventory = Bukkit.createInventory(
                        null, InventoryType.ANVIL, messages.get(player, "gui.search-anvil-title"));
                inventory.setItem(0, new ItemStack(Material.PAPER));
                player.openInventory(inventory);
            } catch (Throwable error) {
                pending.remove(player.getUniqueId());
                logger.log(Level.WARNING, "auctionhouse: could not open search anvil", error);
                messages.send(player, "search.unavailable");
                controller().openBrowse(player, query, 0);
            }
        });
    }

    /** Handles chat text from AsyncChatEvent; returns true when the event belonged to an auction prompt. */
    public boolean handleChat(Player player, String rawText) {
        Pending current = pending.remove(player.getUniqueId());
        if (current == null) {
            return false;
        }
        String text = rawText == null ? "" : rawText.trim();
        if (current.mode() == Mode.CHAT) {
            if (text.isEmpty()) {
                scheduler.executeForEntity(player, () -> {
                    messages.send(player, "search.empty");
                    controller().openBrowse(player, current.query(), 0);
                });
            } else {
                controller().openBrowse(player, current.query().withSearch(text), 0);
            }
            return true;
        }
        if (current.mode() == Mode.PRICE) {
            scheduler.executeForEntity(player, () -> {
                CurrencyWallet wallet = service.currencies().wallet(current.currencyId());
                double max = wallet == null ? service.config().maxPrice() : wallet.settings().maxPrice();
                Double price = AuctionHouseCommands.parsePrice(text, max);
                if (price == null) {
                    messages.send(player, "sell.invalid-price",
                            "max", wallet == null
                                    ? service.formatExact(max, service.config().defaultCurrency())
                                    : wallet.formatExact(max));
                    controller().openBrowse(player, current.query(), 0);
                    return;
                }
                controller().sellHeld(player, price, current.currencyId(), current.query());
            });
            return true;
        }
        // Sign/anvil mode completed through chat: reopen without changing the query.
        scheduler.executeForEntity(player, () -> controller().openBrowse(player, current.query(), 0));
        return true;
    }

    /** Handles a completed sign prompt. */
    public void completeSign(Player player, String[] lines) {
        Pending current = pending.remove(player.getUniqueId());
        if (current == null || current.mode() != Mode.SIGN) {
            return;
        }
        StringBuilder joined = new StringBuilder();
        if (lines != null) {
            for (String line : lines) {
                if (line != null && !line.isBlank()) {
                    if (joined.length() > 0) {
                        joined.append(' ');
                    }
                    joined.append(line.trim());
                }
            }
        }
        String text = joined.toString().trim();
        if (text.isEmpty()) {
            messages.send(player, "search.empty");
            controller().openBrowse(player, current.query(), 0);
        } else {
            controller().openBrowse(player, current.query().withSearch(text), 0);
        }
    }

    /** Records live anvil rename text while the player types. */
    public void recordAnvilText(Player player, String text) {
        pending.computeIfPresent(player.getUniqueId(), (id, current) ->
                current.mode() == Mode.ANVIL
                        ? new Pending(current.mode(), current.query(), current.currencyId(), text == null ? "" : text)
                        : current);
    }

    /** Completes an anvil prompt with the rename text captured before closing. */
    public void completeAnvil(Player player, String renameText) {
        Pending current = pending.remove(player.getUniqueId());
        if (current == null || current.mode() != Mode.ANVIL) {
            return;
        }
        String text = renameText == null || renameText.isBlank() ? current.anvilText() : renameText;
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) {
            messages.send(player, "search.empty");
            controller().openBrowse(player, current.query(), 0);
        } else {
            controller().openBrowse(player, current.query().withSearch(text), 0);
        }
    }

    /** Completes an anvil close from an AnvilView on the player's entity thread. */
    public boolean handleAnvilClose(Player player, org.bukkit.inventory.InventoryView view) {
        Pending current = pending.get(player.getUniqueId());
        if (current == null || current.mode() != Mode.ANVIL) {
            return false;
        }
        String text = current.anvilText();
        if (view instanceof AnvilView anvil && anvil.getRenameText() != null) {
            text = anvil.getRenameText();
        }
        completeAnvil(player, text);
        return true;
    }

    /** Extracts plain text from a chat component. */
    public static String plain(net.kyori.adventure.text.Component component) {
        return component == null ? "" : PlainTextComponentSerializer.plainText().serialize(component);
    }

    static String normalizeCurrency(String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }
}
