package io.proauth.ui;

import io.proauth.ProAuthPlugin;
import net.kyori.adventure.title.Title;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Locale;

public final class AuthUi {
    private final ProAuthPlugin plugin;
    private final MessageService messages;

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

    private int ticks(String path) {
        return Math.max(0, plugin.getConfig().getInt(path, 10));
    }

    private String configured(String section, String property) {
        String language = plugin.getConfig().getString("language", "en").toLowerCase(Locale.ROOT);
        String fallback = plugin.getConfig().getString("ui." + section + "." + property, "");
        return plugin.getConfig().getString("ui.translations." + language + "." + section + "." + property, fallback);
    }
}
