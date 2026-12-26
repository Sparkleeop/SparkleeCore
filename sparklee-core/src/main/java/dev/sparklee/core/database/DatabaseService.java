package dev.sparklee.core.database;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Shared database service: SQLite by default, MySQL or MariaDB from config.
 *
 * <p><b>Async only.</b> Every SQL method returns a {@link CompletableFuture}
 * and runs on the scheduler's async pool. There is deliberately no blocking
 * query method: JDBC is blocking, so it never belongs on a server, region or
 * entity thread.
 *
 * <p>Tables are namespaced per module through {@link #table(String, String...)}:
 * {@code table("homes")} gives {@code sparklee_homes} with the default prefix,
 * {@code table("homes", "players")} gives {@code sparklee_homes_players}.
 * Modules create their own tables with {@link #migrate(String, List)}.
 *
 * <p>SQLite uses one connection guarded by a lock, so statements never
 * interleave on it and there is no driver-level connection pool to tune.
 * MySQL/MariaDB open a short-lived connection per call; both are fine at the
 * volume first-party modules see and keep the service small.
 */
public final class DatabaseService implements AutoCloseable {

    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]{0,30}");
    private static final int MAX_TABLE_NAME = 64;
    private static final String REMOTE_PARAMETERS = "?connectTimeout=10000&socketTimeout=30000";

    private final Path dataFolder;
    private final Logger logger;
    private final DatabaseConfig config;
    private final SparkleeScheduler scheduler;

    private final Object sqliteLock = new Object();
    private Connection sqliteConnection;
    private volatile boolean closed;

    /**
     * @param dataFolder plugin data folder (SQLite files are resolved against it)
     * @param logger     core logger
     * @param config     parsed {@code database} settings
     * @param scheduler  scheduler whose async pool runs every SQL call
     */
    public DatabaseService(Path dataFolder, Logger logger, DatabaseConfig config, SparkleeScheduler scheduler) {
        this.dataFolder = Objects.requireNonNull(dataFolder, "dataFolder");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.config = Objects.requireNonNull(config, "config");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    /**
     * Marks the service ready and logs the backend. No connection is opened
     * here: even connecting is blocking work and happens on the async pool.
     */
    public void start() {
        if (closed) {
            throw new IllegalStateException("database service is already closed");
        }
        if (config.type() == DatabaseType.SQLITE) {
            logger.info("database: sqlite (" + config.sqliteFile() + ")");
        } else {
            logger.info("database: " + config.type().name().toLowerCase()
                    + " (" + config.host() + ":" + config.port() + "/" + config.database() + ")");
        }
    }

    public DatabaseType type() {
        return config.type();
    }

    public DatabaseConfig config() {
        return config;
    }

    /**
     * Builds a table name belonging to {@code module}, with the configured
     * prefix and optional sub-name, for example {@code table("homes", "players")}.
     *
     * @throws IllegalArgumentException for invalid identifiers (only lowercase
     *                                  letters, digits and '_', starting with a letter)
     */
    public String table(String module, String... names) {
        Objects.requireNonNull(names, "names");
        StringBuilder out = new StringBuilder(config.tablePrefix()).append(requireIdentifier(module, "module"));
        for (String name : names) {
            out.append('_').append(requireIdentifier(name, "table name"));
        }
        String table = out.toString();
        if (table.length() > MAX_TABLE_NAME) {
            throw new IllegalArgumentException("table name too long (max " + MAX_TABLE_NAME + "): " + table);
        }
        return table;
    }

    /**
     * Runs schema statements for a module, in order, on one connection.
     *
     * @param module     module id owning the tables, for example {@code homes}
     * @param statements DDL statements; use {@link #table(String, String...)} for names
     * @return future completed when every statement ran, failed with the SQL error otherwise
     */
    public CompletableFuture<Void> migrate(String module, List<String> statements) {
        requireIdentifier(module, "module");
        Objects.requireNonNull(statements, "statements");
        List<String> copy = List.copyOf(statements);
        return submit(() -> withConnection(connection -> {
            try (Statement statement = connection.createStatement()) {
                for (String sql : copy) {
                    statement.execute(sql);
                }
            }
            return null;
        }));
    }

    /**
     * Runs an INSERT, UPDATE, DELETE or other statement that returns an update count.
     *
     * @param params {@code ?} parameters, set by position; {@code null} means SQL NULL
     * @return future with the affected row count
     */
    public CompletableFuture<Integer> update(String sql, Object... params) {
        Objects.requireNonNull(sql, "sql");
        Object[] values = copyParams(params);
        return submit(() -> withConnection(connection -> {
            try (PreparedStatement statement = prepare(connection, sql, values)) {
                return statement.executeUpdate();
            }
        }));
    }

    /**
     * Runs a SELECT and maps every row.
     *
     * @param mapper called once per row, on the async pool thread; the result set is closed afterwards
     * @return future with all rows in result order
     */
    public <T> CompletableFuture<List<T>> query(String sql, RowMapper<T> mapper, Object... params) {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(mapper, "mapper");
        Object[] values = copyParams(params);
        return submit(() -> withConnection(connection -> {
            try (PreparedStatement statement = prepare(connection, sql, values);
                    ResultSet resultSet = statement.executeQuery()) {
                List<T> rows = new ArrayList<>();
                while (resultSet.next()) {
                    rows.add(mapper.map(resultSet));
                }
                return List.copyOf(rows);
            }
        }));
    }

    /**
     * Runs a SELECT expected to return at most one row.
     *
     * @return future with the first row, or {@link Optional#empty()} when there is none
     */
    public <T> CompletableFuture<Optional<T>> queryOne(String sql, RowMapper<T> mapper, Object... params) {
        return query(sql, mapper, params)
                .thenApply(rows -> rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0)));
    }

    /**
     * Closes the SQLite connection if one was opened. Call after modules have
     * been disabled. Safe to call more than once.
     */
    @Override
    public void close() {
        closed = true;
        synchronized (sqliteLock) {
            if (sqliteConnection != null) {
                try {
                    sqliteConnection.close();
                } catch (SQLException ex) {
                    logger.log(Level.WARNING, "failed to close the SQLite connection cleanly", ex);
                }
                sqliteConnection = null;
            }
        }
    }

    /** JDBC URL for MySQL/MariaDB settings (package-private for tests). */
    String jdbcUrl() {
        return "jdbc:mariadb://" + config.host() + ":" + config.port() + "/" + config.database() + REMOTE_PARAMETERS;
    }

    private <T> T withConnection(ConnectionWork<T> work) throws SQLException {
        if (closed) {
            throw new SQLException("database service is closed");
        }
        if (config.type() == DatabaseType.SQLITE) {
            synchronized (sqliteLock) {
                if (closed) {
                    throw new SQLException("database service is closed");
                }
                return work.run(sqliteConnection());
            }
        }
        loadDriver(config.type().driverClass());
        try (Connection connection = DriverManager.getConnection(jdbcUrl(), config.username(), config.password())) {
            return work.run(connection);
        }
    }

    private Connection sqliteConnection() throws SQLException {
        if (sqliteConnection != null) {
            try {
                if (!sqliteConnection.isClosed()) {
                    return sqliteConnection;
                }
            } catch (SQLException ignored) {
                // Replace a broken handle below.
            }
            sqliteConnection = null;
        }
        loadDriver(config.type().driverClass());
        Path file = dataFolder.resolve(config.sqliteFile()).toAbsolutePath().normalize();
        Path parent = file.getParent();
        if (parent != null) {
            try {
                Files.createDirectories(parent);
            } catch (IOException ex) {
                throw new SQLException("cannot create the SQLite folder " + parent, ex);
            }
        }
        try {
            Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON");
                statement.execute("PRAGMA busy_timeout = 5000");
            }
            sqliteConnection = connection;
            return connection;
        } catch (SQLException ex) {
            throw new SQLException("cannot open SQLite database " + file + ": " + ex.getMessage(), ex);
        }
    }

    private <T> CompletableFuture<T> submit(SqlWork<T> work) {
        if (closed) {
            return CompletableFuture.failedFuture(new IllegalStateException("database service is closed"));
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            scheduler.executeAsync(() -> {
                try {
                    future.complete(work.run());
                } catch (Throwable ex) {
                    future.completeExceptionally(ex);
                }
            });
        } catch (Throwable ex) {
            future.completeExceptionally(ex);
        }
        return future;
    }

    private static PreparedStatement prepare(Connection connection, String sql, Object[] params) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < params.length; i++) {
                statement.setObject(i + 1, params[i]);
            }
            return statement;
        } catch (SQLException | RuntimeException ex) {
            try {
                statement.close();
            } catch (SQLException ignored) {
                // Keep the original failure.
            }
            throw ex;
        }
    }

    private static Object[] copyParams(Object[] params) {
        return params == null ? new Object[0] : params.clone();
    }

    private static void loadDriver(String className) throws SQLException {
        try {
            Class.forName(className);
        } catch (ClassNotFoundException ex) {
            throw new SQLException("JDBC driver " + className + " is missing; check 'libraries' in plugin.yml", ex);
        } catch (LinkageError ex) {
            throw new SQLException("JDBC driver " + className + " cannot be loaded: " + ex, ex);
        }
    }

    private static String requireIdentifier(String raw, String what) {
        if (raw == null || !IDENTIFIER.matcher(raw).matches()) {
            throw new IllegalArgumentException(
                    "invalid " + what + " '" + raw + "' (use lowercase letters, digits and '_', starting with a letter)");
        }
        return raw;
    }

    @FunctionalInterface
    private interface ConnectionWork<T> {
        T run(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run() throws SQLException;
    }
}
