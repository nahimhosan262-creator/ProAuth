package io.proauth.auth;

import io.proauth.ProAuthPlugin;
import io.proauth.db.DatabaseManager;
import io.proauth.db.LocationSnapshot;
import io.proauth.db.PlayerData;
import io.proauth.integration.FloodgateSupport;
import io.proauth.location.LocationService;
import io.proauth.ui.AuthUi;
import io.proauth.ui.MessageService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.mindrot.jbcrypt.BCrypt;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class AuthService implements AutoCloseable {
    private enum State { PENDING, REGISTER_REQUIRED, LOGIN_REQUIRED, AUTHENTICATING, AUTHENTICATED }

    private final ProAuthPlugin plugin;
    private final DatabaseManager database;
    private final LocationService locations;
    private final MessageService messages;
    private final AuthUi ui;
    private final AuthIsolation isolation;
    private final FloodgateSupport floodgate;
    private final ExecutorService passwordExecutor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "ProAuth-Password");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerData> records = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> failedAttempts = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lockedUntil = new ConcurrentHashMap<>();
    private final AuthTimeoutTracker timeouts = new AuthTimeoutTracker();
    private final Map<UUID, Location> internalTeleports = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<Boolean>> teleportQueues = new ConcurrentHashMap<>();
    private final Set<UUID> bedrockAuthExempt = ConcurrentHashMap.newKeySet();
    private final Map<String, ArrayDeque<Long>> joinWindows = new ConcurrentHashMap<>();
    private volatile boolean databaseReady;
    private volatile boolean databaseFailed;
    private long lastJoinWindowCleanup;

    public AuthService(ProAuthPlugin plugin, DatabaseManager database, LocationService locations,
                       MessageService messages, AuthUi ui, AuthIsolation isolation) {
        this.plugin = plugin;
        this.database = database;
        this.locations = locations;
        this.messages = messages;
        this.ui = ui;
        this.isolation = isolation;
        this.floodgate = new FloodgateSupport(plugin);
    }

    public void initialize() {
        database.initialize().whenComplete((ignored, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (failure != null) {
                databaseFailed = true;
                plugin.getLogger().severe("Database startup failed: " + rootMessage(failure));
                for (Player player : Bukkit.getOnlinePlayers()) {
                    player.kick(messages.text("db-error"));
                }
                return;
            }
            databaseReady = true;
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (states.get(player.getUniqueId()) == State.PENDING) {
                    loadAccount(player);
                } else if (!isAuthenticated(player)) {
                    begin(player);
                }
            }
        }));
    }

    public void begin(Player player) {
        UUID uuid = player.getUniqueId();
        if (!plugin.getConfig().getBoolean("bedrock.require-authentication", false)
                && floodgate.isFloodgatePlayer(uuid)) {
            bedrockAuthExempt.add(uuid);
            states.put(uuid, State.AUTHENTICATED);
            isolation.release(player);
            isolation.syncVisibility(player);
            String serverName = plugin.getConfig().getString("welcome.server-name", plugin.getServer().getName());
            Map<String, String> replacements = Map.of("server", serverName);
            ui.showWelcome(player,
                    ui.welcomeText("welcome.login-title", "&aWelcome back!", replacements),
                    ui.welcomeText("welcome.login-subtitle", "", replacements));
            messages.sendConfigured(player,
                    ui.welcomeText("welcome.login-message", "&eWelcome back!", replacements), Map.of());
            return;
        }
        bedrockAuthExempt.remove(uuid);
        if (player.hasPermission("proauth.bypass")) {
            states.put(uuid, State.AUTHENTICATED);
            isolation.release(player);
            isolation.syncVisibility(player);
            return;
        }
        if (databaseFailed) {
            player.kick(messages.text("db-error"));
            return;
        }
        if (states.get(player.getUniqueId()) == State.PENDING && !databaseReady) {
            isolation.isolate(player);
            teleportToAuth(player, "register");
            return;
        }
        if (!allowJoin(player)) {
            player.kick(messages.text("bot-blocked"));
            return;
        }
        Long lockExpiry = lockedUntil.get(player.getUniqueId());
        if (lockExpiry != null && lockExpiry <= System.currentTimeMillis()) {
            lockedUntil.remove(player.getUniqueId());
            failedAttempts.remove(player.getUniqueId());
        }
        states.put(player.getUniqueId(), State.PENDING);
        isolation.isolate(player);
        teleportToAuth(player, "register");
        if (!databaseReady) {
            return;
        }
        loadAccount(player);
    }

    private void loadAccount(Player player) {
        database.find(player.getUniqueId()).whenComplete((data, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || states.get(player.getUniqueId()) != State.PENDING) {
                return;
            }
            if (failure != null) {
                plugin.getLogger().warning("Could not load account for " + player.getUniqueId() + ": " + rootMessage(failure));
                player.kick(messages.text("db-error"));
                return;
            }
            if (data.isEmpty()) {
                requireRegistration(player);
                return;
            }
            PlayerData record = data.get();
            records.put(player.getUniqueId(), record);
            requireLogin(player);
        }));
    }

    public void register(Player player, String password, String confirmation) {
        if (!isState(player, State.REGISTER_REQUIRED)) {
            respondCurrentState(player);
            return;
        }
        if (!password.equals(confirmation)) {
            messages.send(player, "password-mismatch");
            return;
        }
        String validation = validatePassword(password);
        if (validation != null) {
            sendPasswordValidation(player, validation);
            return;
        }
        int cost = Math.max(4, Math.min(16, plugin.getConfig().getInt("password.bcrypt-cost", 12)));
        UUID uuid = player.getUniqueId();
        String playerName = player.getName();
        String ip = playerIp(player);
        CompletableFuture.supplyAsync(() -> BCrypt.hashpw(password, BCrypt.gensalt(cost)), passwordExecutor)
                .thenCompose(hash -> database.create(uuid, playerName, hash, ip))
                .whenComplete((created, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline() || !isState(player, State.REGISTER_REQUIRED)) {
                        return;
                    }
                    if (failure != null) {
                        plugin.getLogger().warning("Registration failed for " + uuid + ": " + rootMessage(failure));
                        messages.send(player, "db-error");
                    } else if (!created) {
                        messages.send(player, "already-registered");
                        begin(player);
                    } else {
                        messages.send(player, "register-success");
                        database.find(uuid).whenComplete((data, readFailure) -> Bukkit.getScheduler().runTask(plugin, () -> {
                            if (readFailure != null || data.isEmpty()) {
                                player.kick(messages.text("db-error"));
                                return;
                            }
                            records.put(uuid, data.get());
                            completeAuthentication(player, data.get(), true);
                        }));
                    }
                }));
    }

    public void login(Player player, String password) {
        if (!isState(player, State.LOGIN_REQUIRED)) {
            respondCurrentState(player);
            return;
        }
        long lockUntil = lockedUntil.getOrDefault(player.getUniqueId(), 0L);
        if (lockUntil > System.currentTimeMillis()) {
            messages.send(player, "locked", Map.of("seconds",
                    Long.toString(Math.max(1, (lockUntil - System.currentTimeMillis() + 999) / 1000))));
            return;
        }
        if (lockUntil > 0) {
            lockedUntil.remove(player.getUniqueId());
            failedAttempts.remove(player.getUniqueId());
        }
        PlayerData record = records.get(player.getUniqueId());
        if (record == null) {
            messages.send(player, "db-error");
            return;
        }
        UUID uuid = player.getUniqueId();
        String playerName = player.getName();
        String ip = playerIp(player);
        CompletableFuture.supplyAsync(() -> BCrypt.checkpw(password, record.passwordHash()), passwordExecutor)
                .thenCompose(valid -> valid ? database.updateLogin(uuid, playerName, ip)
                        .thenApply(ignored -> true) : CompletableFuture.completedFuture(false))
                .whenComplete((valid, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline() || !isState(player, State.LOGIN_REQUIRED)) {
                        return;
                    }
                    if (failure != null) {
                        plugin.getLogger().warning("Login failed for " + uuid + ": " + rootMessage(failure));
                        messages.send(player, "db-error");
                    } else if (valid) {
                        failedAttempts.remove(uuid);
                        lockedUntil.remove(uuid);
                        messages.send(player, "login-success");
                        completeAuthentication(player, record, false);
                    } else {
                        int failures = failedAttempts.merge(uuid, 1, Integer::sum);
                        int maximum = Math.max(1, plugin.getConfig().getInt("login.maximum-attempts", 5));
                        int remaining = Math.max(0, maximum - failures);
                        if (remaining == 0) {
                            long until = System.currentTimeMillis()
                                    + Math.max(1, plugin.getConfig().getLong("login.lockout-seconds", 300)) * 1000;
                            lockedUntil.put(uuid, until);
                            messages.send(player, "locked", Map.of("seconds",
                                    Long.toString(Math.max(1, plugin.getConfig().getLong("login.lockout-seconds", 300)))));
                        } else {
                            messages.send(player, "attempt-count", Map.of("remaining", Integer.toString(remaining)));
                        }
                    }
                }));
    }

    public void logout(Player player) {
        if (!isAuthenticated(player)) {
            messages.send(player, "login-required");
            return;
        }
        if (player.hasPermission("proauth.bypass") || bedrockAuthExempt.contains(player.getUniqueId())) {
            messages.send(player, "already-authenticated");
            return;
        }
        UUID uuid = player.getUniqueId();
        saveLastLocation(player).whenComplete((ignored, failure) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline() || !isAuthenticated(player)) {
                        return;
                    }
                    if (failure != null) {
                        plugin.getLogger().warning("Could not save gameplay location before logout for "
                                + uuid + ": " + rootMessage(failure));
                        messages.send(player, "db-error");
                        return;
                    }
                    states.put(uuid, State.LOGIN_REQUIRED);
                    isolation.isolate(player);
                    teleportToAuth(player, "register");
                    messages.send(player, "logout-success");
                    ui.show(player, false);
                    scheduleTimeout(player);
                }));
    }

    public void changePassword(Player player, String oldPassword, String newPassword) {
        if (!isAuthenticated(player)) {
            messages.send(player, "login-required");
            return;
        }
        PlayerData record = records.get(player.getUniqueId());
        if (record == null) {
            messages.send(player, "player-not-found");
            return;
        }
        String validation = validatePassword(newPassword);
        if (validation != null) {
            sendPasswordValidation(player, validation);
            return;
        }
        UUID uuid = player.getUniqueId();
        int cost = Math.max(4, Math.min(16, plugin.getConfig().getInt("password.bcrypt-cost", 12)));
        CompletableFuture.supplyAsync(() -> BCrypt.checkpw(oldPassword, record.passwordHash()), passwordExecutor)
                .thenCompose(valid -> {
                    if (!valid) {
                        return CompletableFuture.completedFuture((String) null);
                    }
                    return CompletableFuture.supplyAsync(() -> BCrypt.hashpw(newPassword, BCrypt.gensalt(cost)), passwordExecutor)
                            .thenCompose(hash -> database.updatePassword(uuid, hash).thenApply(ignored -> hash));
                }).whenComplete((changed, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    if (failure != null) {
                        plugin.getLogger().warning("Password change failed for " + uuid + ": " + rootMessage(failure));
                        messages.send(player, "db-error");
                    } else if (changed != null) {
                        records.put(uuid, new PlayerData(record.uuid(), record.playerName(), changed,
                                record.registeredAt(), record.lastLoginAt(), record.lastIp(), record.lastLocation()));
                        messages.send(player, "password-changed");
                    } else {
                        messages.send(player, "invalid-password");
                    }
                }));
    }

    public void unregister(Player player, String password) {
        if (!isAuthenticated(player)) {
            messages.send(player, "login-required");
            return;
        }
        PlayerData record = records.get(player.getUniqueId());
        if (record == null) {
            messages.send(player, "player-not-found");
            return;
        }
        UUID uuid = player.getUniqueId();
        CompletableFuture.supplyAsync(() -> BCrypt.checkpw(password, record.passwordHash()), passwordExecutor)
                .thenCompose(valid -> valid ? database.delete(uuid).thenApply(deleted -> deleted)
                        : CompletableFuture.completedFuture(false))
                .whenComplete((deleted, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    if (failure != null) {
                        plugin.getLogger().warning("Account deletion failed for " + uuid + ": " + rootMessage(failure));
                        messages.send(player, "db-error");
                    } else if (deleted) {
                        records.remove(uuid);
                        states.put(uuid, State.REGISTER_REQUIRED);
                        isolation.isolate(player);
                        messages.send(player, "account-deleted");
                        teleportToAuth(player, "register");
                        ui.show(player, true);
                        scheduleTimeout(player);
                    } else {
                        messages.send(player, "invalid-password");
                    }
                }));
    }

    public CompletableFuture<Void> saveLastLocation(Player player) {
        if (!isAuthenticated(player) || player.hasPermission("proauth.bypass")
                || bedrockAuthExempt.contains(player.getUniqueId())) {
            return CompletableFuture.completedFuture(null);
        }
        Location location = player.getLocation();
        if (locations.isAuthenticationLocation(location)) {
            return CompletableFuture.completedFuture(null);
        }
        LocationSnapshot snapshot = LocationSnapshot.from(location);
        UUID uuid = player.getUniqueId();
        return database.saveLocation(uuid, snapshot).thenRun(() -> records.computeIfPresent(uuid, (ignored, record) ->
                new PlayerData(record.uuid(), record.playerName(), record.passwordHash(),
                        record.registeredAt(), record.lastLoginAt(), record.lastIp(), snapshot)))
                .whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        plugin.getLogger().warning("Could not save last location for " + uuid + ": "
                                + rootMessage(failure));
                    }
                });
    }

    public boolean isExpectedInternalTeleport(Player player, Location destination) {
        Location expected = internalTeleports.get(player.getUniqueId());
        return expected != null && sameLocation(expected, destination);
    }

    private boolean sameLocation(Location first, Location second) {
        return second != null && first.getWorld().getUID().equals(second.getWorld().getUID())
                && Double.compare(first.getX(), second.getX()) == 0
                && Double.compare(first.getY(), second.getY()) == 0
                && Double.compare(first.getZ(), second.getZ()) == 0;
    }

    public void clear(Player player) {
        UUID uuid = player.getUniqueId();
        states.remove(uuid);
        records.remove(uuid);
        timeouts.remove(uuid);
        ui.hideBossBar(player);
        isolation.release(player);
        internalTeleports.remove(uuid);
        bedrockAuthExempt.remove(uuid);
        if (!lockedUntil.containsKey(uuid)) {
            failedAttempts.remove(uuid);
        }
    }

    public boolean isAuthenticated(Player player) {
        return states.get(player.getUniqueId()) == State.AUTHENTICATED;
    }

    public String stateName(Player player) {
        return states.getOrDefault(player.getUniqueId(), State.PENDING).name();
    }

    public CompletableFuture<Optional<PlayerData>> findByName(String name) {
        return database.findByName(name);
    }

    public CompletableFuture<Boolean> adminUnregister(UUID uuid) {
        return database.delete(uuid);
    }

    public void adminUnregistered(Player player) {
        records.remove(player.getUniqueId());
        failedAttempts.remove(player.getUniqueId());
        lockedUntil.remove(player.getUniqueId());
        states.put(player.getUniqueId(), State.REGISTER_REQUIRED);
        isolation.isolate(player);
        teleportToAuth(player, "register");
        ui.show(player, true);
        scheduleTimeout(player);
    }

    public CompletableFuture<Void> adminChangePassword(UUID uuid, String playerName, String password) {
        String validation = validatePassword(password);
        if (validation != null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(validation));
        }
        int cost = Math.max(4, Math.min(16, plugin.getConfig().getInt("password.bcrypt-cost", 12)));
        return CompletableFuture.supplyAsync(() -> BCrypt.hashpw(password, BCrypt.gensalt(cost)), passwordExecutor)
                .thenCompose(hash -> database.updatePassword(uuid, hash)
                        .thenCompose(ignored -> database.find(uuid))
                        .thenAccept(data -> data.ifPresent(value -> records.put(uuid, value))));
    }

    public CompletableFuture<Long> accountCount() {
        return database.count();
    }

    private void completeAuthentication(Player player, PlayerData record, boolean registering) {
        Location destination = registering
                ? locations.restoreLocation(player, null)
                : locations.restoreLocation(player, record.lastLocation());
        UUID uuid = player.getUniqueId();
        states.put(uuid, State.AUTHENTICATING);
        queueInternalTeleport(player, destination).whenComplete((restored, failure) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    boolean teleportSucceeded = failure == null && Boolean.TRUE.equals(restored);
                    if (!teleportSucceeded) {
                        plugin.getLogger().warning("Async gameplay-location restoration failed for " + uuid
                                + (failure == null ? "." : ": " + rootMessage(failure)));
                        teleportSucceeded = player.teleport(destination);
                    }
                    if (!teleportSucceeded) {
                        player.kick(messages.text("teleport-error"));
                        return;
                    }
                    states.put(uuid, State.AUTHENTICATED);
                    timeouts.remove(uuid);
                    ui.hideBossBar(player);
                    isolation.release(player);
                    failedAttempts.remove(uuid);
                    lockedUntil.remove(uuid);
                    records.put(uuid, record);
                    String welcomePath = registering ? "welcome.register-message" : "welcome.login-message";
                    String defaultWelcome = registering
                            ? "&aWelcome to {server}!" : "&eWelcome back!";
                    String welcome = plugin.getConfig().getString(welcomePath, defaultWelcome);
                    String serverName = plugin.getConfig().getString("welcome.server-name",
                            plugin.getServer().getName());
                    messages.sendConfigured(player, welcome, Map.of("server", serverName));
                    String titlePath = registering ? "welcome.register-title" : "welcome.login-title";
                    String subtitlePath = registering ? "welcome.register-subtitle" : "welcome.login-subtitle";
                    String defaultSubtitle = registering ? "&fRegistration successful" : "&fLogin successful";
                    ui.showWelcome(player,
                            ui.welcomeText(titlePath, defaultWelcome, Map.of("server", serverName)),
                            ui.welcomeText(subtitlePath, defaultSubtitle, Map.of("server", serverName)));
                }));
    }

    private void requireRegistration(Player player) {
        states.put(player.getUniqueId(), State.REGISTER_REQUIRED);
        isolation.isolate(player);
        messages.send(player, "register-required");
        ui.show(player, true);
        scheduleTimeout(player);
    }

    private void requireLogin(Player player) {
        states.put(player.getUniqueId(), State.LOGIN_REQUIRED);
        isolation.isolate(player);
        messages.send(player, "login-required");
        ui.show(player, false);
        scheduleTimeout(player);
    }

    private void teleportToAuth(Player player, String key) {
        Optional<Location> target = isolation.spawnLocation();
        String destinationName = target.isPresent() ? "dark-void" : key;
        if (target.isEmpty()) {
            target = locations.get(key);
        }
        if (target.isEmpty()) {
            plugin.getLogger().warning("No " + key + " location is configured; falling back to default spawn.");
            target = locations.get("spawn");
        }
        target.ifPresent(location -> {
            if (sameLocation(location, player.getLocation())) {
                return;
            }
            queueInternalTeleport(player, location)
                    .whenComplete((success, failure) ->
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (failure != null || !Boolean.TRUE.equals(success)) {
                                plugin.getLogger().warning("Could not teleport " + player.getUniqueId() + " to "
                                        + destinationName + " location"
                                        + (failure == null ? "." : ": " + rootMessage(failure)));
                            }
                        }));
        });
    }

    private CompletableFuture<Boolean> queueInternalTeleport(Player player, Location destination) {
        UUID uuid = player.getUniqueId();
        CompletableFuture<Boolean> queued = new CompletableFuture<>();
        CompletableFuture<Boolean> previous = teleportQueues.put(uuid, queued);
        Runnable startTeleport = () -> {
            if (!player.isOnline()) {
                queued.complete(false);
                return;
            }
            Location expected = destination.clone();
            internalTeleports.put(uuid, expected);
            player.teleportAsync(destination).whenComplete((success, failure) -> {
                internalTeleports.remove(uuid, expected);
                if (failure != null) {
                    queued.completeExceptionally(failure);
                } else {
                    queued.complete(Boolean.TRUE.equals(success));
                }
            });
        };
        if (previous == null) {
            startTeleport.run();
        } else {
            previous.whenComplete((ignored, failure) ->
                    Bukkit.getScheduler().runTask(plugin, startTeleport));
        }
        queued.whenComplete((ignored, failure) -> teleportQueues.remove(uuid, queued));
        return queued;
    }

    private void scheduleTimeout(Player player) {
        long durationMillis = timeoutMillis();
        timeouts.start(player.getUniqueId(), System.currentTimeMillis(), durationMillis);
        ui.bossBar(player, isState(player, State.REGISTER_REQUIRED), durationMillis, durationMillis);
    }

    public void refreshTimeouts() {
        timeouts.updateDuration(timeoutMillis());
    }

    public Optional<AuthTimeoutSnapshot> timeoutSnapshot(UUID uuid) {
        return timeouts.snapshot(uuid, System.currentTimeMillis());
    }

    private long timeoutMillis() {
        return Math.max(1L, plugin.getConfig().getLong("login.timeout-seconds", 60)) * 1_000L;
    }

    public void tick() {
        long now = System.currentTimeMillis();
        lockedUntil.forEach((uuid, until) -> {
            if (until <= now && lockedUntil.remove(uuid, until)) {
                failedAttempts.remove(uuid);
            }
        });
        if (now - lastJoinWindowCleanup >= 60_000) {
            lastJoinWindowCleanup = now;
            long window = Math.max(1, plugin.getSecurityConfig().getLong("anti-bot.window-seconds", 60)) * 1000;
            joinWindows.forEach((ip, times) -> {
                synchronized (times) {
                    while (!times.isEmpty() && now - times.peekFirst() > window) {
                        times.removeFirst();
                    }
                    if (times.isEmpty()) {
                        joinWindows.remove(ip, times);
                    }
                }
            });
        }
        for (Map.Entry<UUID, AuthTimeoutTracker.Entry> entry : timeouts.entries()) {
            UUID uuid = entry.getKey();
            if (entry.getValue().deadlineMillis() <= now) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null && !isAuthenticated(player)) {
                    timeouts.remove(uuid);
                    ui.hideBossBar(player);
                    player.kick(messages.text("timed-out"));
                }
            } else {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null) {
                    ui.actionBar(player, isState(player, State.REGISTER_REQUIRED));
                }
            }
        }
    }

    private boolean allowJoin(Player player) {
        if (!plugin.getSecurityConfig().getBoolean("anti-bot.enabled", true)) {
            return true;
        }
        String ip = playerIp(player);
        if (ip.isEmpty()) {
            return true;
        }
        long now = System.currentTimeMillis();
        long window = Math.max(1, plugin.getSecurityConfig().getLong("anti-bot.window-seconds", 60)) * 1000;
        int maximum = Math.max(1, plugin.getSecurityConfig().getInt("anti-bot.maximum-joins-per-ip", 10));
        ArrayDeque<Long> times = joinWindows.computeIfAbsent(ip, ignored -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() > window) {
                times.removeFirst();
            }
            if (times.size() >= maximum) {
                return false;
            }
            times.addLast(now);
        }
        if (joinWindows.size() > 4096) {
            joinWindows.entrySet().removeIf(entry -> {
                synchronized (entry.getValue()) {
                    return entry.getValue().isEmpty() || now - entry.getValue().peekLast() > window;
                }
            });
        }
        return true;
    }

    private String validatePassword(String password) {
        return PasswordPolicy.accepts(password) ? null : "password-length";
    }

    private void sendPasswordValidation(Player player, String validation) {
        messages.send(player, validation);
    }

    private String playerIp(Player player) {
        return player.getAddress() == null || player.getAddress().getAddress() == null
                ? "" : player.getAddress().getAddress().getHostAddress();
    }

    private boolean isState(Player player, State required) {
        return states.get(player.getUniqueId()) == required;
    }

    private void respondCurrentState(Player player) {
        if (isAuthenticated(player)) {
            messages.send(player, "already-authenticated");
        } else if (isState(player, State.LOGIN_REQUIRED)) {
            messages.send(player, "login-required");
        } else if (isState(player, State.REGISTER_REQUIRED)) {
            messages.send(player, "register-required");
        } else if (isState(player, State.AUTHENTICATING)) {
            messages.send(player, "authentication-pending");
        } else {
            messages.send(player, "db-error");
        }
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    @Override
    public void close() {
        passwordExecutor.shutdown();
        try {
            if (!passwordExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                passwordExecutor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            passwordExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
