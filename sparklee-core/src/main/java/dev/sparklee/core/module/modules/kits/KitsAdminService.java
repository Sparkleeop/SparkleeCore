package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.module.modules.economy.EconomyService;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * Validated, atomic kit mutations used by {@code /kit create}, {@code /kit
 * edit} and {@code /kit delete}. Every mutation builds and validates the next
 * configuration fully, writes it atomically to disk and only then swaps the
 * in-memory state; on any failure both the file and the live state stay as
 * they were.
 */
public final class KitsAdminService {

    /** Writes the whole kits configuration; injectable so tests can fail writes. */
    @FunctionalInterface
    public interface ConfigWriter {
        void write(Path configFile, KitsConfig config) throws IOException;
    }

    private final Path configFile;
    private final Supplier<KitsConfig> current;
    private final Consumer<KitsConfig> apply;
    private final ConfigWriter writer;
    private final EconomyService economy;
    private final KitItemFactory itemFactory;
    private final Logger logger;

    public KitsAdminService(
            Path configFile,
            Supplier<KitsConfig> current,
            Consumer<KitsConfig> apply,
            ConfigWriter writer,
            EconomyService economy,
            KitItemFactory itemFactory,
            Logger logger) {
        this.configFile = Objects.requireNonNull(configFile, "configFile");
        this.current = Objects.requireNonNull(current, "current");
        this.apply = Objects.requireNonNull(apply, "apply");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.economy = economy;
        this.itemFactory = Objects.requireNonNull(itemFactory, "itemFactory");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Whether an economy provider is usable for priced kits right now. */
    public boolean economyAvailable() {
        return economy != null && economy.available();
    }

    /** Plain money text for messages and error reasons. */
    public static String money(double amount) {
        if (amount == Math.rint(amount) && Math.abs(amount) < 1e15) {
            return String.valueOf((long) amount);
        }
        return String.format(Locale.ROOT, "%.2f", amount);
    }

    /**
     * Fails with a clear reason when any configured kit costs money but no
     * active economy provider is available. Shared by module enable and reload.
     */
    public static void requireEconomyForPrices(KitsConfig config, EconomyService economy) {
        boolean available = economy != null && economy.available();
        if (available) {
            return;
        }
        Optional<KitDefinition> priced = config.firstPricedKit();
        if (priced.isPresent()) {
            KitDefinition kit = priced.get();
            throw new IllegalStateException("kits: kit '" + kit.id() + "' costs " + money(kit.price())
                    + " but no active economy provider is available (enable the economy feature with a provider)");
        }
    }

    /**
     * Builds the kit definition for {@code /kit create}. Existing kits keep
     * their configured properties and get the new item list; new kits receive
     * the current {@code defaults} section.
     */
    public KitDefinition buildCaptured(String kitId, PlayerInventory inventory) {
        Objects.requireNonNull(kitId, "kitId");
        Objects.requireNonNull(inventory, "inventory");
        List<KitItem> items = capture(inventory);
        if (items.isEmpty()) {
            throw new IllegalArgumentException("the admin inventory has no items to capture");
        }
        Optional<KitDefinition> existing = current.get().find(kitId);
        if (existing.isPresent()) {
            return existing.get().withItems(items);
        }
        KitsConfig config = current.get();
        KitDefaults defaults = config.defaults();
        Material iconMaterial = items.get(0).material();
        return new KitDefinition(
                kitId,
                kitId,
                new KitIcon(iconMaterial, null, List.of()),
                items,
                List.of(),
                defaults.cooldownSeconds(),
                defaults.oneTime(),
                defaults.resolvePermission(kitId),
                0,
                null,
                "default",
                defaults.autoArmor(),
                defaults.autoOffhand(),
                defaults.dropOnFull(),
                defaults.price(),
                defaults.requirements(),
                defaults.claimActions(),
                defaults.errorActions(),
                defaults.displays());
    }

    /** Captures every non-empty storage stack with its complete serialized item data. */
    public List<KitItem> capture(PlayerInventory inventory) {
        ItemStack[] contents = inventory.getStorageContents();
        if (contents == null) {
            return List.of();
        }
        List<KitItem> items = new ArrayList<>();
        for (ItemStack stack : contents) {
            if (stack == null || stack.isEmpty() || stack.getAmount() <= 0) {
                continue;
            }
            items.add(captureItem(stack));
        }
        return List.copyOf(items);
    }

    private static KitItem captureItem(ItemStack stack) {
        Map<String, Object> data = KitItemSerialization.serialize(stack);
        Material material = resolveMaterial(stack, data);
        int amount = Math.max(1, stack.getAmount());
        return new KitItem(material, amount, null, List.of(), Map.of(), null, false, null, false, data);
    }

    private static Material resolveMaterial(ItemStack stack, Map<String, Object> data) {
        Material material = null;
        try {
            material = stack.getType();
        } catch (RuntimeException ignored) {
            // Test doubles may not carry a server material; fall back to serialized type.
        }
        if (material == null || isAirName(material)) {
            Object type = data.get("type");
            if (type != null) {
                material = Material.matchMaterial(String.valueOf(type));
            }
        }
        if (material == null || isAirName(material)) {
            throw new IllegalArgumentException("captured item has no resolvable material");
        }
        return material;
    }

    /** Enum-level air check: {@code Material.isAir()} needs a live server registry. */
    private static boolean isAirName(Material material) {
        return material.name().equals("AIR") || material.name().endsWith("_AIR");
    }

    /**
     * Validates, persists and applies {@code kit}. Returns the new in-memory
     * configuration; on failure throws and leaves file and state unchanged.
     */
    public KitsConfig saveKit(KitDefinition kit) throws IOException {
        Objects.requireNonNull(kit, "kit");
        if (!KitsConfig.validNewKitId(kit.id())) {
            throw new IllegalArgumentException("kit id '" + kit.id()
                    + "' must use lowercase letters, digits, '_' or '-' (1-32 characters)"
                    + " and not be reserved for /kit subcommands");
        }
        KitsConfig old = current.get();
        LinkedHashMap<String, KitDefinition> next = new LinkedHashMap<>(old.kits());
        next.put(kit.id(), kit);
        KitsConfig candidate;
        try {
            candidate = new KitsConfig(next, old.settings(), old.defaults());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "kit '" + kit.id() + "' cannot be saved: " + ex.getMessage(), ex);
        }
        requireEconomyForPrices(candidate, economy);
        validateKit(candidate, kit);
        writer.write(configFile, candidate);
        apply.accept(candidate);
        return candidate;
    }

    /** Deletes a kit from the config atomically. */
    public KitsConfig deleteKit(String kitId) throws IOException {
        KitsConfig old = current.get();
        Optional<KitDefinition> existing = old.find(kitId);
        if (existing.isEmpty()) {
            throw new IllegalArgumentException("no kit with id " + kitId);
        }
        String id = existing.get().id();
        LinkedHashMap<String, KitDefinition> next = new LinkedHashMap<>(old.kits());
        next.remove(id);
        KitsConfig candidate;
        try {
            candidate = new KitsConfig(next, old.settings(), old.defaults());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("kit '" + id + "' cannot be deleted: " + ex.getMessage(), ex);
        }
        writer.write(configFile, candidate);
        apply.accept(candidate);
        return candidate;
    }

    /** Runs the same live validation the module performs on enable. */
    public void validateKit(KitsConfig config, KitDefinition kit) {
        try {
            itemFactory.create(kit, null);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("kits: invalid kit '" + kit.id() + "': " + ex.getMessage(), ex);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("kits: cannot build items for kit '" + kit.id()
                    + "': " + ex.getMessage(), ex);
        }
        if (Bukkit.getServer() != null) {
            requireItem("item icon", kit.icon().material());
            for (Map.Entry<KitDisplayState, KitDisplay> entry : kit.displays().entrySet()) {
                requireItem("display " + entry.getKey().configKey(), entry.getValue().material());
            }
        }
    }

    /** Validates every configured kit in {@code config}. */
    public void validateAll(KitsConfig config) {
        for (KitDefinition kit : config.ordered()) {
            validateKit(config, kit);
        }
    }

    private static void requireItem(String where, Material material) {
        if (material == null || !material.isItem()) {
            throw new IllegalStateException("kits: kit material " + where + " "
                    + (material == null ? "null" : material.name()) + " is not a valid item");
        }
    }

    public Path configFile() {
        return configFile;
    }

    public Logger logger() {
        return logger;
    }
}
