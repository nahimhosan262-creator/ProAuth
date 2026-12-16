package io.proauth.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.proauth.ProAuthPlugin;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class DatabaseManager implements AutoCloseable {
    private final DatabaseSettings settings;
    private final File dataFolder;
    private final ExecutorService executor = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "ProAuth-Database");
        thread.setDaemon(true);
        return thread;
    });
    private volatile HikariDataSource dataSource;
    private volatile boolean initialized;

    public DatabaseManager(ProAuthPlugin plugin) {
        var config = plugin.getDatabaseConfig();
        this.settings = new DatabaseSettings(
                config.getString("type", "SQLITE"),
                config.getString("sqlite.file", "proauth.db"),
                config.getString("mysql.host", "127.0.0.1"),
                config.getInt("mysql.port", 3306),
                config.getString("mysql.database", "proauth"),
                config.getString("mysql.username", "proauth"),
                config.getString("mysql.password", ""),
                config.getBoolean("mysql.use-ssl", true),
                config.getInt("mysql.pool-size", 10),
                config.getLong("mysql.connection-timeout-ms", 10000)
        );
        this.dataFolder = plugin.getDataFolder();
    }

    public CompletableFuture<Void> initialize() {
        return CompletableFuture.runAsync(() -> {
            HikariConfig config = new HikariConfig();
            String type = settings.type().toUpperCase(Locale.ROOT);
            if (type.equals("SQLITE")) {
                File file = new File(dataFolder, settings.sqliteFile());
                File parent = file.getAbsoluteFile().getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IllegalStateException("Could not create database directory " + parent);
                }
                config.setJdbcUrl("jdbc:sqlite:" + file.getAbsolutePath());
                config.setDriverClassName("org.sqlite.JDBC");
                config.setMaximumPoolSize(1);
                config.setMinimumIdle(1);
                config.addDataSourceProperty("journal_mode", "WAL");
                config.addDataSourceProperty("foreign_keys", "true");
            } else if (type.equals("MYSQL") || type.equals("MARIADB")) {
                String host = settings.host();
                int port = settings.port();
                String database = settings.database();
                boolean mariaDb = type.equals("MARIADB");
                DatabaseJdbcUrl.validateSsl(host, settings.useSsl());
                config.setJdbcUrl(mariaDb
                        ? DatabaseJdbcUrl.mariaDb(host, port, database, settings.useSsl())
                        : DatabaseJdbcUrl.mysql(host, port, database, settings.useSsl()));
                config.setUsername(settings.username());
                config.setPassword(settings.password());
                config.setMaximumPoolSize(Math.max(2, settings.poolSize()));
                config.setMinimumIdle(1);
                config.setConnectionTimeout(settings.connectionTimeoutMs());
                config.setDriverClassName(mariaDb ? "org.mariadb.jdbc.Driver" : "com.mysql.cj.jdbc.Driver");
            } else {
                throw new IllegalArgumentException("Unsupported database type: " + type);
            }
            config.setPoolName("ProAuth-Hikari");
            config.setInitializationFailTimeout(10000);
            dataSource = new HikariDataSource(config);
            try {
                new SchemaMigrator().migrate(dataSource);
            } catch (SQLException | RuntimeException exception) {
                closeDataSource();
                throw new IllegalStateException("Database migration failed.", exception);
            }
            initialized = true;
        }, executor);
    }

    public CompletableFuture<Optional<PlayerData>> find(UUID uuid) {
        return submit(() -> {
            try (Connection connection = requireDataSource().getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT * FROM proauth_players WHERE uuid = ?")) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(readPlayer(result)) : Optional.empty();
                }
            }
        });
    }

    public CompletableFuture<Optional<PlayerData>> findByName(String playerName) {
        return submit(() -> {
            try (Connection connection = requireDataSource().getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT * FROM proauth_players WHERE LOWER(player_name) = LOWER(?)")) {
                statement.setString(1, playerName);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(readPlayer(result)) : Optional.empty();
                }
            }
        });
    }

    public CompletableFuture<Boolean> create(UUID uuid, String playerName, String passwordHash, String ip) {
        return submit(() -> {
            long now = System.currentTimeMillis();
            try (Connection connection = requireDataSource().getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         INSERT INTO proauth_players
                         (uuid, player_name, password_hash, registered_at, last_login_at, last_ip)
                         VALUES (?, ?, ?, ?, ?, ?)
                         """)) {
                statement.setString(1, uuid.toString());
                statement.setString(2, playerName);
                statement.setString(3, passwordHash);
                statement.setLong(4, now);
                statement.setLong(5, now);
                statement.setString(6, ip);
                return statement.executeUpdate() == 1;
            } catch (SQLException exception) {
                if (isConstraintViolation(exception)) {
                    return false;
                }
                throw exception;
            }
        });
    }

    public CompletableFuture<Void> updateLogin(UUID uuid, String playerName, String ip) {
        return submit(() -> {
            try (Connection connection = requireDataSource().getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "UPDATE proauth_players SET player_name = ?, last_login_at = ?, last_ip = ? WHERE uuid = ?")) {
                statement.setString(1, playerName);
                statement.setLong(2, System.currentTimeMillis());
                statement.setString(3, ip);
                statement.setString(4, uuid.toString());
                statement.executeUpdate();
                return null;
            }
        });
    }

    public CompletableFuture<Void> saveLocation(UUID uuid, LocationSnapshot location) {
        return submit(() -> {
            try (Connection connection = requireDataSource().getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         UPDATE proauth_players
                         SET last_world = ?, last_x = ?, last_y = ?, last_z = ?, last_yaw = ?, last_pitch = ?
                         WHERE uuid = ?
                         """)) {
                statement.setString(1, location.world());
                statement.setDouble(2, location.x());
                statement.setDouble(3, location.y());
                statement.setDouble(4, location.z());
                statement.setFloat(5, location.yaw());
                statement.setFloat(6, location.pitch());
                statement.setString(7, uuid.toString());
                statement.executeUpdate();
                return null;
            }
        });
    }

    public CompletableFuture<Void> updatePassword(UUID uuid, String passwordHash) {
        return submit(() -> {
            try (Connection connection = requireDataSource().getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "UPDATE proauth_players SET password_hash = ? WHERE uuid = ?")) {
                statement.setString(1, passwordHash);
                statement.setString(2, uuid.toString());
                statement.executeUpdate();
                return null;
            }
        });
    }

    public CompletableFuture<Boolean> delete(UUID uuid) {
        return submit(() -> {
            try (Connection connection = requireDataSource().getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "DELETE FROM proauth_players WHERE uuid = ?")) {
                statement.setString(1, uuid.toString());
                return statement.executeUpdate() == 1;
            }
        });
    }

    public CompletableFuture<Long> count() {
        return submit(() -> {
            try (Connection connection = requireDataSource().getConnection();
                 Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM proauth_players")) {
                return result.next() ? result.getLong(1) : 0L;
            }
        });
    }

    private PlayerData readPlayer(ResultSet result) throws SQLException {
        String world = result.getString("last_world");
        LocationSnapshot location = world == null ? null : new LocationSnapshot(
                world, result.getDouble("last_x"), result.getDouble("last_y"), result.getDouble("last_z"),
                result.getFloat("last_yaw"), result.getFloat("last_pitch"));
        return new PlayerData(UUID.fromString(result.getString("uuid")), result.getString("player_name"),
                result.getString("password_hash"), result.getLong("registered_at"),
                result.getLong("last_login_at"), result.getString("last_ip"), location);
    }

    private boolean isConstraintViolation(SQLException exception) {
        return exception.getSQLState() != null && exception.getSQLState().startsWith("23")
                || exception.getErrorCode() == 19;
    }

    private HikariDataSource requireDataSource() {
        if (!initialized || dataSource == null || dataSource.isClosed()) {
            throw new IllegalStateException("Database is not ready.");
        }
        return dataSource;
    }

    private <T> CompletableFuture<T> submit(SqlOperation<T> operation) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return operation.run();
            } catch (SQLException exception) {
                throw new IllegalStateException("Database operation failed.", exception);
            }
        }, executor);
    }

    @Override
    public void close() {
        initialized = false;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        closeDataSource();
    }

    private void closeDataSource() {
        HikariDataSource source = dataSource;
        dataSource = null;
        if (source != null && !source.isClosed()) {
            source.close();
        }
    }

    @FunctionalInterface
    private interface SqlOperation<T> {
        T run() throws SQLException;
    }

    private record DatabaseSettings(
            String type,
            String sqliteFile,
            String host,
            int port,
            String database,
            String username,
            String password,
            boolean useSsl,
            int poolSize,
            long connectionTimeoutMs
    ) {
    }
}
