package io.proauth.db;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

public final class SchemaMigrator {
    private static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, "Create player accounts", SchemaMigrator::createPlayerTable),
            new Migration(2, "Index player login timestamps", SchemaMigrator::createLoginIndex)
    );

    public void migrate(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            createMigrationTables(connection);
            int legacyVersion = currentLegacyVersion(connection);
            int trackedVersion = currentTrackedVersion(connection);
            int latestVersion = MIGRATIONS.getLast().version();
            if (legacyVersion > latestVersion || trackedVersion > latestVersion) {
                throw new SQLException("Database schema is newer than this ProAuth version.");
            }

            for (Migration migration : MIGRATIONS) {
                if (isTracked(connection, migration.version())) {
                    continue;
                }
                apply(connection, migration);
            }
            updateLegacyVersion(connection, latestVersion);
        }
    }

    private void createMigrationTables(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS proauth_schema (
                        version INTEGER NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS proauth_schema_migrations (
                        version INTEGER NOT NULL PRIMARY KEY,
                        description VARCHAR(255) NOT NULL,
                        applied_at BIGINT NOT NULL
                    )
                    """);
        }
    }

    private int currentLegacyVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT MAX(version) FROM proauth_schema")) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    private int currentTrackedVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT MAX(version) FROM proauth_schema_migrations")) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    private boolean isTracked(Connection connection, int version) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM proauth_schema_migrations WHERE version = ?")) {
            statement.setInt(1, version);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    private void apply(Connection connection, Migration migration) throws SQLException {
        boolean originalAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            migration.action().apply(connection);
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO proauth_schema_migrations (version, description, applied_at)
                    VALUES (?, ?, ?)
                    """)) {
                statement.setInt(1, migration.version());
                statement.setString(2, migration.description());
                statement.setLong(3, System.currentTimeMillis());
                statement.executeUpdate();
            }
            updateLegacyVersion(connection, migration.version());
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            try {
                connection.rollback();
            } catch (SQLException rollbackFailure) {
                exception.addSuppressed(rollbackFailure);
            }
            throw exception;
        } finally {
            connection.setAutoCommit(originalAutoCommit);
        }
    }

    private void updateLegacyVersion(Connection connection, int version) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM proauth_schema");
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO proauth_schema (version) VALUES (?)")) {
            statement.setInt(1, version);
            statement.executeUpdate();
        }
    }

    private static void createPlayerTable(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS proauth_players (
                        uuid VARCHAR(36) NOT NULL PRIMARY KEY,
                        player_name VARCHAR(16) NOT NULL,
                        password_hash VARCHAR(100) NOT NULL,
                        registered_at BIGINT NOT NULL,
                        last_login_at BIGINT NOT NULL,
                        last_ip VARCHAR(64),
                        last_world VARCHAR(128),
                        last_x DOUBLE,
                        last_y DOUBLE,
                        last_z DOUBLE,
                        last_yaw REAL,
                        last_pitch REAL
                    )
                    """);
        }
        createIndexIfMissing(connection, "proauth_name_idx", "player_name");
    }

    private static void createLoginIndex(Connection connection) throws SQLException {
        createIndexIfMissing(connection, "proauth_login_idx", "last_login_at");
    }

    private static void createIndexIfMissing(Connection connection, String indexName, String column) throws SQLException {
        if (hasIndex(connection, indexName)) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE INDEX " + indexName + " ON proauth_players (" + column + ")");
        }
    }

    private static boolean hasIndex(Connection connection, String expectedName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        try (ResultSet indexes = metadata.getIndexInfo(connection.getCatalog(), null,
                "proauth_players", false, false)) {
            while (indexes.next()) {
                if (expectedName.equalsIgnoreCase(indexes.getString("INDEX_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private record Migration(int version, String description, MigrationAction action) {
    }

    @FunctionalInterface
    private interface MigrationAction {
        void apply(Connection connection) throws SQLException;
    }
}
