package io.proauth.auth;

import io.proauth.ProAuthPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.entity.Player;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class AuthIsolation {
    private static final int PLATFORM_CENTER_X = 8;
    private static final int PLATFORM_CENTER_Z = 8;
    private static final int PLATFORM_Y = 63;
    private static final double SPAWN_X = PLATFORM_CENTER_X + 0.5;
    private static final double SPAWN_Y = 64.0;
    private static final double SPAWN_Z = PLATFORM_CENTER_Z + 0.5;
    private static final long MIDNIGHT_TIME = 18_000L;

    private final ProAuthPlugin plugin;
    private final Set<UUID> isolated = ConcurrentHashMap.newKeySet();
    private final Map<UUID, List<PotionEffect>> savedEffects = new ConcurrentHashMap<>();
    private final Map<UUID, Set<PotionEffectType>> appliedEffects = new ConcurrentHashMap<>();
    private volatile World darkWorld;

    public AuthIsolation(ProAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isEnabled() {
        return plugin.getConfig().getBoolean("isolation.enabled", true);
    }

    public boolean isVoidWorldEnabled() {
        return isEnabled() && plugin.getConfig().getBoolean("isolation.use-void-world", true);
    }

    public boolean isHidePlayersEnabled() {
        return isEnabled() && plugin.getConfig().getBoolean("isolation.hide-players", true);
    }

    public void ensureVoidWorld() {
        if (!isVoidWorldEnabled()) {
            return;
        }
        String worldName = plugin.getConfig().getString("isolation.world-name", "proauth_void").trim();
        if (worldName.isEmpty()) {
            plugin.getLogger().warning("isolation.world-name is blank; falling back to authspawn for dark isolation.");
            return;
        }
        if (!Bukkit.getWorlds().isEmpty() && Bukkit.getWorlds().getFirst().getName().equalsIgnoreCase(worldName)) {
            plugin.getLogger().warning("isolation.world-name cannot match the main world '" + worldName
                    + "'; skipping void world creation.");
            return;
        }
        World existing = Bukkit.getWorld(worldName);
        if (existing != null && darkWorld != null && darkWorld.getUID().equals(existing.getUID())) {
            ensurePlatform(existing);
            return;
        }
        WorldCreator creator = new WorldCreator(worldName)
                .environment(World.Environment.NORMAL)
                .generateStructures(false)
                .generator(new EmptyVoidGenerator());
        World world = creator.createWorld();
        if (world == null) {
            plugin.getLogger().warning("Could not create dark auth world '" + worldName + "'.");
            return;
        }
        configureWorld(world);
        ensurePlatform(world);
        darkWorld = world;
    }

    public boolean isDarkWorld(World world) {
        if (world == null) {
            return false;
        }
        World current = darkWorld;
        if (current != null && current.getUID().equals(world.getUID())) {
            return true;
        }
        String configured = plugin.getConfig().getString("isolation.world-name", "proauth_void").trim();
        return !configured.isEmpty() && configured.equalsIgnoreCase(world.getName())
                && !Bukkit.getWorlds().isEmpty()
                && !Bukkit.getWorlds().getFirst().getUID().equals(world.getUID());
    }

    public Optional<Location> spawnLocation() {
        if (!isVoidWorldEnabled()) {
            return Optional.empty();
        }
        if (darkWorld == null) {
            ensureVoidWorld();
        }
        World world = darkWorld;
        if (world == null) {
            return Optional.empty();
        }
        ensurePlatform(world);
        return Optional.of(new Location(world, SPAWN_X, SPAWN_Y, SPAWN_Z, 0.0f, 0.0f));
    }

    public void isolate(Player player) {
        if (!isEnabled()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean newlyIsolated = isolated.add(uuid);
        if (newlyIsolated) {
            snapshotEffects(player);
        }
        applyDarkEffects(player);
        if (isHidePlayersEnabled()) {
            hideFromEveryone(player);
        }
    }

    public void release(Player player) {
        UUID uuid = player.getUniqueId();
        boolean wasIsolated = isolated.remove(uuid);
        restoreEffects(player);
        if (wasIsolated && player.isOnline()) {
            syncVisibility(player);
        }
    }

    public void syncVisibility(Player player) {
        UUID uuid = player.getUniqueId();
        if (!isHidePlayersEnabled()) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (other.getUniqueId().equals(uuid)) {
                    continue;
                }
                player.showPlayer(plugin, other);
                other.showPlayer(plugin, player);
            }
            return;
        }
        if (isolated.contains(uuid)) {
            hideFromEveryone(player);
            return;
        }
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.getUniqueId().equals(uuid)) {
                continue;
            }
            if (isolated.contains(other.getUniqueId())) {
                player.hidePlayer(plugin, other);
                other.hidePlayer(plugin, player);
            } else {
                player.showPlayer(plugin, other);
                other.showPlayer(plugin, player);
            }
        }
    }

    public void reload() {
        ensureVoidWorld();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!isEnabled()) {
                if (isolated.contains(player.getUniqueId())) {
                    release(player);
                }
                continue;
            }
            if (isolated.contains(player.getUniqueId())) {
                restoreEffects(player);
                snapshotEffects(player);
                applyDarkEffects(player);
            }
            syncVisibility(player);
        }
    }

    public void close() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            restoreEffects(player);
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.getUniqueId().equals(player.getUniqueId())) {
                    player.showPlayer(plugin, other);
                }
            }
        }
        isolated.clear();
        savedEffects.clear();
        appliedEffects.clear();
    }

    private void snapshotEffects(Player player) {
        UUID uuid = player.getUniqueId();
        List<PotionEffect> snapshot = new ArrayList<>();
        PotionEffect blindness = player.getPotionEffect(PotionEffectType.BLINDNESS);
        if (blindness != null) {
            snapshot.add(blindness);
        }
        PotionEffect darkness = player.getPotionEffect(PotionEffectType.DARKNESS);
        if (darkness != null) {
            snapshot.add(darkness);
        }
        if (!snapshot.isEmpty()) {
            savedEffects.put(uuid, snapshot);
        }
    }

    private void applyDarkEffects(Player player) {
        UUID uuid = player.getUniqueId();
        Set<PotionEffectType> applied = appliedEffects.computeIfAbsent(uuid, ignored -> new HashSet<>());
        if (plugin.getConfig().getBoolean("isolation.blindness", true)) {
            player.addPotionEffect(new PotionEffect(
                    PotionEffectType.BLINDNESS, PotionEffect.INFINITE_DURATION, 1, false, false, false), true);
            applied.add(PotionEffectType.BLINDNESS);
        }
        if (plugin.getConfig().getBoolean("isolation.darkness", true)) {
            player.addPotionEffect(new PotionEffect(
                    PotionEffectType.DARKNESS, PotionEffect.INFINITE_DURATION, 0, false, false, false), true);
            applied.add(PotionEffectType.DARKNESS);
        }
    }

    private void restoreEffects(Player player) {
        UUID uuid = player.getUniqueId();
        Set<PotionEffectType> applied = appliedEffects.remove(uuid);
        if (applied != null) {
            for (PotionEffectType type : applied) {
                player.removePotionEffect(type);
            }
        }
        List<PotionEffect> previous = savedEffects.remove(uuid);
        if (previous != null) {
            for (PotionEffect effect : previous) {
                player.addPotionEffect(effect, true);
            }
        }
    }

    private void hideFromEveryone(Player player) {
        UUID uuid = player.getUniqueId();
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.getUniqueId().equals(uuid)) {
                continue;
            }
            player.hidePlayer(plugin, other);
            other.hidePlayer(plugin, player);
        }
    }

    private void configureWorld(World world) {
        world.setAutoSave(false);
        world.setDifficulty(Difficulty.PEACEFUL);
        world.setSpawnFlags(false, false);
        world.setTime(MIDNIGHT_TIME);
        world.setStorm(false);
        world.setThundering(false);
        world.setClearWeatherDuration(Integer.MAX_VALUE);
        // Rule names differ between versions; rules a server does not have are skipped.
        rule(world, "false", "doDaylightCycle", "advance_time");
        rule(world, "false", "doWeatherCycle", "advance_weather");
        rule(world, "false", "doMobSpawning", "spawn_mobs");
        rule(world, "false", "spawnMonsters", "spawn_monsters");
        rule(world, "false", "doPatrolSpawning", "spawn_patrols");
        rule(world, "false", "doInsomnia", "spawn_phantoms");
        rule(world, "false", "doTraderSpawning", "spawn_wandering_traders");
        rule(world, "false", "doWardenSpawning", "spawn_wardens");
        rule(world, "true", "keepInventory", "keep_inventory");
        rule(world, "false", "announceAdvancements", "show_advancement_messages");
        rule(world, "false", "fallDamage", "fall_damage");
        rule(world, "false", "pvp");
        rule(world, "false", "locatorBar", "locator_bar");
        world.setSpawnLocation(0, (int) SPAWN_Y, 0);
    }

    private void ensurePlatform(World world) {
        for (int x = PLATFORM_CENTER_X - 1; x <= PLATFORM_CENTER_X + 1; x++) {
            for (int z = PLATFORM_CENTER_Z - 1; z <= PLATFORM_CENTER_Z + 1; z++) {
                var block = world.getBlockAt(x, PLATFORM_Y, z);
                if (block.getType() != Material.BLACK_CONCRETE) {
                    block.setType(Material.BLACK_CONCRETE, false);
                }
            }
        }
    }

    private static final class EmptyVoidGenerator extends ChunkGenerator {
        @Override
        public boolean shouldGenerateNoise() {
            return false;
        }

        @Override
        public boolean shouldGenerateSurface() {
            return false;
        }

        @Override
        public boolean shouldGenerateCaves() {
            return false;
        }

        @Override
        public boolean shouldGenerateDecorations() {
            return false;
        }

        @Override
        public boolean shouldGenerateMobs() {
            return false;
        }

        @Override
        public boolean shouldGenerateStructures() {
            return false;
        }

        @Override
        public Location getFixedSpawnLocation(World world, Random random) {
            return new Location(world, SPAWN_X, SPAWN_Y, SPAWN_Z, 0.0f, 0.0f);
        }
    }

    @SuppressWarnings("deprecation")
    private static void rule(org.bukkit.World world, String value, String... names) {
        for (String name : names) {
            if (world.isGameRule(name)) {
                world.setGameRuleValue(name, value);
                return;
            }
        }
    }
}
