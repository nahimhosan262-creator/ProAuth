package io.proauth.location;

import io.proauth.ProAuthPlugin;
import io.proauth.db.LocationSnapshot;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.Optional;

public final class LocationService {
    private final ProAuthPlugin plugin;
    private final File file;
    private YamlConfiguration locations;

    public LocationService(ProAuthPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "locations.yml");
        reload();
    }

    public void reload() {
        if (!file.exists()) {
            plugin.saveResource("locations.yml", false);
        }
        locations = YamlConfiguration.loadConfiguration(file);
    }

    public void set(String key, Location location) throws IOException {
        locations.set("locations." + key + ".world", location.getWorld().getName());
        locations.set("locations." + key + ".x", location.getX());
        locations.set("locations." + key + ".y", location.getY());
        locations.set("locations." + key + ".z", location.getZ());
        locations.set("locations." + key + ".yaw", location.getYaw());
        locations.set("locations." + key + ".pitch", location.getPitch());
        locations.save(file);
    }

    public Optional<Location> get(String key) {
        String base = "locations." + key;
        String worldName = locations.getString(base + ".world");
        World world = worldName == null ? null : Bukkit.getWorld(worldName);
        if (world == null || !locations.contains(base + ".x")) {
            return Optional.empty();
        }
        Location location = new Location(world, locations.getDouble(base + ".x"),
                locations.getDouble(base + ".y"), locations.getDouble(base + ".z"),
                (float) locations.getDouble(base + ".yaw"), (float) locations.getDouble(base + ".pitch"));
        return isSafeCoordinate(world, LocationSnapshot.from(location))
                ? Optional.of(location) : Optional.empty();
    }

    public Location restoreLocation(Player player, LocationSnapshot snapshot) {
        if (snapshot != null) {
            World savedWorld = Bukkit.getWorld(snapshot.world());
            if (savedWorld != null && isSafeCoordinate(savedWorld, snapshot)) {
                Location saved = snapshot.toLocation(savedWorld);
                if (!isAuthenticationLocation(saved)) {
                    return saved;
                }
            }
        }
        Optional<Location> spawn = get("spawn");
        if (spawn.isPresent() && !isDarkWorld(spawn.get().getWorld())) {
            return spawn.get();
        }
        return player.getServer().getWorlds().stream()
                .filter(world -> !isDarkWorld(world))
                .findFirst()
                .orElseGet(() -> player.getServer().getWorlds().getFirst())
                .getSpawnLocation();
    }

    public boolean isAuthenticationLocation(Location candidate) {
        if (isDarkWorld(candidate.getWorld())) {
            return true;
        }
        double radius = Math.max(0, plugin.getConfig().getDouble(
                "locations.auth-location-protection-radius", 2.0));
        double radiusSquared = radius * radius;
        return get("register").filter(location -> sameArea(candidate, location, radiusSquared)).isPresent();
    }

    private boolean isDarkWorld(World world) {
        return plugin.getIsolation() != null && plugin.getIsolation().isDarkWorld(world);
    }

    private boolean sameArea(Location first, Location second, double radiusSquared) {
        return first.getWorld().getUID().equals(second.getWorld().getUID())
                && first.distanceSquared(second) <= radiusSquared;
    }

    private boolean isSafeCoordinate(World world, LocationSnapshot snapshot) {
        return Double.isFinite(snapshot.x()) && Double.isFinite(snapshot.y()) && Double.isFinite(snapshot.z())
                && Float.isFinite(snapshot.yaw()) && Float.isFinite(snapshot.pitch())
                && Math.abs(snapshot.x()) < 30_000_000 && Math.abs(snapshot.z()) < 30_000_000
                && snapshot.y() >= world.getMinHeight() && snapshot.y() <= world.getMaxHeight();
    }
}
