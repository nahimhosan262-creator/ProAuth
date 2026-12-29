package io.proauth.ui;

import io.proauth.ProAuthPlugin;
import io.proauth.auth.AuthTimeoutSnapshot;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class AuthUi {
    private final ProAuthPlugin plugin;
    private final MessageService messages;
    private final Map<UUID, BossBar> bossBars = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> labelBossBars = new ConcurrentHashMap<>();
    private final Set<String> warnedBossBarValues = ConcurrentHashMap.newKeySet();

    public AuthUi(ProAuthPlugin plugin, MessageService messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    public void show(Player player, boolean registration) {
        String section = registration ? "register" : "login";
        String path = "ui." + section + ".";
        player.showTitle(Title.title(
                messages.component(configured(section, "title")),
                messages.component(configured(section, "subtitle")),
                Title.Times.times(
                        Duration.ofMillis(ticks(path + "fade-in-ticks") * 50L),
                        Duration.ofMillis(ticks(path + "stay-ticks") * 50L),
                        Duration.ofMillis(ticks(path + "fade-out-ticks") * 50L)
                )
        ));
        actionBar(player, registration);
        String soundName = plugin.getConfig().getString(path + "sound", "");
        if (!soundName.isBlank()) {
            try {
                player.playSound(player.getLocation(), Sound.valueOf(soundName), 1.0f, 1.0f);
            } catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("Unknown sound '" + soundName + "' at " + path + "sound.");
            }
        }
    }

    public void actionBar(Player player, boolean registration) {
        String section = registration ? "register" : "login";
        player.sendActionBar(messages.component(configured(section, "actionbar")));
    }

    public void bossBar(Player player, boolean registration, long remainingMillis, long totalMillis) {
        if (!plugin.getConfig().getBoolean("ui.bossbar.enabled", true)) {
            hideBossBar(player);
            return;
        }
        String section = registration ? "register" : "login";
        String template = configured(section, "bossbar");
        if (template.isBlank()) {
            template = registration
                    ? "<yellow>Use /register password confirmPassword — {seconds}s</yellow>"
                    : "<yellow>Use /login password — {seconds}s</yellow>";
        }
        AuthTimeoutSnapshot snapshot = new AuthTimeoutSnapshot(remainingMillis, totalMillis);
        String seconds = Long.toString(snapshot.remainingSeconds());
        updateBar(bossBars, player, template.replace("{seconds}", seconds), snapshot.progress(),
                "ui.bossbar.color", BossBar.Color.YELLOW,
                "ui.bossbar.style", BossBar.Overlay.PROGRESS);

        if (!plugin.getConfig().getBoolean("ui.bossbar.label.enabled", true)) {
            hideBar(labelBossBars, player);
            return;
        }
        String label = configuredBossBarLabel();
        if (label.isBlank()) {
            hideBar(labelBossBars, player);
            return;
        }
        double rawProgress = plugin.getConfig().getDouble("ui.bossbar.label.progress", 0.0);
        float labelProgress = Double.isFinite(rawProgress)
                ? (float) Math.max(0.0, Math.min(1.0, rawProgress)) : 0.0f;
        updateBar(labelBossBars, player, label.replace("{seconds}", seconds), labelProgress,
                "ui.bossbar.label.color", BossBar.Color.WHITE,
                "ui.bossbar.label.style", BossBar.Overlay.PROGRESS);
    }

    private void updateBar(Map<UUID, BossBar> store, Player player, String text, float progress,
                           String colorPath, BossBar.Color fallbackColor,
                           String stylePath, BossBar.Overlay fallbackStyle) {
        BossBar.Color color = bossBarEnum(BossBar.Color.class, colorPath, fallbackColor);
        BossBar.Overlay style = bossBarEnum(BossBar.Overlay.class, stylePath, fallbackStyle);
        BossBar bar = store.get(player.getUniqueId());
        if (bar == null) {
            bar = BossBar.bossBar(messages.component(text), progress, color, style);
            store.put(player.getUniqueId(), bar);
            player.showBossBar(bar);
        } else {
            bar.name(messages.component(text));
            bar.progress(progress);
            bar.color(color);
            bar.overlay(style);
        }
    }

    public void hideBossBar(Player player) {
        hideBar(bossBars, player);
        hideBar(labelBossBars, player);
    }

    private void hideBar(Map<UUID, BossBar> store, Player player) {
        BossBar bar = store.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
    }

    public void hideAllBossBars() {
        hideAllBars(bossBars);
        hideAllBars(labelBossBars);
    }

    private void hideAllBars(Map<UUID, BossBar> store) {
        store.forEach((uuid, bar) -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                player.hideBossBar(bar);
            }
        });
        store.clear();
    }

    private String configuredBossBarLabel() {
        String language = plugin.getConfig().getString("language", "en").toLowerCase(Locale.ROOT);
        String fallback = plugin.getConfig().getString("ui.bossbar.label.text", "<aqua><bold>Auth Timer</bold></aqua>");
        return plugin.getConfig().getString("ui.translations." + language + ".bossbar.label", fallback);
    }

    private <E extends Enum<E>> E bossBarEnum(Class<E> type, String path, E fallback) {
        String name = plugin.getConfig().getString(path, fallback.name());
        try {
            return Enum.valueOf(type, name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            if (warnedBossBarValues.add(path + ":" + name)) {
                plugin.getLogger().warning("Unknown boss bar value '" + name + "' at " + path
                        + "; using " + fallback.name() + ".");
            }
            return fallback;
        }
    }

    public void showWelcome(Player player, String title, String subtitle) {
        String path = "welcome.";
        player.showTitle(Title.title(
                messages.component(title),
                messages.component(subtitle),
                Title.Times.times(
                        Duration.ofMillis(ticks(path + "fade-in-ticks") * 50L),
                        Duration.ofMillis(ticks(path + "stay-ticks") * 50L),
                        Duration.ofMillis(ticks(path + "fade-out-ticks") * 50L)
                )
        ));
    }

    public String welcomeText(String path, String fallback, Map<String, String> replacements) {
        String template = plugin.getConfig().getString(path, fallback);
        for (Map.Entry<String, String> replacement : replacements.entrySet()) {
            template = template.replace("{" + replacement.getKey() + "}", replacement.getValue());
        }
        return template;
    }

    private int ticks(String path) {
        return Math.max(0, plugin.getConfig().getInt(path, 10));
    }

    private String configured(String section, String property) {
        String language = plugin.getConfig().getString("language", "en").toLowerCase(Locale.ROOT);
        String fallback = plugin.getConfig().getString("ui." + section + "." + property, "");
        return plugin.getConfig().getString("ui.translations." + language + "." + section + "." + property, fallback);
    }
}
