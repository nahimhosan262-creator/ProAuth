package io.proauth.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaMigratorTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void freshDatabaseAppliesAllMigrationsOnlyOnce() throws Exception {
        SQLiteDataSource dataSource = dataSource("fresh.db");
        SchemaMigrator migrator = new SchemaMigrator();

        migrator.migrate(dataSource);
        migrator.migrate(dataSource);

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet version = statement.executeQuery("SELECT MAX(version) FROM proauth_schema_migrations")) {
            assertTrue(version.next());
            assertEquals(2, version.getInt(1));
        }
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM proauth_schema_migrations")) {
            assertTrue(count.next());
            assertEquals(2, count.getInt(1));
        }
        try (Connection connection = dataSource.getConnection();
             ResultSet indexes = connection.getMetaData().getIndexInfo(null, null,
                     "proauth_players", false, false)) {
            boolean loginIndexFound = false;
            while (indexes.next()) {
                loginIndexFound |= "proauth_login_idx".equalsIgnoreCase(indexes.getString("INDEX_NAME"));
            }
            assertTrue(loginIndexFound);
        }
    }

    @Test
    void legacyVersionOneDatabaseKeepsPlayerDataAndUpgrades() throws Exception {
        SQLiteDataSource dataSource = dataSource("legacy.db");
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE proauth_schema (version INTEGER NOT NULL)");
            statement.executeUpdate("INSERT INTO proauth_schema (version) VALUES (1)");
            statement.executeUpdate("""
                    CREATE TABLE proauth_players (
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
            statement.executeUpdate("""
                    INSERT INTO proauth_players
                    (uuid, player_name, password_hash, registered_at, last_login_at, last_world,
                     last_x, last_y, last_z, last_yaw, last_pitch)
                    VALUES ('player-uuid', 'Player', '$2a$hash', 1, 2, 'world', 10.25, 64, -2.5, 90, 5)
                    """);
        }

        new SchemaMigrator().migrate(dataSource);

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet player = statement.executeQuery(
                     "SELECT last_world, last_x, last_y, last_z, last_yaw, last_pitch "
                             + "FROM proauth_players WHERE uuid = 'player-uuid'")) {
            assertTrue(player.next());
            assertEquals("world", player.getString(1));
            assertEquals(10.25, player.getDouble(2), 0.00001);
            assertEquals(64.0, player.getDouble(3), 0.00001);
            assertEquals(-2.5, player.getDouble(4), 0.00001);
            assertEquals(90.0f, player.getFloat(5), 0.00001f);
            assertEquals(5.0f, player.getFloat(6), 0.00001f);
        }
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet version = statement.executeQuery("SELECT MAX(version) FROM proauth_schema")) {
            assertTrue(version.next());
            assertEquals(2, version.getInt(1));
        }
    }

    @Test
    void gameplayLocationPersistsExactlyAfterDatabaseReopen() throws Exception {
        Path databasePath = temporaryDirectory.resolve("location.db");
        SQLiteDataSource dataSource = dataSource(databasePath);
        new SchemaMigrator().migrate(dataSource);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement insert = connection.prepareStatement("""
                     INSERT INTO proauth_players
                     (uuid, player_name, password_hash, registered_at, last_login_at)
                     VALUES (?, ?, ?, ?, ?)
                     """)) {
            insert.setString(1, "player-uuid");
            insert.setString(2, "Player");
            insert.setString(3, "$2a$hash");
            insert.setLong(4, 1);
            insert.setLong(5, 2);
            insert.executeUpdate();
        }

        try (Connection connection = dataSource.getConnection();
             PreparedStatement save = connection.prepareStatement("""
                     UPDATE proauth_players
                     SET last_world = ?, last_x = ?, last_y = ?, last_z = ?, last_yaw = ?, last_pitch = ?
                     WHERE uuid = ?
                     """)) {
            save.setString(1, "gameplay-world");
            save.setDouble(2, 128.375);
            save.setDouble(3, 72.0);
            save.setDouble(4, -41.625);
            save.setFloat(5, 179.75f);
            save.setFloat(6, -23.5f);
            save.setString(7, "player-uuid");
            assertEquals(1, save.executeUpdate());
        }

        SQLiteDataSource reopenedDataSource = dataSource(databasePath);
        try (Connection connection = reopenedDataSource.getConnection();
             PreparedStatement load = connection.prepareStatement("""
                     SELECT last_world, last_x, last_y, last_z, last_yaw, last_pitch
                     FROM proauth_players WHERE uuid = ?
                     """)) {
            load.setString(1, "player-uuid");
            try (ResultSet location = load.executeQuery()) {
                assertTrue(location.next());
                assertEquals("gameplay-world", location.getString("last_world"));
                assertEquals(128.375, location.getDouble("last_x"), 0.000001);
                assertEquals(72.0, location.getDouble("last_y"), 0.000001);
                assertEquals(-41.625, location.getDouble("last_z"), 0.000001);
                assertEquals(179.75f, location.getFloat("last_yaw"), 0.00001f);
                assertEquals(-23.5f, location.getFloat("last_pitch"), 0.00001f);
            }
        }
    }

    private SQLiteDataSource dataSource(String fileName) {
        return dataSource(temporaryDirectory.resolve(fileName));
    }

    private SQLiteDataSource dataSource(Path filePath) {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + filePath);
        return dataSource;
    }
}
