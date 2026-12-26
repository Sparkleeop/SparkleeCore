package dev.sparklee.core.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class DatabaseConfigTest {

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(text);
        return config;
    }

    @Test
    void emptyConfigUsesSqliteDefaults() throws Exception {
        DatabaseConfig config = DatabaseConfig.from(yaml("language: en"));
        assertEquals(DatabaseConfig.defaults(), config);
        assertEquals(DatabaseType.SQLITE, config.type());
        assertEquals("sparklee.db", config.sqliteFile());
        assertEquals("sparklee_", config.tablePrefix());
        assertFalse(config.type().remote());

        assertTrue(DatabaseConfig.from(null).equals(DatabaseConfig.defaults()));

        YamlConfiguration emptyDatabase = yaml("database: {}");
        assertEquals(DatabaseConfig.defaults(), DatabaseConfig.from(emptyDatabase));
    }

    @Test
    void readsMysqlSettings() throws Exception {
        DatabaseConfig config = DatabaseConfig.from(yaml("""
                database:
                  type: MySQL
                  mysql:
                    host: db.example
                    port: 3307
                    database: game
                    username: sparklee
                    password: secret
                    table-prefix: "sc_"
                """));
        assertEquals(DatabaseType.MYSQL, config.type());
        assertEquals("db.example", config.host());
        assertEquals(3307, config.port());
        assertEquals("game", config.database());
        assertEquals("sparklee", config.username());
        assertEquals("secret", config.password());
        assertEquals("sc_", config.tablePrefix());
        assertTrue(config.type().remote());
    }

    @Test
    void readsMariadbWithMysqlBlockAndDefaultsForMissingKeys() throws Exception {
        DatabaseConfig config = DatabaseConfig.from(yaml("""
                database:
                  type: mariadb
                  mysql:
                    host: db.example
                    database: game
                """));
        assertEquals(DatabaseType.MARIADB, config.type());
        assertEquals("db.example", config.host());
        assertEquals(3306, config.port());
        assertEquals("game", config.database());
        assertEquals("sparklee", config.username());
        assertEquals("", config.password());
        assertEquals("sparklee_", config.tablePrefix());
    }

    @Test
    void emptyPrefixIsAllowed() throws Exception {
        DatabaseConfig config = DatabaseConfig.from(yaml("""
                database:
                  type: sqlite
                  mysql:
                    table-prefix: ""
                """));
        assertEquals("", config.tablePrefix());
    }

    @Test
    void rejectsInvalidSettingsWithClearReasons() {
        IllegalArgumentException type = assertThrows(IllegalArgumentException.class, () -> DatabaseType.parse("postgres"));
        assertTrue(type.getMessage().contains("sqlite, mysql or mariadb"));

        assertEquals(DatabaseType.SQLITE, DatabaseType.parse("  "));
        assertEquals(DatabaseType.SQLITE, DatabaseType.parse(null));
        assertEquals(DatabaseType.MARIADB, DatabaseType.parse(" MariaDB "));

        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig(
                DatabaseType.SQLITE, " ", "host", 3306, "db", "user", "", "p_"));
        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig(
                DatabaseType.MYSQL, "x.db", " ", 3306, "db", "user", "", "p_"));
        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig(
                DatabaseType.MYSQL, "x.db", "host", 0, "db", "user", "", "p_"));
        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig(
                DatabaseType.MYSQL, "x.db", "host", 70000, "db", "user", "", "p_"));
        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig(
                DatabaseType.MYSQL, "x.db", "host", 3306, " ", "user", "", "p_"));
        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig(
                DatabaseType.MYSQL, "x.db", "host", 3306, "db", " ", "", "p_"));
        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig(
                DatabaseType.MYSQL, "x.db", "host", 3306, "db", "user", "", "bad-prefix"));
        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig(
                DatabaseType.MYSQL, "x.db", "host", 3306, "db", "user", "", "a_very_long_prefix_over_24_chars"));
    }

    /** Just enough scheduler for constructing services without server. */
    static final class InlineScheduler implements SparkleeScheduler {
        private final Executor executor;

        InlineScheduler(Executor executor) {
            this.executor = executor;
        }

        @Override
        public PlatformType platform() {
            return PlatformType.PAPER;
        }

        @Override
        public void executeGlobal(Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledTask scheduleGlobalDelayed(Runnable task, long delayTicks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void executeAtLocation(Location location, Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledTask scheduleAtLocationDelayed(Location location, Runnable task, long delayTicks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean executeForEntity(Entity entity, Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledTask scheduleForEntityDelayed(Entity entity, Runnable task, Runnable retired, long delayTicks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void executeAsync(Runnable task) {
            executor.execute(task);
        }

        @Override
        public ScheduledTask scheduleAsyncDelayed(Runnable task, long delay, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }
    }
}
