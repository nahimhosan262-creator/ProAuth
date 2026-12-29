package io.proauth.ui;

import io.proauth.auth.AuthService;
import io.proauth.auth.AuthTimeoutSnapshot;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Optional;

public final class AuthBossBar implements Listener {
    private final AuthService auth;
    private final AuthUi ui;

    public AuthBossBar(AuthService auth, AuthUi ui) {
        this.auth = auth;
        this.ui = ui;
    }

    public void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            String state = auth.stateName(player);
            boolean waiting = state.equals("REGISTER_REQUIRED") || state.equals("LOGIN_REQUIRED");
            if (!waiting) {
                ui.hideBossBar(player);
                continue;
            }
            Optional<AuthTimeoutSnapshot> snapshot = auth.timeoutSnapshot(player.getUniqueId());
            if (snapshot.isEmpty()) {
                ui.hideBossBar(player);
                continue;
            }
            AuthTimeoutSnapshot current = snapshot.get();
            ui.bossBar(player, state.equals("REGISTER_REQUIRED"),
                    current.remainingMillis(), current.totalMillis());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        ui.hideBossBar(event.getPlayer());
    }

    public void close() {
        ui.hideAllBossBars();
    }
}
