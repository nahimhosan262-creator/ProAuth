package io.proauth;

import io.proauth.auth.AuthIsolation;
import io.proauth.auth.AuthService;
import io.proauth.command.AuthCommand;
import io.proauth.command.PlayerAuthCommand;
import io.proauth.db.DatabaseManager;
import io.proauth.listener.AuthListener;
import io.proauth.location.LocationService;
import io.proauth.ui.AuthBossBar;
import io.proauth.ui.AuthUi;
import io.proauth.ui.MessageService;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;

public final class ProAuthPlugin extends JavaPlugin {
    private YamlConfiguration databaseConfig;
    private YamlConfiguration securityConfig;
    private YamlConfiguration messagesConfig;
    private DatabaseManager database;
    private LocationService locations;
    private MessageService messages;
    private AuthIsolation isolation;
    private AuthService auth;
    private AuthBossBar bossBar;

    @Override
    public void onEnable() {
        if (!getServer().getOnlineMode()) {
            getLogger().warning("Server online-mode is disabled. Configure secure proxy forwarding and block direct backend connections to prevent player-name impersonation.");
        }
        saveDefaultConfig();
        saveIfMissing("database.yml");
        saveIfMissing("security.yml");
        saveIfMissing("messages.yml");
        saveIfMissing("locations.yml");
        loadConfigurations();
        database = new DatabaseManager(this);
        isolation = new AuthIsolation(this);
        isolation.ensureVoidWorld();
        locations = new LocationService(this);
        messages = new MessageService(this);
        AuthUi ui = new AuthUi(this, messages);
        auth = new AuthService(this, database, locations, messages, ui, isolation);
        bossBar = new AuthBossBar(auth, ui);

        PlayerAuthCommand playerCommand = new PlayerAuthCommand(auth, messages);
        for (String name : List.of("register", "login", "logout", "changepassword", "unregister")) {
            getCommand(name).setExecutor(playerCommand);
            getCommand(name).setTabCompleter(playerCommand);
        }
        AuthCommand authCommand = new AuthCommand(this, auth, locations, messages);
        getCommand("auth").setExecutor(authCommand);
        getCommand("auth").setTabCompleter(authCommand);
        getServer().getPluginManager().registerEvents(new AuthListener(this, auth, locations, messages), this);
        getServer().getPluginManager().registerEvents(bossBar, this);
        getServer().getScheduler().runTaskTimer(this, auth::tick, 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, bossBar::tick, 20L, 20L);
        registerPlaceholderExpansion();
        auth.initialize();
        getLogger().info("ProAuth is enabled; database initialization is running asynchronously.");
    }

    private void saveIfMissing(String resource) {
        if (!new File(getDataFolder(), resource).exists()) {
            saveResource(resource, false);
        }
    }

    private void loadConfigurations() {
        reloadConfig();
        databaseConfig = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "database.yml"));
        securityConfig = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "security.yml"));
        messagesConfig = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "messages.yml"));
    }

    public void reloadAll() {
        loadConfigurations();
        locations.reload();
        if (isolation != null) {
            isolation.reload();
        }
        if (auth != null) {
            auth.refreshTimeouts();
        }
        if (bossBar != null) {
            bossBar.tick();
        }
    }

    private void registerPlaceholderExpansion() {
        if (!getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            return;
        }
        try {
            new io.proauth.integration.ProAuthExpansion(this, auth).register();
        } catch (LinkageError error) {
            getLogger().warning("PlaceholderAPI was found but its integration could not load: " + error.getMessage());
        }
    }

    @Override
    public void onDisable() {
        if (bossBar != null) {
            bossBar.close();
        }
        if (auth != null) {
            getServer().getOnlinePlayers().forEach(auth::saveLastLocation);
            auth.close();
        }
        if (isolation != null) {
            isolation.close();
        }
        if (database != null) {
            database.close();
        }
        getLogger().info("ProAuth database connections have been closed.");
    }

    public YamlConfiguration getDatabaseConfig() {
        return databaseConfig;
    }

    public YamlConfiguration getSecurityConfig() {
        return securityConfig;
    }

    public YamlConfiguration getMessagesConfig() {
        return messagesConfig;
    }

    public LocationService getLocations() {
        return locations;
    }

    public AuthIsolation getIsolation() {
        return isolation;
    }

    public AuthService getAuth() {
        return auth;
    }

    public DatabaseManager getDatabase() {
        return database;
    }
}
