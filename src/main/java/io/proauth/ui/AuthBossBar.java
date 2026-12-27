package io.proauth.ui;

import io.proauth.ProAuthPlugin;
import io.proauth.auth.AuthService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class AuthBossBar implements Listener {
    private final ProAuthPlugin plugin;
    private final AuthService auth;
    private final AuthUi ui;
    private final Map<UUID, Long> countdownStarts = new ConcurrentHashMap<>();
    private final Map<UUID, String> countdownStates = new ConcurrentHashMap<>();

    public AuthBossBar(ProAuthPlugin plugin, AuthService auth, AuthUi ui) {
        this.plugin = plugin;
        this.auth = auth;
        this.ui = ui;
    }

    public void tick() {
        long now = System.currentTimeMillis();
        long timeoutMillis = Math.max(1, plugin.getConfig().getLong("login.timeout-seconds", 60)) * 1000;
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            String state = auth.stateName(player);
            boolean waiting = state.equals("REGISTER_REQUIRED") || state.equals("LOGIN_REQUIRED");
            if (!waiting) {
                countdownStarts.remove(uuid);
                countdownStates.remove(uuid);
                ui.hideBossBar(player);
                continue;
            }
            if (!state.equals(countdownStates.put(uuid, state))) {
                countdownStarts.put(uuid, now);
            }
            long started = countdownStarts.getOrDefault(uuid, now);
            long remaining = Math.max(0, started + timeoutMillis - now);
            ui.bossBar(player, state.equals("REGISTER_REQUIRED"), remaining, timeoutMillis);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        countdownStarts.remove(uuid);
        countdownStates.remove(uuid);
        ui.hideBossBar(event.getPlayer());
    }

    public void close() {
        countdownStarts.clear();
        countdownStates.clear();
        ui.hideAllBossBars();
    }
}
