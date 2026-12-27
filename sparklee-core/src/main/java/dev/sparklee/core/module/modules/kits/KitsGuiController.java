package dev.sparklee.core.module.modules.kits;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * Handles kit menu opening and clicks. Click events already run on the
 * player's entity thread; async database results hop back there before any
 * message or inventory open.
 *
 * <p>Constructors without {@link KitMenus} keep the historical single-chest
 * {@link KitMenu} behavior for v1 compatibility; the module uses the
 * configurable multi-menu path.
 */
public final class KitsGuiController {

    private final KitsService service;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final KitMenuView view;
    private final KitMenus menus;
    private final KitGuiView guiView;

    /** Legacy single-menu controller kept for v1 compatibility and tests. */
    public KitsGuiController(
            KitsService service,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger,
            KitMenuView view) {
        this.service = Objects.requireNonNull(service, "service");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.view = Objects.requireNonNull(view, "view");
        this.menus = null;
        this.guiView = null;
    }

    /** Configurable multi-menu controller used by the module. */
    public KitsGuiController(
            KitsService service,
            Messages messages,
            SparkleeScheduler scheduler,
            Logger logger,
            KitMenus menus,
            KitGuiView guiView) {
        this.service = Objects.requireNonNull(service, "service");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.view = null;
        this.menus = Objects.requireNonNull(menus, "menus");
        this.guiView = Objects.requireNonNull(guiView, "guiView");
    }

    /** Loads the player's claim state asynchronously, then opens the main kit menu. */
    public void openMenu(Player player) {
        if (guiView != null) {
            openConfiguredMenu(player, menus.mainMenu(), 0);
            return;
        }
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            messages.send(player, "no-permission");
            return;
        }
        service.snapshot(player.getUniqueId()).whenComplete((snapshot, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("load menu", error);
                        messages.send(player, "error");
                        return;
                    }
                    KitMenu menu = KitMenu.build(
                            service.config(), player, snapshot.claims(), snapshot.now());
                    if (menu.entries().isEmpty()) {
                        messages.send(player, "menu.empty");
                        return;
                    }
                    view.open(player, menu);
                }));
    }

    /** Opens a configured menu page; out-of-range pages are clamped to the available pages. */
    public void openConfiguredMenu(Player player, String menuId, int requestedPage) {
        if (guiView == null) {
            openMenu(player);
            return;
        }
        if (!player.hasPermission(KitsModule.PERMISSION_USE)) {
            messages.send(player, "no-permission");
            return;
        }
        String resolvedId = menus.find(menuId).map(KitMenuDefinition::id).orElse(menus.mainMenu());
        service.snapshot(player.getUniqueId()).whenComplete((snapshot, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("load menu", error);
                        messages.send(player, "error");
                        return;
                    }
                    KitGuiSession session = buildSession(
                            player, snapshot.claims(), resolvedId, requestedPage, snapshot.now());
                    guiView.open(player, session);
                }));
    }

    /** Builds the rendered page model for {@code player}. Safe to call on the entity thread. */
    public KitGuiSession buildSession(
            Player player, List<KitClaim> claims, String menuId, int requestedPage, long now) {
        KitMenuDefinition menu = menus.find(menuId).orElse(menus.main());
        long ownId = player.getUniqueId().toString().hashCode();
        Map<String, KitClaim> claimByKit = new HashMap<>();
        for (KitClaim claim : claims) {
            if (claim.playerId().equals(player.getUniqueId())) {
                claimByKit.put(claim.kitId(), claim);
            }
        }
        KitsConfig config = service.config();
        List<Integer> contentSlots = menu.contentSlots();
        Map<Integer, KitGuiSession.Slot> rendered = new LinkedHashMap<>();

        // Kits placed explicitly at a slot are not repeated in the paginated list.
        Map<String, KitMenuItem> explicitKits = new LinkedHashMap<>();
        List<KitMenuItem> slotlessItems = new ArrayList<>();
        for (KitMenuItem item : menu.items()) {
            if (item.isKitItem()) {
                if (item.slot() != null) {
                    explicitKits.putIfAbsent(item.kitId(), item);
                } else {
                    slotlessItems.add(item);
                }
            }
        }
        List<KitDefinition> paginated = new ArrayList<>();
        for (KitDefinition kit : menu.kitsFor(config)) {
            if (!explicitKits.containsKey(kit.id())) {
                // Explicit slot-less references are skipped here and rendered in list order below.
                boolean slotless = menu.items().stream()
                        .anyMatch(item -> item.isKitItem() && item.slot() == null
                                && kit.id().equals(item.kitId()));
                if (!slotless) {
                    paginated.add(kit);
                }
            }
        }
        for (KitMenuItem item : slotlessItems) {
            config.find(item.kitId()).ifPresent(paginated::add);
        }

        int perPage = contentSlots.size();
        int totalPages = perPage <= 0 ? 1 : Math.max(1, (paginated.size() + perPage - 1) / perPage);
        int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
        if (perPage > 0) {
            int from = page * perPage;
            int to = Math.min(paginated.size(), from + perPage);
            for (int index = from; index < to; index++) {
                KitDefinition kit = paginated.get(index);
                int slot = contentSlots.get(index - from);
                rendered.put(slot, kitSlot(player, config, kit, claimByKit.get(kit.id()), now,
                        slotlessItemFor(slotlessItems, kit.id()), slot));
            }
        }
        for (KitMenuItem item : menu.items()) {
            if (!item.isKitItem() || item.slot() == null) {
                continue;
            }
            KitDefinition kit = config.find(item.kitId()).orElse(null);
            if (kit == null || item.slot() >= menu.size()) {
                continue;
            }
            rendered.put(item.slot(), kitSlot(player, config, kit, claimByKit.get(kit.id()), now, item, item.slot()));
        }
        for (KitMenuItem item : menu.items()) {
            if (item.isKitItem() || item.slot() == null || item.icon() == null) {
                continue;
            }
            if (item.slot() >= menu.size()) {
                continue;
            }
            if (!item.permission().isEmpty() && !player.hasPermission(item.permission())) {
                continue;
            }
            String[] pairs = pagePairs(player, menu.id(), page, totalPages);
            String nameTemplate = item.icon().name();
            Component name = nameTemplate == null
                    ? Component.text("")
                    : messages.renderTemplate(player, nameTemplate, pairs);
            List<Component> lore = new ArrayList<>();
            for (String line : item.icon().lore()) {
                lore.add(messages.renderTemplate(player, line, pairs));
            }
            rendered.put(item.slot(), new KitGuiSession.Slot(
                    item.slot(), item.icon().material(), name, lore, null, null, 0, item));
        }
        if (menu.filler() != null) {
            String[] pairs = pagePairs(player, menu.id(), page, totalPages);
            Component fillerName = menu.filler().name() == null
                    ? Component.empty()
                    : messages.renderTemplate(player, menu.filler().name(), pairs);
            List<Component> fillerLore = new ArrayList<>();
            for (String line : menu.filler().lore()) {
                fillerLore.add(messages.renderTemplate(player, line, pairs));
            }
            for (int slot = 0; slot < menu.size(); slot++) {
                if (!rendered.containsKey(slot)) {
                    rendered.put(slot, new KitGuiSession.Slot(
                            slot, menu.filler().material(), fillerName, fillerLore, null, null, 0, null));
                }
            }
        }
        List<KitGuiSession.Slot> slots = new ArrayList<>(rendered.values());
        slots.sort((a, b) -> Integer.compare(a.slot(), b.slot()));
        List<String> visible = new ArrayList<>();
        for (KitGuiSession.Slot slot : slots) {
            if (slot.isKit() && !visible.contains(slot.kitId())) {
                visible.add(slot.kitId());
            }
        }
        Component title = messages.renderTemplate(player, menu.title(),
                "page", String.valueOf(page + 1),
                "pages", String.valueOf(totalPages),
                "menu", menu.id(),
                "player", player.getName() == null ? "" : player.getName());
        return new KitGuiSession(menu.id(), page, totalPages, menu.size(), title, slots, visible);
    }

    private KitMenuItem slotlessItemFor(List<KitMenuItem> items, String kitId) {
        for (KitMenuItem item : items) {
            if (kitId.equals(item.kitId())) {
                return item;
            }
        }
        return null;
    }

    private String[] pagePairs(Player player, String menuId, int page, int totalPages) {
        return new String[] {
                "page", String.valueOf(page + 1),
                "pages", String.valueOf(totalPages),
                "menu", menuId,
                "player", player.getName() == null ? "" : player.getName()
        };
    }

    private KitGuiSession.Slot kitSlot(
            Player player,
            KitsConfig config,
            KitDefinition kit,
            KitClaim claim,
            long now,
            KitMenuItem item,
            int slot) {
        KitDisplayState state = service.displayState(player, kit, claim, now);
        long remaining = claim == null ? 0 : KitMenu.remainingMillis(kit, claim.claimedAt(), now);
        if (state != KitDisplayState.COOLDOWN) {
            remaining = 0;
        }
        KitDisplay display = kit.displayFor(state);
        return new KitGuiSession.Slot(
                slot,
                display.material(),
                KitDisplayRenderer.name(messages, player, kit, state),
                KitDisplayRenderer.lore(messages, player, kit, state, remaining),
                kit.id(),
                state,
                remaining,
                item);
    }

    /** Routes a click in the legacy single-chest kit menu. Entity thread only. */
    public void handleClick(Player player, KitMenu menu, int rawSlot) {
        KitMenu.Entry entry = menu.entryAt(rawSlot);
        if (entry == null) {
            return;
        }
        if (!KitsService.hasClaimPermission(player, entry.kit())) {
            messages.send(player, "claim.no-permission", "kit", KitsReplies.plainName(entry.kit().name()));
            return;
        }
        service.claim(player, entry.kit().id()).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("claim", error);
                        messages.send(player, "error");
                        return;
                    }
                    KitsReplies.sendClaim(messages, player, result);
                    if (result.outcome() != KitsService.ClaimOutcome.ERROR) {
                        openMenu(player);
                    }
                }));
    }

    /** Routes a click in a configured multi-menu page. Entity thread only. */
    public void handleGuiClick(Player player, KitGuiSession session, int rawSlot, boolean shiftClick) {
        if (guiView == null || session == null) {
            return;
        }
        KitGuiSession.Slot slot = session.slotAt(rawSlot);
        if (slot == null) {
            return;
        }
        KitMenuItem.Action action = slot.action();
        String kitId = slot.kitId();
        if (kitId != null && slot.state() == KitDisplayState.NO_PERMISSION) {
            KitDefinition kit = service.config().find(kitId).orElse(null);
            messages.send(player, "claim.no-permission",
                    "kit", kit == null ? kitId : KitsReplies.plainName(kit.name()));
            return;
        }
        if (shiftClick && kitId != null
                && (action == KitMenuItem.Action.KIT || action == KitMenuItem.Action.CLAIM
                || action == KitMenuItem.Action.PREVIEW)) {
            openPreview(player, kitId);
            return;
        }
        KitMenuItem item = slot.item();
        switch (action) {
            case KIT, CLAIM -> {
                if (kitId != null) {
                    claimFromGui(player, kitId, session.menuId(), session.page());
                }
            }
            case PREVIEW -> {
                if (kitId != null) {
                    openPreview(player, kitId);
                }
            }
            case OPEN_MENU -> {
                if (item != null && item.targetMenu() != null) {
                    openConfiguredMenu(player, item.targetMenu(), 0);
                }
            }
            case PREV_PAGE -> openConfiguredMenu(player, session.menuId(), session.page() - 1);
            case NEXT_PAGE -> openConfiguredMenu(player, session.menuId(), session.page() + 1);
            case PAGE -> {
                if (item != null) {
                    String targetMenu = item.targetMenu() != null ? item.targetMenu() : session.menuId();
                    int targetPage = item.targetPage() == null ? 0 : Math.max(0, item.targetPage());
                    openConfiguredMenu(player, targetMenu, targetPage);
                }
            }
            case RUN_COMMAND -> {
                if (item != null) {
                    runButtonCommands(player, item, slot, session);
                }
            }
            case CLOSE -> player.closeInventory();
            case NONE -> {
            }
        }
    }

    private void claimFromGui(Player player, String kitId, String menuId, int page) {
        service.claim(player, kitId).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("claim", error);
                        messages.send(player, "error");
                        return;
                    }
                    KitsReplies.sendClaim(messages, player, result);
                    if (result.outcome() != KitsService.ClaimOutcome.ERROR) {
                        openConfiguredMenu(player, menuId, page);
                    }
                }));
    }

    /** Opens a read-only preview for a kit id; never writes claim state or grants items. */
    public void openPreview(Player player, String kitId) {
        service.preview(player, kitId).whenComplete((result, error) ->
                scheduler.executeForEntity(player, () -> {
                    if (error != null) {
                        log("preview", error);
                        messages.send(player, "error");
                        return;
                    }
                    switch (result.outcome()) {
                        case CLAIMED -> guiView.openPreview(player, result.kit(), result.items());
                        case NOT_FOUND -> messages.send(player, "claim.not-found", "kit", kitId);
                        case NO_PERMISSION -> messages.send(player, "claim.no-permission",
                                "kit", result.kit() == null ? kitId : KitsReplies.plainName(result.kit().name()));
                        default -> messages.send(player, "error");
                    }
                }));
    }

    private void runButtonCommands(Player player, KitMenuItem item, KitGuiSession.Slot slot, KitGuiSession session) {
        String playerName = player.getName() == null ? "" : player.getName();
        KitDefinition kit = slot.kitId() == null ? null : service.config().find(slot.kitId()).orElse(null);
        String kitName = kit == null ? slot.kitId() == null ? "" : slot.kitId() : KitsReplies.plainName(kit.name());
        for (String template : item.commands()) {
            String command = KitActions.replacePlaceholders(
                    template, playerName, kitName, slot.kitId() == null ? "" : slot.kitId());
            command = command.replace("<menu>", session.menuId())
                    .replace("<page>", String.valueOf(session.page() + 1))
                    .replace("<pages>", String.valueOf(session.totalPages()));
            if (command.startsWith("/")) {
                command = command.substring(1).trim();
            }
            if (command.isEmpty()) {
                continue;
            }
            try {
                boolean handled = item.runAsPlayer()
                        ? service.dispatchPlayerCommand(player, command)
                        : service.dispatchConsole(command);
                if (!handled) {
                    logger.warning("kits: menu button command returned false: " + command);
                }
            } catch (Throwable ex) {
                logger.log(Level.WARNING, "kits: menu button command failed: " + command, ex);
            }
        }
    }

    private void log(String action, Throwable error) {
        logger.log(Level.WARNING, "kits: GUI " + action + " failed", error);
    }
}
