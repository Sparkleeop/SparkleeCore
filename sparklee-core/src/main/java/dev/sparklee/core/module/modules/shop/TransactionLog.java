package dev.sparklee.core.module.modules.shop;

import dev.sparklee.core.module.modules.economy.MoneyProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Append-only shop transaction log. Writing happens on the async pool and any
 * failure is logged and swallowed so logging can never break a transaction.
 */
public final class TransactionLog {

    /** One completed buy or sell. */
    public record Event(String type, String player, String shop, String item, int amount,
            double unitPrice, double total, double multiplier, double balance) {
    }

    private final Path dataFolder;
    private final Logger logger;
    private final java.util.function.Function<Runnable, Void> async;

    public TransactionLog(Path dataFolder, Logger logger, java.util.function.Function<Runnable, Void> async) {
        this.dataFolder = Objects.requireNonNull(dataFolder, "dataFolder");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.async = Objects.requireNonNull(async, "async");
    }

    /** Schedules one log append; never throws to the caller. */
    public void log(ShopConfig.LogConfig config, Event event, MoneyProvider economy) {
        if (config == null || !config.enabled()) {
            return;
        }
        try {
            async.apply(() -> append(config, event, economy));
        } catch (Throwable ex) {
            logger.log(Level.WARNING, "shop: could not schedule transaction log write", ex);
        }
    }

    private void append(ShopConfig.LogConfig config, Event event, MoneyProvider economy) {
        try {
            Path file = dataFolder.resolve(config.path()).normalize();
            if (!file.startsWith(dataFolder.normalize())) {
                throw new IOException("transaction log path escapes plugin folder");
            }
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String line = config.format()
                    .replace("{time}", Instant.now().toString())
                    .replace("{type}", event.type())
                    .replace("{player}", event.player())
                    .replace("{shop}", event.shop())
                    .replace("{item}", event.item())
                    .replace("{amount}", String.valueOf(event.amount()))
                    .replace("{unit}", String.format(Locale.ROOT, "%.4f", event.unitPrice()))
                    .replace("{total}", String.format(Locale.ROOT, "%.2f", event.total()))
                    .replace("{multiplier}", String.format(Locale.ROOT, "%.4f", event.multiplier()))
                    .replace("{balance}", String.format(Locale.ROOT, "%.2f", event.balance()))
                    .replace("{currency}", economy == null ? "" : economy.id());
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable ex) {
            logger.log(Level.WARNING, "shop: transaction log write failed (transaction unaffected)", ex);
        }
    }
}
