package dev.sparklee.core.module.modules.shop;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in shop module: configurable chest shops, /sell, /sellgui, /worth and
 * per-player price modifiers. Enabled with {@code features/shop.yml}; money
 * comes from the shared {@link EconomyService} socket published by economy.
 */
public final class ShopModule implements SparkleeModule {

    public static final String ID = "shop";
    private static final List<String> COMMANDS = List.of("shop", "sell", "sellgui", "worth");

    private final AtomicReference<ShopState> state = new AtomicReference<>();
    private SparkleeScheduler scheduler;
    private Logger logger;
    private TextService textService;
    private EconomyService economyService;
    private Path pluginFolder;
    private Path configFile;
    private ModifierService modifiers;
    private TransactionLog transactionLog;
    private ShopController controller;
    private ShopCommands commands;
    private ShopListeners listeners;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("shop needs the shared text service, which is not available");
        }
        DatabaseService database = context.service(DatabaseService.class);
        if (database == null) {
            throw new IllegalStateException("shop needs the shared database service, which is not available");
        }
        EconomyService economy = context.service(EconomyService.class);
        if (economy == null) {
            throw new IllegalStateException(
                    "shop needs the shared economy service, which is not available (enable the economy feature)");
        }
        if (!economy.available()) {
            throw new IllegalStateException(
                    "shop needs an active economy provider from the economy feature, but economy did not start");
        }
        this.scheduler = context.scheduler();
        this.logger = context.logger();
        this.textService = text;
        this.economyService = economy;
        this.configFile = context.configFile();
        this.pluginFolder = pluginFolder(context.dataFolder());

        ShopConfig config;
        try {
            config = ShopConfig.loadOrCreate(configFile);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + configFile, ex);
        }
        ShopRegistry registry;
        try {
            registry = ShopLoader.load(pluginFolder, config);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot load shop files from "
                    + pluginFolder.resolve(config.shopsFolder()), ex);
        }
        ShopState initial = buildState(config, registry);
        validateLiveItems(initial);

        this.modifiers = new ModifierService(new PriceModifiers.Store(database));
        this.modifiers.load().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING,
                        "could not prepare the shop modifiers table; modifiers will read as 1.0 until fixed", error);
            } else {
                context.logger().info("shop modifiers table ready (" + modifiers.store().table() + ", "
                        + database.type().name().toLowerCase(Locale.ROOT) + ")");
            }
        });
        this.transactionLog = new TransactionLog(pluginFolder, context.logger(), task -> {
            context.scheduler().executeAsync(task);
            return null;
        });
        this.state.set(initial);
        this.controller = new ShopController(
                state::get, economy, modifiers, transactionLog,
                context.scheduler(), context.logger(),
                new BukkitShopView(state::get), SellCatalog::bukkitKey);
        this.commands = new ShopCommands(
                controller, modifiers, state::get, context.scheduler(), context.logger(), this::reload);
        this.listeners = new ShopListeners(controller);
        bindCommands();
        registerListeners();
        context.logger().info("shop enabled (provider " + economy.id() + ", " + registry.size()
                + " shops, " + registry.itemCount() + " items, default shop " + config.defaultShop() + ")");
    }

    @Override
    public void onDisable(ModuleContext context) {
        releaseCommands();
        unregisterListeners();
        if (controller != null) {
            controller.deactivate();
        }
    }

    private Path pluginFolder(Path moduleDataFolder) {
        // ModuleContext.dataFolder() is <plugin>/features/shop.
        if (moduleDataFolder != null && moduleDataFolder.getParent() != null
                && moduleDataFolder.getParent().getParent() != null) {
            return moduleDataFolder.getParent().getParent();
        }
        return moduleDataFolder == null ? Path.of(".") : moduleDataFolder;
    }

    private ShopState buildState(ShopConfig config, ShopRegistry registry) {
        Messages messages = textService.bundle(ID);
        ShopItemFactory items = new BukkitShopItemFactory(messages);
        SellCatalog catalog = new SellCatalog(registry, SellCatalog::bukkitKey);
        double buyHint = 1.0d;
        double sellHint = 1.0d;
        return new ShopState(config, registry, catalog, messages, items,
                economyService::format, buyHint, sellHint);
    }

    /** Reloads config, language bundle and shops atomically; keeps old state on any failure. */
    public boolean reload(CommandSender sender) {
        ShopState old = state.get();
        if (old == null) {
            return false;
        }
        try {
            ShopConfig newConfig = ShopConfig.loadOrCreate(configFile);
            ShopRegistry newRegistry = ShopLoader.load(pluginFolder, newConfig);
            TextService freshText = new TextService(pluginFolder, logger, textService.language());
            freshText.load();
            Messages newMessages = freshText.bundle(ID);
            ShopItemFactory newItems = new BukkitShopItemFactory(newMessages);
            ShopState candidate = new ShopState(newConfig, newRegistry,
                    new SellCatalog(newRegistry, SellCatalog::bukkitKey), newMessages,
                    newItems, economyService::format, 1.0d, 1.0d);
            validateLiveItems(candidate);
            state.set(candidate);
            candidate.messages().send(sender, "reload.success",
                    "shops", String.valueOf(newRegistry.size()),
                    "items", String.valueOf(newRegistry.itemCount()));
            logger.info("shop reloaded (" + newRegistry.size() + " shops, "
                    + newRegistry.itemCount() + " items)");
            return true;
        } catch (Throwable ex) {
            String reason = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            logger.log(Level.WARNING, "shop reload failed; keeping the previous configuration", ex);
            old.messages().send(sender, "reload.failed", "reason", reason);
            return false;
        }
    }

    private void validateLiveItems(ShopState candidate) {
        if (Bukkit.getServer() == null) {
            return;
        }
        ShopConfig config = candidate.config();
        requireItem("features/shop.yml main-menu.filler", config.mainMenu().filler().material());
        requireItem("features/shop.yml main-menu.previous-page", config.mainMenu().previousPage().material());
        requireItem("features/shop.yml main-menu.next-page", config.mainMenu().nextPage().material());
        requireItem("features/shop.yml main-menu.back", config.mainMenu().back().material());
        requireItem("features/shop.yml main-menu.close", config.mainMenu().close().material());
        requireItem("features/shop.yml sell.confirm-icon", config.sell().confirmIcon().material());
        requireItem("features/shop.yml sell.cancel-icon", config.sell().cancelIcon().material());
        requireItem("features/shop.yml sell.filler", config.sell().filler().material());
        requireItem("features/shop.yml worth.filler", config.worth().filler().material());
        requireItem("features/shop.yml amount-menu.filler", config.amountMenu().filler().material());
        requireItem("features/shop.yml amount-menu.confirm-icon", config.amountMenu().confirmIcon().material());
        requireItem("features/shop.yml amount-menu.cancel-icon", config.amountMenu().cancelIcon().material());
        requireItem("features/shop.yml amount-menu.plus-icon", config.amountMenu().plusIcon().material());
        requireItem("features/shop.yml amount-menu.minus-icon", config.amountMenu().minusIcon().material());
        requireItem("features/shop.yml amount-menu.preset-icon", config.amountMenu().presetIcon().material());
        for (ShopDefinition shop : candidate.registry().shops()) {
            String where = "shop file '" + shop.id() + ".yml'";
            requireItem(where + " icon", shop.icon().material());
            requireItem(where + " filler", shop.filler().material());
            for (ShopItem item : shop.items()) {
                requireItem(where + " item '" + item.id() + "' display", item.display().material());
                requireItem(where + " item '" + item.id() + "' product", item.product().material());
            }
        }
    }

    private static void requireItem(String where, Material material) {
        if (material == null || !material.isItem()) {
            throw new IllegalStateException("shop: " + where + " material "
                    + (material == null ? "null" : material.name()) + " is not an item");
        }
    }

    private void bindCommands() {
        if (Bukkit.getServer() == null) {
            return;
        }
        JavaPlugin plugin = corePlugin();
        for (String name : COMMANDS) {
            PluginCommand command = plugin.getCommand(name);
            if (command == null) {
                throw new IllegalStateException("command '/" + name + "' is missing from plugin.yml");
            }
            command.setExecutor(commands);
            command.setTabCompleter(commands);
        }
    }

    private void releaseCommands() {
        if (Bukkit.getServer() == null) {
            return;
        }
        Plugin plugin = Bukkit.getPluginManager().getPlugin("SparkleeCore");
        if (!(plugin instanceof JavaPlugin javaPlugin)) {
            return;
        }
        for (String name : COMMANDS) {
            PluginCommand command = javaPlugin.getCommand(name);
            if (command != null) {
                command.setExecutor(null);
                command.setTabCompleter(null);
            }
        }
    }

    private void registerListeners() {
        if (Bukkit.getServer() == null) {
            return;
        }
        Bukkit.getPluginManager().registerEvents(listeners, corePlugin());
    }

    private void unregisterListeners() {
        if (listeners == null || Bukkit.getServer() == null) {
            return;
        }
        try {
            HandlerList.unregisterAll(listeners);
        } catch (Throwable ignored) {
            // Plugin unload will drop remaining handlers anyway.
        }
    }

    private static JavaPlugin corePlugin() {
        if (Bukkit.getServer() != null) {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("SparkleeCore");
            if (plugin instanceof JavaPlugin javaPlugin) {
                return javaPlugin;
            }
        }
        throw new IllegalStateException("SparkleeCore plugin is not available to register shop commands");
    }

    /** Current immutable state, for tests/diagnostics. */
    ShopState state() {
        return state.get();
    }

    ModifierService modifiers() {
        return modifiers;
    }
}
