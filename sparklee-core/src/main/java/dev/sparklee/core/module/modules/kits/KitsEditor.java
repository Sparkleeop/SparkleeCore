package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.Messages;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Admin edit GUI: toggles save instantly, text properties open a chat prompt
 * and every change is written atomically through {@link KitsAdminService}
 * before the open GUI refreshes.
 */
public final class KitsEditor {

    public static final String P_NAME = "name";
    public static final String P_COOLDOWN = "cooldown";
    public static final String P_PERMISSION = "permission";
    public static final String P_ONE_TIME = "one-time";
    public static final String P_AUTO_ARMOR = "auto-armor";
    public static final String P_AUTO_OFFHAND = "auto-offhand";
    public static final String P_DROP_ON_FULL = "drop-on-full";
    public static final String P_PRICE = "price";
    public static final String P_REQUIREMENTS = "requirements";
    public static final String P_ONE_TIME_REQUIREMENTS = "one-time-requirements";
    public static final String P_CLAIM_ACTIONS = "claim-actions";
    public static final String P_ERROR_ACTIONS = "error-actions";
    public static final String P_CLOSE = "close";

    private record Prompt(String kitId, String property, String label) {
    }

    private record Button(int slot, String property, Material material, String label, Map<String, String> extra) {
    }

    private static final List<Button> BUTTONS = List.of(
            new Button(10, P_NAME, Material.NAME_TAG, P_NAME, Map.of()),
            new Button(11, P_COOLDOWN, Material.CLOCK, P_COOLDOWN, Map.of()),
            new Button(12, P_PERMISSION, Material.IRON_BARS, P_PERMISSION, Map.of()),
            new Button(13, P_ONE_TIME, Material.BARRIER, P_ONE_TIME, Map.of()),
            new Button(14, P_AUTO_ARMOR, Material.DIAMOND_CHESTPLATE, P_AUTO_ARMOR, Map.of()),
            new Button(15, P_AUTO_OFFHAND, Material.SHIELD, P_AUTO_OFFHAND, Map.of()),
            new Button(19, P_DROP_ON_FULL, Material.HOPPER, P_DROP_ON_FULL, Map.of()),
            new Button(20, P_PRICE, Material.GOLD_INGOT, P_PRICE, Map.of()),
            new Button(21, P_REQUIREMENTS, Material.PAPER, P_REQUIREMENTS, Map.of()),
            new Button(22, P_ONE_TIME_REQUIREMENTS, Material.WRITABLE_BOOK, P_ONE_TIME_REQUIREMENTS, Map.of()),
            new Button(23, P_CLAIM_ACTIONS, Material.COMMAND_BLOCK, P_CLAIM_ACTIONS, Map.of()),
            new Button(24, P_ERROR_ACTIONS, Material.REDSTONE, P_ERROR_ACTIONS, Map.of()),
            new Button(28, displayProperty(KitDisplayState.DEFAULT), Material.CHEST, "display-default", Map.of()),
            new Button(29, displayProperty(KitDisplayState.NO_PERMISSION), Material.BARRIER, "display-no-permission",
                    Map.of()),
            new Button(30, displayProperty(KitDisplayState.COOLDOWN), Material.CLOCK, "display-cooldown", Map.of()),
            new Button(31, displayProperty(KitDisplayState.ONE_TIME_CLAIMED), Material.HOPPER,
                    "display-one-time-claimed", Map.of()),
            new Button(32, displayProperty(KitDisplayState.ONE_TIME_REQUIREMENTS), Material.WRITABLE_BOOK,
                    "display-one-time-requirements", Map.of()),
            new Button(49, P_CLOSE, Material.BOOK, "close", Map.of()));

    private final KitsService service;
    private final KitsAdminService admin;
    private final Messages messages;
    private final KitGuiView view;
    private final Logger logger;
    private final Map<UUID, Prompt> pending = new ConcurrentHashMap<>();

    public KitsEditor(KitsService service, KitsAdminService admin, Messages messages, KitGuiView view, Logger logger) {
        this.service = Objects.requireNonNull(service, "service");
        this.admin = Objects.requireNonNull(admin, "admin");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.view = Objects.requireNonNull(view, "view");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    private static String displayProperty(KitDisplayState state) {
        return "display:" + state.configKey();
    }

    public boolean hasPendingPrompt(Player player) {
        return pending.containsKey(player.getUniqueId());
    }

    public void clearPending(Player player) {
        pending.remove(player.getUniqueId());
    }

    /** Opens the edit GUI for a kit; sends a clear error when the kit does not exist. */
    public boolean open(Player player, String rawKitId) {
        KitDefinition kit = service.config().find(rawKitId).orElse(null);
        if (kit == null) {
            messages.send(player, "admin.kit-not-found", "kit", rawKitId == null ? "" : rawKitId.trim());
            return false;
        }
        view.openEditor(player, buildSession(player, kit));
        return true;
    }

    public void open(Player player, KitDefinition kit) {
        view.openEditor(player, buildSession(player, kit));
    }

    /** Builds the edit GUI model for a kit. */
    public KitEditSession buildSession(Player player, KitDefinition kit) {
        Component title = messages.get(player, "edit.title", "kit", KitsReplies.plainName(kit.name()));
        List<KitEditSession.Slot> slots = new ArrayList<>();
        for (Button button : BUTTONS) {
            String value = currentValue(kit, button.property());
            Component name = messages.get(player, "edit.button." + button.label());
            List<Component> lore = new ArrayList<>();
            lore.add(messages.get(player, "edit.value", "value", value));
            if (!button.property().equals(P_CLOSE)) {
                lore.add(messages.get(player, "edit.hint"));
            }
            slots.add(new KitEditSession.Slot(
                    button.slot(), button.material(), name, lore, button.property(), value));
        }
        return new KitEditSession(kit.id(), title, 54, slots);
    }

    static String currentValue(KitDefinition kit, String property) {
        if (property.startsWith("display:")) {
            KitDisplayState state = KitDisplayState.fromKey(property.substring("display:".length()));
            if (state == null) {
                return "";
            }
            KitDisplay display = kit.displayFor(state);
            return formatDisplay(display);
        }
        return switch (property) {
            case P_NAME -> kit.name();
            case P_COOLDOWN -> kit.cooldownSeconds() + "s";
            case P_PERMISSION -> kit.permission().isEmpty() ? "none" : kit.permission();
            case P_ONE_TIME -> String.valueOf(kit.oneTime());
            case P_AUTO_ARMOR -> String.valueOf(kit.autoArmor());
            case P_AUTO_OFFHAND -> String.valueOf(kit.autoOffhand());
            case P_DROP_ON_FULL -> kit.dropOnFull() == null ? "inherit" : String.valueOf(kit.dropOnFull());
            case P_PRICE -> KitsAdminService.money(kit.price());
            case P_REQUIREMENTS -> formatRequirements(kit.requirements().stream()
                    .filter(requirement -> !requirement.oneTime()).toList());
            case P_ONE_TIME_REQUIREMENTS -> formatRequirements(kit.requirements().stream()
                    .filter(KitRequirement::oneTime).toList());
            case P_CLAIM_ACTIONS -> formatActions(kit.claimActions());
            case P_ERROR_ACTIONS -> formatActions(kit.errorActions());
            case P_CLOSE -> "close";
            default -> "";
        };
    }

    private static String formatRequirements(List<KitRequirement> requirements) {
        if (requirements.isEmpty()) {
            return "none";
        }
        List<String> parts = new ArrayList<>();
        for (KitRequirement requirement : requirements) {
            parts.add(requirement.oneTime()
                    ? "[one-time] " + KitRequirement.describe(
                    requirement.expression(), requirement.operator(), requirement.expected())
                    : KitRequirement.describe(requirement.expression(), requirement.operator(), requirement.expected()));
        }
        return String.join("; ", parts);
    }

    private static String formatActions(List<KitAction> actions) {
        if (actions.isEmpty()) {
            return "none";
        }
        List<String> parts = new ArrayList<>();
        for (KitAction action : actions) {
            parts.add(action.type().configKey() + " " + switch (action.type()) {
                case CONSOLE, PLAYER -> action.value();
                case MESSAGE, ACTIONBAR -> action.value();
                case SOUND -> action.value() + " " + action.volume() + " " + action.pitch();
                case TITLE -> action.subtitle().isEmpty()
                        ? action.value()
                        : action.value() + " | " + action.subtitle();
            });
        }
        return String.join("; ", parts);
    }

    static String formatDisplay(KitDisplay display) {
        String name = display.name() == null ? "-" : display.name();
        String status = display.status() == null || display.status().isBlank() ? "-" : display.status();
        String lore = display.lore().isEmpty() ? "-" : String.join("; ", display.lore());
        return display.material().name() + " | " + name + " | " + status + " | " + lore;
    }

    /** Routes a click in the edit GUI. Entity thread only. */
    public void handleClick(Player player, KitEditSession session, int rawSlot) {
        KitEditSession.Slot slot = session.slotAt(rawSlot);
        if (slot == null || slot.property() == null) {
            return;
        }
        pending.remove(player.getUniqueId());
        if (slot.property().equals(P_CLOSE)) {
            player.closeInventory();
            return;
        }
        KitDefinition kit = service.config().find(session.kitId()).orElse(null);
        if (kit == null) {
            player.closeInventory();
            messages.send(player, "admin.kit-not-found", "kit", session.kitId());
            return;
        }
        try {
            switch (slot.property()) {
                case P_ONE_TIME -> save(player, kit.withOneTime(!kit.oneTime()), slot.property());
                case P_AUTO_ARMOR -> save(player, kit.withAutoArmor(!kit.autoArmor()), slot.property());
                case P_AUTO_OFFHAND -> save(player, kit.withAutoOffhand(!kit.autoOffhand()), slot.property());
                case P_DROP_ON_FULL -> {
                    Boolean next = switch (kit.dropOnFull() == null ? 0 : kit.dropOnFull() ? 1 : 2) {
                        case 0 -> Boolean.TRUE;
                        case 1 -> Boolean.FALSE;
                        default -> null;
                    };
                    save(player, kit.withDropOnFull(next), slot.property());
                }
                default -> {
                    pending.put(player.getUniqueId(),
                            new Prompt(kit.id(), slot.property(), slot.property()));
                    player.closeInventory();
                    messages.send(player, "edit.prompt", "property", slot.property(), "kit", kit.id());
                }
            }
        } catch (Throwable ex) {
            reportFailure(player, kit, ex);
        }
    }

    /** Applies a pending chat prompt value. Entity thread only. */
    public void handleChatInput(Player player, String rawInput) {
        Prompt prompt = pending.remove(player.getUniqueId());
        if (prompt == null) {
            return;
        }
        String input = rawInput == null ? "" : rawInput.trim();
        KitDefinition kit = service.config().find(prompt.kitId()).orElse(null);
        if (kit == null) {
            messages.send(player, "admin.kit-not-found", "kit", prompt.kitId());
            return;
        }
        if (input.equalsIgnoreCase("cancel")) {
            messages.send(player, "edit.cancelled", "kit", kit.id());
            open(player, kit);
            return;
        }
        try {
            KitDefinition updated = applyInput(kit, prompt.property(), input);
            save(player, updated, prompt.property());
        } catch (Throwable ex) {
            reportFailure(player, kit, ex);
        }
    }

    /** Pure property parser used by the chat prompts and unit tests. */
    public static KitDefinition applyInput(KitDefinition kit, String property, String rawInput) {
        String input = rawInput == null ? "" : rawInput.trim();
        if (property.startsWith("display:")) {
            KitDisplayState state = KitDisplayState.fromKey(property.substring("display:".length()));
            if (state == null) {
                throw new IllegalArgumentException("unknown display state '" + property + "'");
            }
            return kit.withDisplay(state, parseDisplay(input, property));
        }
        switch (property) {
            case P_NAME -> {
                if (input.isEmpty()) {
                    throw new IllegalArgumentException("kit name must not be blank");
                }
                return kit.withName(input);
            }
            case P_COOLDOWN -> {
                long seconds;
                try {
                    seconds = Long.parseLong(input);
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("cooldown must be a whole number of seconds");
                }
                if (seconds < 0 || seconds > KitsConfig.MAX_COOLDOWN_SECONDS) {
                    throw new IllegalArgumentException("cooldown must be between 0 and "
                            + KitsConfig.MAX_COOLDOWN_SECONDS + " seconds");
                }
                return kit.withCooldownSeconds(seconds);
            }
            case P_PERMISSION -> {
                return kit.withPermission(KitsConfig.normalizePermissionInput(input));
            }
            case P_PRICE -> {
                double price;
                try {
                    price = Double.parseDouble(input);
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("price must be a number (0 disables the price)");
                }
                if (!Double.isFinite(price) || price < 0d) {
                    throw new IllegalArgumentException("price must be zero or positive");
                }
                return kit.withPrice(price);
            }
            case P_REQUIREMENTS -> {
                if (input.isEmpty() || input.equals("-") || input.equalsIgnoreCase("none")) {
                    return kit.withRequirements(kit.requirements().stream()
                            .filter(KitRequirement::oneTime).toList());
                }
                List<KitRequirement> next = new ArrayList<>(kit.requirements().stream()
                        .filter(KitRequirement::oneTime).toList());
                next.addAll(parseRequirements(input, false, "requirements"));
                return kit.withRequirements(next);
            }
            case P_ONE_TIME_REQUIREMENTS -> {
                List<KitRequirement> next = new ArrayList<>(kit.requirements().stream()
                        .filter(requirement -> !requirement.oneTime()).toList());
                if (!(input.isEmpty() || input.equals("-") || input.equalsIgnoreCase("none"))) {
                    next.addAll(parseRequirements(input, true, "one-time-requirements"));
                }
                return kit.withRequirements(next);
            }
            case P_CLAIM_ACTIONS -> {
                return kit.withClaimActions(parseActions("claim",
                        input.isEmpty() || input.equals("-") || input.equalsIgnoreCase("none")
                                ? "" : input));
            }
            case P_ERROR_ACTIONS -> {
                return kit.withErrorActions(parseActions("error",
                        input.isEmpty() || input.equals("-") || input.equalsIgnoreCase("none")
                                ? "" : input));
            }
            default -> throw new IllegalArgumentException("property '" + property + "' cannot be edited");
        }
    }

    private static List<KitRequirement> parseRequirements(String input, boolean forceOneTime, String where) {
        List<KitRequirement> out = new ArrayList<>();
        for (String part : input.split(";")) {
            String expression = part.trim();
            if (expression.isEmpty()) {
                continue;
            }
            KitRequirement parsed = KitsConfig.parseRequirementExpression(expression, where);
            if (forceOneTime && !parsed.oneTime()) {
                parsed = new KitRequirement(parsed.expression(), parsed.operator(), parsed.expected(),
                        true, parsed.message(), parsed.raw());
            }
            out.add(parsed);
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException(where + " must contain at least one comparison or 'none'");
        }
        return List.copyOf(out);
    }

    private static List<KitAction> parseActions(String kind, String input) {
        if (input.isEmpty()) {
            return List.of();
        }
        List<KitAction> out = new ArrayList<>();
        for (String part : input.split(";")) {
            String entry = part.trim();
            if (entry.isEmpty()) {
                continue;
            }
            int space = firstWhitespace(entry);
            if (space < 0) {
                throw new IllegalArgumentException("action '" + entry
                        + "' must look like 'message &aHello' or 'console give <player> diamond 1'");
            }
            String type = entry.substring(0, space).trim();
            String value = entry.substring(space + 1).trim();
            out.add(KitsConfig.parseActionInput(kind, type, value, kind + " actions"));
        }
        return List.copyOf(out);
    }

    private static int firstWhitespace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    static KitDisplay parseDisplay(String input, String where) {
        String[] parts = input.split("\\|", -1);
        if (parts.length < 2 || parts.length > 4) {
            throw new IllegalArgumentException(where + " must look like 'MATERIAL | name | status | lore1; lore2'");
        }
        Material material = Material.matchMaterial(parts[0].trim(), false);
        // Enum-level checks keep the editor usable headlessly; the server-side
        // item-registry check runs in KitsAdminService#validateKit on save/enable.
        boolean air = material != null
                && (material.name().equals("AIR") || material.name().endsWith("_AIR"));
        if (material == null || material.isLegacy() || air) {
            throw new IllegalArgumentException("display material '" + parts[0].trim()
                    + "' is not a valid item material");
        }
        String name = field(parts, 1);
        String status = field(parts, 2);
        List<String> lore = new ArrayList<>();
        if (parts.length >= 4) {
            String rawLore = parts[3].trim();
            if (!rawLore.isEmpty() && !rawLore.equals("-")) {
                for (String line : rawLore.split(";")) {
                    lore.add(line.trim());
                }
            }
        }
        return new KitDisplay(material, name, lore, status);
    }

    private static String field(String[] parts, int index) {
        if (index >= parts.length) {
            return null;
        }
        String value = parts[index].trim();
        if (value.isEmpty() || value.equals("-")) {
            return null;
        }
        return value;
    }

    private void save(Player player, KitDefinition updated, String property) {
        try {
            admin.saveKit(updated);
            messages.send(player, "edit.saved-value",
                    "kit", updated.id(), "property", property);
            open(player, updated);
        } catch (Throwable ex) {
            reportFailure(player, updated, ex);
        }
    }

    private void reportFailure(Player player, KitDefinition kit, Throwable ex) {
        String reason = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        logger.log(java.util.logging.Level.WARNING,
                "kits: edit of kit '" + kit.id() + "' failed; keeping previous state", ex);
        messages.send(player, "edit.failed", "kit", kit.id(), "reason", reason);
        KitDefinition old = service.config().find(kit.id()).orElse(null);
        if (old != null) {
            open(player, old);
        }
    }
}
