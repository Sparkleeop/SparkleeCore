package dev.sparklee.core.database;

import java.util.Locale;

/** Storage backends supported by the shared database service. */
public enum DatabaseType {

    /** File based SQLite database, the default. */
    SQLITE("org.sqlite.JDBC"),
    /** Remote MySQL server, reached through the MariaDB JDBC driver. */
    MYSQL("org.mariadb.jdbc.Driver"),
    /** Remote MariaDB server. */
    MARIADB("org.mariadb.jdbc.Driver");

    private final String driverClass;

    DatabaseType(String driverClass) {
        this.driverClass = driverClass;
    }

    String driverClass() {
        return driverClass;
    }

    /** True for MySQL and MariaDB, which share one connection block in {@code config.yml}. */
    public boolean remote() {
        return this != SQLITE;
    }

    /**
     * @throws IllegalArgumentException for anything other than sqlite, mysql or mariadb
     */
    public static DatabaseType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return SQLITE;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "sqlite" -> SQLITE;
            case "mysql" -> MYSQL;
            case "mariadb" -> MARIADB;
            default -> throw new IllegalArgumentException(
                    "unknown database type '" + raw + "' (use sqlite, mysql or mariadb)");
        };
    }
}
