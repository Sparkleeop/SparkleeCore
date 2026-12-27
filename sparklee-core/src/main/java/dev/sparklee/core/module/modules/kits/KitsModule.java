package dev.sparklee.core.module.modules.kits;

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
import java.util.Map;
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
 * Built-in kits module: configurable multi-menu kits with permissions,
 * cooldowns, one-time claims, requirements, prices, claim/error actions,
 * per-state displays, auto-equip, drop-on-full and a first-join kit.
 * Definitions live under {@code kits} in {@code features/kits.yml}; menus live
 * in menu files (default {@code plugins/SparkleeCore/kits/*.yml}); no kit is
 * enabled by default. Claim state and the first-join marker live in the
 * prefixed {@code sparklee_kits} and {@code sparklee_kits_first_join} tables.
 */
public final class KitsModule implements SparkleeModule {

    public static final String ID = "kits";
    public static final String PERMISSION_USE = "sparklee.kits.use";
    public static final String PERMISSION_ADMIN = "sparklee.kits.admin";
    private static final List<String> COMMANDS = List.of("kits", "kit");

    private final KitItemFactory itemFactoryOverride;
    private volatile KitsService service;
    private volatile KitsCommands commands;
    private volatile KitsListeners listeners;
    private volatile KitsGuiController gui;
    private volatile KitsEditor editor;
    private volatile KitsAdminService admin;
    private volatile KitMenus menus;
    private volatile Messages messages;
    private volatile TextService textService;
    private volatile KitItemFactory itemFactory;

    private Path pluginFolder;
    private Path configFile;
    private SparkleeScheduler scheduler;
    private Logger logger;
    private EconomyService economy;
    private DatabaseService database;
    private KitStore store;

    public KitsModule() {
        this(null);
    }

    /** Test seam: replaces the Bukkit item builder with an item seam. */
    KitsModule(KitItemFactory itemFactoryOverride) {
        this.itemFactoryOverride = itemFactoryOverride;
    }

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("kits needs the shared text service, which is not available");
        }
        DatabaseService db = context.service(DatabaseService.class);
        if (db == null) {
            throw new IllegalStateException("kits needs the shared database service, which is not available");
        }
        this.scheduler = context.scheduler();
        this.logger = context.logger();
        this.economy = context.service(EconomyService.class);
        this.database = db;
        this.configFile = context.configFile();
        this.pluginFolder = pluginFolder(context.dataFolder());
        this.textService = text;

        KitsConfig config;
        try {
            config = KitsConfig.loadOrCreate(configFile);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + configFile, ex);
        }
        KitsAdminService.requireEconomyForPrices(config, economy);
        Messages initialMessages = text.bundle(ID);
        KitItemFactory factory = itemFactoryOverride != null
                ? itemFactoryOverride
                : new BukkitKitItemFactory(initialMessages);
        validateLive(config, factory);
        KitMenus loadedMenus = loadMenus(config);

        KitStore kitStore = new KitStore(db);
        kitStore.ready().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING,
                        "could not prepare the kits tables; kit claims will fail until this is fixed", error);
            } else {
                context.logger().info("kits table ready (" + kitStore.table() + ", "
                        + db.type().name().toLowerCase(Locale.ROOT) + ")");
            }
        });
        this.store = kitStore;
        install(config, initialMessages, factory, loadedMenus, kitStore, null);
        context.logger().info("kits enabled (" + config.kits().size() + " kits configured, "
                + loadedMenus.size() + " menu(s))");
    }

    private void install(
            KitsConfig config,
            Messages newMessages,
            KitItemFactory factory,
            KitMenus loadedMenus,
            KitStore kitStore,
            KitsService oldService) {
        KitsService newService = new KitsService(
                config, kitStore, factory, scheduler, logger,
                System::currentTimeMillis,
                command -> Bukkit.getServer() == null
                        ? false
                        : Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command),
                new KitsService.Extras(textService, economy, newMessages,
                        (player, command) -> player.performCommand(command)));
        KitsAdminService newAdmin = new KitsAdminService(
                configFile, newService::config, newService::updateConfig,
                KitsConfigWriter::write, economy, factory, logger);
        KitGuiView view = new BukkitKitGuiView(newMessages);
        KitsGuiController newGui = new KitsGuiController(
                newService, newMessages, scheduler, logger, loadedMenus, view);
        KitsEditor newEditor = new KitsEditor(newService, newAdmin, newMessages, view, logger);
        KitsCommands newCommands = new KitsCommands(
                newService, newGui, newMessages, scheduler, logger,
                KitsCommands::onlinePlayerNames, newAdmin, newEditor, this::reloadForSender, null);
        KitsListeners newListeners = new KitsListeners(
                newGui, newEditor, newService, scheduler, logger);

        if (oldService != null && Bukkit.getServer() != null) {
            unregisterListeners();
        }
        this.service = newService;
        this.admin = newAdmin;
        this.gui = newGui;
        this.editor = newEditor;
        this.commands = newCommands;
        this.listeners = newListeners;
        this.menus = loadedMenus;
        this.messages = newMessages;
        this.itemFactory = factory;
        if (oldService != null) {
            oldService.deactivate();
        }
        bindCommands();
        registerListeners();
    }

    private Boolean reloadForSender(CommandSender sender) {
        return reload(sender);
    }

    /** Reloads config, language bundle, menus and kits atomically; keeps old state on failure. */
    public boolean reload(CommandSender sender) {
        KitsService old = service;
        if (old == null) {
            return false;
        }
        Messages oldMessages = messages;
        try {
            KitsConfig config = KitsConfig.loadOrCreate(configFile);
            KitsAdminService.requireEconomyForPrices(config, economy);
            TextService freshText = new TextService(pluginFolder, logger, textService.language());
            freshText.load();
            Messages freshMessages = freshText.bundle(ID);
            KitItemFactory factory = itemFactoryOverride != null
                    ? itemFactoryOverride
                    : new BukkitKitItemFactory(freshMessages);
            validateLive(config, factory);
            KitMenus loadedMenus = loadMenus(config);
            TextService previousText = textService;
            textService = freshText;
            try {
                install(config, freshMessages, factory, loadedMenus, store, old);
            } catch (Throwable ex) {
                textService = previousText;
                throw ex;
            }
            freshMessages.send(sender, "reload.success",
                    "kits", String.valueOf(config.kits().size()),
                    "menus", String.valueOf(loadedMenus.size()));
            logger.info("kits reloaded (" + config.kits().size() + " kits, "
                    + loadedMenus.size() + " menu(s))");
            return true;
        } catch (Throwable ex) {
            String reason = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            logger.log(Level.WARNING, "kits reload failed; keeping the previous configuration", ex);
            oldMessages.send(sender, "reload.failed", "reason", reason);
            return false;
        }
    }

    private Path pluginFolder(Path moduleDataFolder) {
        // ModuleContext.dataFolder() is <plugin>/features/kits.
        if (moduleDataFolder != null && moduleDataFolder.getParent() != null
                && moduleDataFolder.getParent().getParent() != null) {
            return moduleDataFolder.getParent().getParent();
        }
        return moduleDataFolder == null ? Path.of(".") : moduleDataFolder;
    }

    private KitMenus loadMenus(KitsConfig config) {
        try {
            return KitsMenusLoader.load(pluginFolder, config, true);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read kits menus: " + ex.getMessage(), ex);
        }
    }

    private static void validateLive(KitsConfig config, KitItemFactory factory) {
        for (KitDefinition kit : config.ordered()) {
            try {
                factory.create(kit, null);
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("kits: invalid kit '" + kit.id() + "': " + ex.getMessage(), ex);
            } catch (RuntimeException ex) {
                throw new IllegalStateException("kits: cannot build items for kit '" + kit.id()
                        + "': " + ex.getMessage(), ex);
            }
            if (Bukkit.getServer() != null) {
                requireItem(kit.icon().material());
                for (Map.Entry<KitDisplayState, KitDisplay> entry : kit.displays().entrySet()) {
                    requireItem(entry.getValue().material());
                }
            }
        }
    }

    private static void requireItem(Material material) {
        if (material == null || !material.isItem()) {
            throw new IllegalStateException("kits: kit material "
                    + (material == null ? "null" : material.name()) + " is not a valid item");
        }
    }

    @Override
    public void onDisable(ModuleContext context) {
        if (service != null) {
            service.deactivate();
        }
        releaseCommands();
        unregisterListeners();
        listeners = null;
        commands = null;
    }

    private void bindCommands() {
        if (Bukkit.getServer() == null || commands == null) {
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

    private void registerListeners() {
        if (Bukkit.getServer() == null || listeners == null) {
            return;
        }
        Bukkit.getPluginManager().registerEvents(listeners, corePlugin());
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

    private void unregisterListeners() {
        KitsListeners current = listeners;
        if (current == null || Bukkit.getServer() == null) {
            return;
        }
        try {
            HandlerList.unregisterAll(current);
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
        throw new IllegalStateException("SparkleeCore plugin is not available to register kits commands");
    }

    // ---- package-private accessors for tests ------------------------------

    KitsService service() {
        return service;
    }

    KitsGuiController gui() {
        return gui;
    }

    KitsEditor editor() {
        return editor;
    }

    KitsAdminService admin() {
        return admin;
    }

    KitMenus menus() {
        return menus;
    }

    Messages messages() {
        return messages;
    }

    KitsCommands commands() {
        return commands;
    }

    KitsListeners listeners() {
        return listeners;
    }
}
