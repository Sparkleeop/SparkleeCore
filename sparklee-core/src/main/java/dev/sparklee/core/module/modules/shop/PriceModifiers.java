package dev.sparklee.core.module.modules.shop;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.command.CommandSender;

/**
 * Player price modifiers. Multipliers rescale the unit price before totals:
 * {@code 1.0} normal, {@code 0.9} 10% off buys / 10% less sell, {@code 1.1}
 * 10% more. Precedence is item over shop over global.
 */
public final class PriceModifiers {

    public enum Scope { GLOBAL, SHOP, ITEM }

    public enum Mode { BUY, SELL, BOTH }

    public record Modifier(UUID player, Scope scope, String targetId, Mode mode, double multiplier) {
        public Modifier {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(scope, "scope");
            targetId = targetId == null ? "" : targetId.trim().toLowerCase(Locale.ROOT);
            Objects.requireNonNull(mode, "mode");
            if (!(multiplier > 0) || !Double.isFinite(multiplier)) {
                throw new IllegalArgumentException("multiplier must be a positive number");
            }
        }
    }

    private final List<Modifier> rows;

    private PriceModifiers(List<Modifier> rows) {
        this.rows = List.copyOf(rows);
    }

    public static PriceModifiers empty() {
        return new PriceModifiers(List.of());
    }

    public static PriceModifiers of(List<Modifier> rows) {
        return new PriceModifiers(rows);
    }

    public List<Modifier> all() {
        return rows;
    }

    /** Effective multiplier for one direction, item > shop > global, default 1.0. */
    public double multiplier(UUID player, String shopId, String itemId, Mode direction) {
        Mode wanted = direction == Mode.BUY ? Mode.BUY : Mode.SELL;
        String shop = target(shopId);
        String item = item(shopId, itemId);
        Double itemValue = find(player, Scope.ITEM, item, wanted);
        if (itemValue != null) {
            return itemValue;
        }
        Double shopValue = find(player, Scope.SHOP, shop, wanted);
        if (shopValue != null) {
            return shopValue;
        }
        Double globalValue = find(player, Scope.GLOBAL, "", wanted);
        return globalValue != null ? globalValue : 1.0d;
    }

    private Double find(UUID player, Scope scope, String targetId, Mode wanted) {
        Double both = null;
        for (Modifier m : rows) {
            if (!m.player().equals(player) || m.scope() != scope || !m.targetId().equals(targetId)) {
                continue;
            }
            if (m.mode() == wanted) {
                return m.multiplier();
            }
            if (m.mode() == Mode.BOTH) {
                both = m.multiplier();
            }
        }
        return both;
    }

    public static String target(String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }

    public static String item(String shopId, String itemId) {
        return target(shopId) + "/" + target(itemId);
    }

    /** Row access key used by the store. */
    public static String rowTarget(Scope scope, String shopId, String itemId) {
        return switch (scope) {
            case GLOBAL -> "";
            case SHOP -> target(shopId);
            case ITEM -> item(shopId, itemId);
        };
    }

    /** Async storage for modifiers in the prefixed {@code sparklee_shop_modifiers} table. */
    public static final class Store {

        private final dev.sparklee.core.database.DatabaseService database;
        private final String table;
        private final CompletableFuture<Void> schema;

        public Store(dev.sparklee.core.database.DatabaseService database) {
            this.database = Objects.requireNonNull(database, "database");
            this.table = database.table("shop", "modifiers");
            this.schema = database.migrate("shop", List.of(
                    "CREATE TABLE IF NOT EXISTS " + table + " ("
                            + "player_uuid VARCHAR(36) NOT NULL, "
                            + "scope VARCHAR(16) NOT NULL, "
                            + "target_id VARCHAR(128) NOT NULL, "
                            + "mode VARCHAR(8) NOT NULL, "
                            + "multiplier DOUBLE NOT NULL, "
                            + "updated_at BIGINT NOT NULL, "
                            + "PRIMARY KEY (player_uuid, scope, target_id, mode))"));
        }

        public String table() {
            return table;
        }

        public CompletableFuture<Void> ready() {
            return schema;
        }

        public CompletableFuture<List<Modifier>> all() {
            return schema.thenCompose(ignored -> database.query(
                    "SELECT player_uuid, scope, target_id, mode, multiplier FROM " + table,
                    this::map));
        }

        public CompletableFuture<Void> put(Modifier modifier) {
            // REPLACE INTO is supported by SQLite, MySQL and MariaDB and keeps
            // the composite primary key upsert atomic on all three backends.
            return schema.thenCompose(ignored -> database.update(
                    "REPLACE INTO " + table + " (player_uuid, scope, target_id, mode, multiplier, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    modifier.player().toString(), modifier.scope().name(), modifier.targetId(),
                    modifier.mode().name(), modifier.multiplier(), System.currentTimeMillis())
                    .thenApply(count -> null));
        }

        public CompletableFuture<Integer> remove(UUID player, Scope scope, String targetId, Mode mode) {
            if (mode == Mode.BOTH) {
                return schema.thenCompose(ignored -> database.update(
                        "DELETE FROM " + table + " WHERE player_uuid = ? AND scope = ? AND target_id = ?",
                        player.toString(), scope.name(), targetId));
            }
            return schema.thenCompose(ignored -> database.update(
                    "DELETE FROM " + table + " WHERE player_uuid = ? AND scope = ? AND target_id = ? "
                            + "AND (mode = ? OR mode = 'BOTH')",
                    player.toString(), scope.name(), targetId, mode.name()));
        }

        private Modifier map(ResultSet row) throws SQLException {
            return new Modifier(
                    UUID.fromString(row.getString("player_uuid")),
                    Scope.valueOf(row.getString("scope").toUpperCase(Locale.ROOT)),
                    row.getString("target_id"),
                    Mode.valueOf(row.getString("mode").toUpperCase(Locale.ROOT)),
                    row.getDouble("multiplier"));
        }
    }
}
