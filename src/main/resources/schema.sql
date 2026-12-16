-- Reference schema. SchemaMigrator applies and records ordered versioned migrations.
CREATE TABLE proauth_schema (
    version INTEGER NOT NULL
);

CREATE TABLE proauth_schema_migrations (
    version INTEGER NOT NULL PRIMARY KEY,
    description VARCHAR(255) NOT NULL,
    applied_at BIGINT NOT NULL
);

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
);

CREATE INDEX proauth_name_idx ON proauth_players (player_name);
CREATE INDEX proauth_login_idx ON proauth_players (last_login_at);
