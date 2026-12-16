package io.proauth.db;

import org.bukkit.Location;
import org.bukkit.World;

public record LocationSnapshot(String world, double x, double y, double z, float yaw, float pitch) {
    public static LocationSnapshot from(Location location) {
        return new LocationSnapshot(
                location.getWorld().getName(), location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch()
        );
    }

    public Location toLocation(World targetWorld) {
        return new Location(targetWorld, x, y, z, yaw, pitch);
    }
}
