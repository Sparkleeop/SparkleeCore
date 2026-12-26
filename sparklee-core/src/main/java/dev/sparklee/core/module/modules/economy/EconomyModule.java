package dev.sparklee.core.module.modules.economy;

import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.ModuleContext;
import dev.sparklee.core.module.SparkleeModule;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Built-in economy module: one active money provider behind a thin interface.
 *
 * <p>{@code mode} in {@code features/economy.yml} selects it: {@code auto}
 * uses Vault on Paper and VaultUnlocked on Folia, falling back to the built-in
 * database-backed SparkleeEconomy when neither is available. A forced mode
 * ({@code sparklee}, {@code vault} or {@code vaultunlocked}) fails this module
 * with a clear message when that provider cannot be found.
 */
public final class EconomyModule implements SparkleeModule {

    public static final String ID = "economy";
    private static final List<String> COMMANDS = List.of("balance", "pay", "eco");

    private EconomyCommands commands;
    private MoneyProvider provider;

    @Override
    public void onEnable(ModuleContext context) {
        TextService text = context.service(TextService.class);
        if (text == null) {
            throw new IllegalStateException("economy needs the shared text service, which is not available");
        }

        EconomyConfig config;
        try {
            config = EconomyConfig.loadOrCreate(context.configFile());
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot read " + context.configFile(), ex);
        }

        AtomicReference<SparkleeEconomy> sparklee = new AtomicReference<>();
        MoneyProvider provider = EconomySelector.select(
                config.mode(),
                context.platform(),
                new BukkitProviderLookup(),
                () -> {
                    DatabaseService database = context.service(DatabaseService.class);
                    SparkleeEconomy created = new SparkleeEconomy(
                            databaseOrFail(database), config.startingBalance(), config.currencySymbol());
                    sparklee.set(created);
                    return created;
                });

        SparkleeEconomy builtIn = sparklee.get();
        if (builtIn != null) {
            DatabaseService database = context.service(DatabaseService.class);
            builtIn.ready().whenComplete((ignored, error) -> {
                if (error != null) {
                    context.logger().log(Level.WARNING,
                            "could not prepare the economy table; economy commands will fail until this is fixed", error);
                } else {
                    context.logger().info("economy table ready (" + builtIn.table() + ", "
                            + database.type().name().toLowerCase(Locale.ROOT) + ")");
                }
            });
        }

        Messages messages = text.bundle(ID);
        commands = new EconomyCommands(provider, messages, context.scheduler(), context.logger());
        bindCommands();
        this.provider = provider;
        EconomyService service = context.service(EconomyService.class);
        if (service != null) {
            service.publish(provider);
        }
        context.logger().info("economy enabled (provider " + provider.id() + ", " + provider.displayName() + ")");
    }

    private static DatabaseService databaseOrFail(DatabaseService database) {
        if (database == null) {
            throw new IllegalStateException(
                    "economy needs the shared database service for SparkleeEconomy, which is not available");
        }
        return database;
    }

    @Override
    public void onDisable(ModuleContext context) {
        EconomyService service = context.service(EconomyService.class);
        if (service != null && provider != null) {
            service.clear(provider);
        }
        provider = null;
        releaseCommands();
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

    private static JavaPlugin corePlugin() {
        if (Bukkit.getServer() != null) {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("SparkleeCore");
            if (plugin instanceof JavaPlugin javaPlugin) {
                return javaPlugin;
            }
        }
        throw new IllegalStateException("SparkleeCore plugin is not available to register economy commands");
    }
}
