package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in auction house module: direct buyout listings with {@code /ah},
 * {@code /ah sell <price>} and {@code /ah claims}. Toggle and settings live in
 * {@code features/auctionhouse.yml}; money comes from the shared
 * {@link EconomyService} socket populated by the economy module.
 */
public final class AuctionHouseModule implements SparkleeModule {

    public static final String ID = "auctionhouse";
    private static final List<String> COMMANDS = List.of("auctionhouse");

    private AuctionHouseConfig config;
    private AuctionStore store;
    private AuctionService service;
    private AuctionHouseCommands commands;
    private AuctionListeners listeners;
    private final AtomicBoolean sweepRunning = new AtomicBoolean(false);
    private ScheduledTask sweepTask;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException(
                    "auctionhouse needs the shared text service, which is not available");
        }
        DatabaseService database = context.service(DatabaseService.class);
        if (database == null) {
            throw new IllegalStateException(
                    "auctionhouse needs the shared database service, which is not available");
        }
        EconomyService economyService = context.service(EconomyService.class);
        if (economyService == null) {
            throw new IllegalStateException(
                    "auctionhouse needs the shared economy service, which is not available (enable the economy feature)");
        }
        if (!economyService.available()) {
            throw new IllegalStateException(
                    "auctionhouse needs an active economy provider from the economy feature, but economy did not start");
        }

        try {
            config = AuctionHouseConfig.loadOrCreate(context.configFile());
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + context.configFile(), ex);
        }

        Messages messages = text.bundle(ID);
        store = new AuctionStore(database);
        CurrencyRegistry currencies = CurrencyRegistry.from(
                config, economyService, database, context.logger());
        WebhookNotifier webhook = new WebhookNotifier(
                config.webhook(), messages, context.scheduler(), context.logger());
        ActionBarAnnouncer announcer = new ActionBarAnnouncer(
                config.announcements(), messages, context.scheduler(), System::currentTimeMillis);
        service = new AuctionService(store, currencies, context.scheduler(), config, context.logger(),
                System::currentTimeMillis,
                () -> Bukkit.getServer() == null ? List.of() : Bukkit.getOnlinePlayers(),
                webhook, announcer, messages);
        AuctionGuiController gui = new AuctionGuiController(
                service, messages, context.scheduler(), context.logger(), new AuctionMenuView(messages, service));
        commands = new AuctionHouseCommands(
                service, gui, messages, context.scheduler(), context.logger());
        listeners = new AuctionListeners(
                service, gui, messages, context.scheduler(), context.logger());

        bindCommands();
        registerListeners();
        context.logger().info("auctionhouse enabled (provider " + economyService.id()
                + ", max listings " + config.maxListingsPerPlayer()
                + ", fee " + config.listingFeePercent() + "% + " + config.listingFeeFlat()
                + ", duration " + config.durationHours() + "h), currencies "
                + String.join(", ", currencies.wallets().keySet()));

        service.recover().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING,
                        "could not prepare the auctionhouse tables; auction operations will fail until this is fixed",
                        error);
            } else {
                context.logger().info("auctionhouse table ready ("
                        + store.listingsTable() + ", " + store.claimsTable() + ", " + store.payoutsTable()
                        + ", " + database.type().name().toLowerCase(Locale.ROOT) + ")");
            }
        });
        scheduleSweep(context);
    }

    @Override
    public void onDisable(ModuleContext context) {
        sweepRunning.set(false);
        if (sweepTask != null) {
            try {
                sweepTask.cancel();
            } catch (Throwable ignored) {
                // The scheduler may already be shutting down.
            }
            sweepTask = null;
        }
        if (service != null) {
            service.deactivate();
        }
        releaseCommands();
        unregisterListeners();
    }

    private void scheduleSweep(ModuleContext context) {
        if (!sweepRunning.compareAndSet(false, true)) {
            return;
        }
        long interval = store != null && store.sharedDatabase()
                ? config.sync().pollSeconds() : config.sync().sweepSeconds();
        try {
            sweepTask = context.scheduler().scheduleAsyncDelayed(
                    () -> runSweep(context), interval, TimeUnit.SECONDS);
        } catch (Throwable ex) {
            sweepRunning.set(false);
            context.logger().log(Level.WARNING, "auctionhouse: could not schedule expiry sweep", ex);
        }
    }

    private void runSweep(ModuleContext context) {
        if (!sweepRunning.get() || service == null) {
            return;
        }
        service.sweep().whenComplete((ignored, error) -> {
            if (error != null) {
                context.logger().log(Level.WARNING, "auctionhouse: expiry sweep failed", error);
            }
            if (!sweepRunning.get()) {
                return;
            }
            try {
                long interval = store != null && store.sharedDatabase()
                        ? config.sync().pollSeconds() : config.sync().sweepSeconds();
                sweepTask = context.scheduler().scheduleAsyncDelayed(
                        () -> runSweep(context), interval, TimeUnit.SECONDS);
            } catch (Throwable ex) {
                sweepRunning.set(false);
                context.logger().log(Level.WARNING, "auctionhouse: could not reschedule expiry sweep", ex);
            }
        });
    }

    private void bindCommands() {
        JavaPlugin plugin = corePlugin();
        for (String name : COMMANDS) {
            PluginCommand command = plugin.getCommand(name);
            if (command == null) {
                throw new IllegalStateException("command '/" + name + "' is missing from plugin.yml");
            }
            command.setExecutor(commands);
        }
    }

    private void registerListeners() {
        JavaPlugin plugin = corePlugin();
        Bukkit.getPluginManager().registerEvents(listeners, plugin);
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
            }
        }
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
        throw new IllegalStateException("SparkleeCore plugin is not available to register auctionhouse commands");
    }
}
