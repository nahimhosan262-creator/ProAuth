package io.proauth.integration;

import io.proauth.ProAuthPlugin;
import io.proauth.auth.AuthService;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

public final class ProAuthExpansion extends PlaceholderExpansion {
    private final ProAuthPlugin plugin;
    private final AuthService auth;

    public ProAuthExpansion(ProAuthPlugin plugin, AuthService auth) {
        this.plugin = plugin;
        this.auth = auth;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "proauth";
    }

    @Override
    public @NotNull String getAuthor() {
        return String.join(", ", plugin.getDescription().getAuthors());
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        if (player == null) return "";
        return switch (params.toLowerCase(Locale.ROOT)) {
            case "authenticated" -> player.isOnline() && auth.isAuthenticated(player.getPlayer()) ? "true" : "false";
            case "status" -> player.isOnline() ? auth.stateName(player.getPlayer()).toLowerCase() : "offline";
            default -> null;
        };
    }
}
