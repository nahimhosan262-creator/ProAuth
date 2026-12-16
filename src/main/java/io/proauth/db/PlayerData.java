package io.proauth.db;

import java.util.UUID;

public record PlayerData(
        UUID uuid,
        String playerName,
        String passwordHash,
        long registeredAt,
        long lastLoginAt,
        String lastIp,
        LocationSnapshot lastLocation
) {
}
