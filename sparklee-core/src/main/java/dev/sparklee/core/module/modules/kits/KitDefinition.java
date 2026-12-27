package dev.sparklee.core.module.modules.kits;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * One configured kit. Includes the original v1 properties plus v2 defaults,
 * requirements, actions, auto-equip flags, drop-on-full override, category and
 * per-state display items.
 */
public record KitDefinition(
        String id,
        String name,
        KitIcon icon,
        List<KitItem> items,
        List<String> commands,
        long cooldownSeconds,
        boolean oneTime,
        String permission,
        int order,
        Integer slot,
        String category,
        boolean autoArmor,
        boolean autoOffhand,
        Boolean dropOnFull,
        double price,
        List<KitRequirement> requirements,
        List<KitAction> claimActions,
        List<KitAction> errorActions,
        Map<KitDisplayState, KitDisplay> displays) {

    public KitDefinition {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("kit id must not be blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("kit '" + id + "' name must not be blank");
        }
        Objects.requireNonNull(icon, "icon");
        Objects.requireNonNull(items, "items");
        if (items.isEmpty()) {
            throw new IllegalArgumentException("kit '" + id + "' must have at least one item");
        }
        commands = commands == null ? List.of() : List.copyOf(commands);
        if (cooldownSeconds < 0) {
            throw new IllegalArgumentException("kit '" + id + "' cooldown-seconds must not be negative");
        }
        permission = Objects.requireNonNull(permission, "permission");
        if (slot != null && (slot < 0 || slot >= KitsConfig.MAX_KITS)) {
            throw new IllegalArgumentException(
                    "kit '" + id + "' slot must be between 0 and " + (KitsConfig.MAX_KITS - 1));
        }
        category = category == null || category.isBlank() ? "default" : category.trim();
        if (!Double.isFinite(price) || price < 0d) {
            throw new IllegalArgumentException("kit '" + id + "' price must be zero or positive");
        }
        requirements = requirements == null ? List.of() : List.copyOf(requirements);
        claimActions = claimActions == null ? List.of() : List.copyOf(claimActions);
        errorActions = errorActions == null ? List.of() : List.copyOf(errorActions);
        if (displays == null || displays.isEmpty()) {
            displays = Map.of();
        } else {
            EnumMap<KitDisplayState, KitDisplay> copy = new EnumMap<>(KitDisplayState.class);
            copy.putAll(displays);
            displays = Collections.unmodifiableMap(copy);
        }
    }

    /** Historical v1 constructor kept for source compatibility. */
    public KitDefinition(
            String id,
            String name,
            KitIcon icon,
            List<KitItem> items,
            List<String> commands,
            long cooldownSeconds,
            boolean oneTime,
            String permission,
            int order,
            Integer slot) {
        this(id, name, icon, items, commands, cooldownSeconds, oneTime, permission, order, slot,
                "default", false, false, null, 0d, List.of(), List.of(), List.of(), Map.of());
    }

    /** Cooldown in milliseconds. */
    public long cooldownMillis() {
        return cooldownSeconds * 1000L;
    }

    /** Whether a per-kit permission is required in addition to the base use permission. */
    public boolean requiresPermission() {
        return !permission.isEmpty();
    }

    /** Effective full-inventory behavior: per-kit override, else the module default. */
    public boolean effectiveDropOnFull(boolean globalDefault) {
        return dropOnFull != null ? dropOnFull : globalDefault;
    }

    /** Configured display for a state, falling back to the default display/icon. */
    public KitDisplay displayFor(KitDisplayState state) {
        Objects.requireNonNull(state, "state");
        KitDisplay display = displays.get(state);
        if (display != null) {
            return display;
        }
        KitDisplay fallback = displays.get(KitDisplayState.DEFAULT);
        return fallback != null ? fallback : KitDisplay.fromIcon(icon);
    }

    /** Whether a state has its own configured display override. */
    public boolean hasConfiguredDisplay(KitDisplayState state) {
        return displays.containsKey(state);
    }

    /** The default display item; this is also the kit icon in editable form. */
    public KitDisplay defaultDisplay() {
        return displayFor(KitDisplayState.DEFAULT);
    }

    public KitDefinition withName(String value) {
        return copy(d -> new KitDefinition(id, value, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withIcon(KitIcon value) {
        return copy(d -> new KitDefinition(id, name, value, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withItems(List<KitItem> value) {
        return copy(d -> new KitDefinition(id, name, icon, value, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withCommands(List<String> value) {
        return copy(d -> new KitDefinition(id, name, icon, items, value, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withCooldownSeconds(long value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, value, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withOneTime(boolean value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, value,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withPermission(String value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                value, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withOrder(int value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, value, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withSlot(Integer value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, value, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withCategory(String value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, value, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withAutoArmor(boolean value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, value, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withAutoOffhand(boolean value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, value, dropOnFull, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withDropOnFull(Boolean value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, value, price,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withPrice(double value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, value,
                requirements, claimActions, errorActions, displays));
    }

    public KitDefinition withRequirements(List<KitRequirement> value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                value, claimActions, errorActions, displays));
    }

    public KitDefinition withClaimActions(List<KitAction> value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, value, errorActions, displays));
    }

    public KitDefinition withErrorActions(List<KitAction> value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, value, displays));
    }

    public KitDefinition withDisplays(Map<KitDisplayState, KitDisplay> value) {
        return copy(d -> new KitDefinition(id, name, icon, items, commands, cooldownSeconds, oneTime,
                permission, order, slot, category, autoArmor, autoOffhand, dropOnFull, price,
                requirements, claimActions, errorActions, value));
    }

    public KitDefinition withDisplay(KitDisplayState state, KitDisplay display) {
        EnumMap<KitDisplayState, KitDisplay> next = new EnumMap<>(KitDisplayState.class);
        if (displays != null) {
            next.putAll(displays);
        }
        next.put(state, display);
        return withDisplays(next);
    }

    private KitDefinition copy(UnaryOperator<KitDefinition> change) {
        return change.apply(this);
    }
}
