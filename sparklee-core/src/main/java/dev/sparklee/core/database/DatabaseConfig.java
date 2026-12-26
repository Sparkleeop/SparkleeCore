package dev.sparklee.core.database;

import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Database settings from the {@code database} section of {@code config.yml}.
 *
 * <pre>
 * database:
 *   type: sqlite            # sqlite (default), mysql or mariadb
 *   sqlite:
 *     file: sparklee.db     # relative to the plugin data folder
 *   mysql:                  # shared by mysql and mariadb
 *     host: 127.0.0.1
 *     port: 3306
 *     database: sparklee
 *     username: sparklee
 *     password: ""
 *     table-prefix: "sparklee_"
 * </pre>
 *
 * @param sqliteFile  file name or path below the plugin data folder
 * @param tablePrefix prefix prepended to every module table; may be empty
 */
public record DatabaseConfig(
        DatabaseType type,
        String sqliteFile,
        String host,
        int port,
        String database,
        String username,
        String password,
        String tablePrefix) {

    public static final String DEFAULT_SQLITE_FILE = "sparklee.db";
    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 3306;
    public static final String DEFAULT_DATABASE = "sparklee";
    public static final String DEFAULT_USERNAME = "sparklee";
    public static final String DEFAULT_PASSWORD = "";
    public static final String DEFAULT_TABLE_PREFIX = "sparklee_";

    private static final Pattern PREFIX = Pattern.compile("[A-Za-z0-9_]{0,24}");

    public DatabaseConfig {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(sqliteFile, "sqliteFile");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(database, "database");
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(password, "password");
        Objects.requireNonNull(tablePrefix, "tablePrefix");
        if (sqliteFile.isBlank()) {
            throw new IllegalArgumentException("database.sqlite.file must not be blank");
        }
        if (host.isBlank()) {
            throw new IllegalArgumentException("database.mysql.host must not be blank");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("database.mysql.port must be between 1 and 65535, was " + port);
        }
        if (database.isBlank()) {
            throw new IllegalArgumentException("database.mysql.database must not be blank");
        }
        if (username.isBlank()) {
            throw new IllegalArgumentException("database.mysql.username must not be blank");
        }
        if (!PREFIX.matcher(tablePrefix).matches()) {
            throw new IllegalArgumentException(
                    "database.mysql.table-prefix may only contain letters, digits and '_' (at most 24)");
        }
    }

    /** SQLite defaults: {@code sparklee.db} in the plugin data folder. */
    public static DatabaseConfig defaults() {
        return new DatabaseConfig(
                DatabaseType.SQLITE, DEFAULT_SQLITE_FILE, DEFAULT_HOST, DEFAULT_PORT, DEFAULT_DATABASE,
                DEFAULT_USERNAME, DEFAULT_PASSWORD, DEFAULT_TABLE_PREFIX);
    }

    /**
     * Reads the {@code database} section of the plugin configuration. A
     * missing section or key falls back to its default, so an old config file
     * without a database section keeps working on SQLite.
     *
     * @throws IllegalArgumentException when a setting is present but invalid
     */
    public static DatabaseConfig from(ConfigurationSection pluginConfig) {
        ConfigurationSection section = pluginConfig == null
                ? null
                : pluginConfig.getConfigurationSection("database");
        if (section == null) {
            return defaults();
        }
        DatabaseType type = DatabaseType.parse(section.getString("type", "sqlite"));
        return new DatabaseConfig(
                type,
                trim(section.getString("sqlite.file", DEFAULT_SQLITE_FILE)),
                trim(section.getString("mysql.host", DEFAULT_HOST)),
                section.getInt("mysql.port", DEFAULT_PORT),
                trim(section.getString("mysql.database", DEFAULT_DATABASE)),
                trim(section.getString("mysql.username", DEFAULT_USERNAME)),
                section.getString("mysql.password", DEFAULT_PASSWORD),
                section.getString("mysql.table-prefix", DEFAULT_TABLE_PREFIX).trim());
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
