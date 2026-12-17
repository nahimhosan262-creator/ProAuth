package io.proauth.command;

import io.proauth.ProAuthPlugin;
import io.proauth.auth.AuthService;
import io.proauth.db.PlayerData;
import io.proauth.location.LocationService;
import io.proauth.ui.MessageService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class AuthCommand implements CommandExecutor, TabCompleter {
    private final ProAuthPlugin plugin;
    private final AuthService auth;
    private final LocationService locations;
    private final MessageService messages;

    public AuthCommand(ProAuthPlugin plugin, AuthService auth, LocationService locations, MessageService messages) {
        this.plugin = plugin;
        this.auth = auth;
        this.locations = locations;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            messages.send(sender, "admin-usage");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload" -> reload(sender);
            case "authspawn", "setregister" -> setLocation(sender, "register", "proauth.setlocation");
            case "spawnset", "setspawn" -> setLocation(sender, "spawn", "proauth.setlocation");
            case "location" -> showLocations(sender);
            case "status" -> status(sender);
            case "info" -> info(sender, args);
            case "unregister" -> unregister(sender, args);
            case "changepassword" -> changePassword(sender, args);
            default -> messages.send(sender, "admin-usage");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>();
            suggestIfAllowed(suggestions, sender, args[0], "reload", "proauth.reload");
            suggestIfAllowed(suggestions, sender, args[0], "authspawn", "proauth.setlocation");
            suggestIfAllowed(suggestions, sender, args[0], "spawnset", "proauth.setlocation");
            suggestIfAllowed(suggestions, sender, args[0], "setregister", "proauth.setlocation");
            suggestIfAllowed(suggestions, sender, args[0], "setspawn", "proauth.setlocation");
            suggestIfAllowed(suggestions, sender, args[0], "location", "proauth.setlocation");
            suggestIfAllowed(suggestions, sender, args[0], "status", "proauth.admin");
            suggestIfAllowed(suggestions, sender, args[0], "info", "proauth.info");
            suggestIfAllowed(suggestions, sender, args[0], "unregister", "proauth.unregister");
            suggestIfAllowed(suggestions, sender, args[0], "changepassword", "proauth.admin");
            return suggestions;
        }

        if (args.length == 2 && requiresPlayerTarget(sender, args[0])) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
        }
        return List.of();
    }

    private void suggestIfAllowed(List<String> suggestions, CommandSender sender, String input,
                                 String candidate, String permission) {
        if (sender.hasPermission(permission)
                && candidate.startsWith(input.toLowerCase(Locale.ROOT))) {
            suggestions.add(candidate);
        }
    }

    private boolean requiresPlayerTarget(CommandSender sender, String subcommand) {
        return switch (subcommand.toLowerCase(Locale.ROOT)) {
            case "info" -> sender.hasPermission("proauth.info");
            case "unregister" -> sender.hasPermission("proauth.unregister");
            case "changepassword" -> sender.hasPermission("proauth.admin");
            default -> false;
        };
    }

    private void reload(CommandSender sender) {
        if (!require(sender, "proauth.reload")) return;
        plugin.reloadAll();
        messages.send(sender, "reload-success");
    }

    private void setLocation(CommandSender sender, String type, String permission) {
        if (!require(sender, permission)) return;
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return;
        }
        try {
            locations.set(type, player.getLocation());
            messages.send(sender, "location-set", Map.of("location", type));
        } catch (IOException exception) {
            plugin.getLogger().severe("Could not save " + type + " location: " + exception.getMessage());
            messages.send(sender, "db-error");
        }
    }

    private void showLocations(CommandSender sender) {
        if (!require(sender, "proauth.setlocation")) return;
        messages.send(sender, "locations-header");
        for (String key : new String[]{"register", "spawn"}) {
            Optional<Location> location = locations.get(key);
            messages.send(sender, "location-line", Map.of("location", key,
                    "value", location.map(value -> value.getWorld().getName() + " "
                            + String.format(Locale.ROOT, "%.2f, %.2f, %.2f", value.getX(), value.getY(), value.getZ()))
                            .orElse("not set")));
        }
    }

    private void status(CommandSender sender) {
        if (!require(sender, "proauth.admin")) return;
        auth.accountCount().whenComplete((count, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (failure != null) {
                plugin.getLogger().warning("Could not read auth status: " + failure.getMessage());
                messages.send(sender, "db-error");
                return;
            }
            long authenticated = Bukkit.getOnlinePlayers().stream().filter(auth::isAuthenticated).count();
            messages.send(sender, "status", Map.of(
                    "database", plugin.getDatabaseConfig().getString("type", "SQLITE"),
                    "online", Integer.toString(Bukkit.getOnlinePlayers().size()),
                    "authenticated", Long.toString(authenticated)
            ));
        }));
    }

    private void info(CommandSender sender, String[] args) {
        if (!require(sender, "proauth.info")) return;
        if (args.length != 2) {
            messages.send(sender, "admin-usage");
            return;
        }
        auth.findByName(args[1]).whenComplete((data, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (failure != null) {
                messages.send(sender, "db-error");
            } else if (data.isEmpty()) {
                messages.send(sender, "player-not-found");
            } else {
                PlayerData record = data.get();
                messages.send(sender, "admin-info", Map.of(
                        "name", record.playerName(),
                        "uuid", record.uuid().toString(),
                        "registered", Instant.ofEpochMilli(record.registeredAt()).toString(),
                        "last-login", Instant.ofEpochMilli(record.lastLoginAt()).toString()
                ));
            }
        }));
    }

    private void unregister(CommandSender sender, String[] args) {
        if (!require(sender, "proauth.unregister")) return;
        if (args.length != 2) {
            messages.send(sender, "admin-usage");
            return;
        }
        auth.findByName(args[1]).thenCompose(found -> found
                .map(record -> auth.adminUnregister(record.uuid()).thenApply(deleted -> Map.entry(record, deleted)))
                .orElseGet(() -> java.util.concurrent.CompletableFuture.completedFuture(null)))
                .whenComplete((result, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (failure != null) {
                        messages.send(sender, "db-error");
                    } else if (result == null || !result.getValue()) {
                        messages.send(sender, "player-not-found");
                    } else {
                        Player online = Bukkit.getPlayer(result.getKey().uuid());
                        if (online != null) {
                            auth.adminUnregistered(online);
                        }
                        messages.send(sender, "admin-unregistered", Map.of("name", result.getKey().playerName()));
                    }
                }));
    }

    private void changePassword(CommandSender sender, String[] args) {
        if (!require(sender, "proauth.admin")) return;
        if (args.length != 3) {
            messages.send(sender, "admin-usage");
            return;
        }
        auth.findByName(args[1]).whenComplete((found, lookupFailure) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (lookupFailure != null) {
                        messages.send(sender, "db-error");
                    } else if (found.isEmpty()) {
                        messages.send(sender, "player-not-found");
                    } else {
                        PlayerData record = found.get();
                        auth.adminChangePassword(record.uuid(), record.playerName(), args[2])
                                .whenComplete((ignored, failure) ->
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (failure != null) {
                                        if (failure instanceof IllegalArgumentException
                                                || failure.getCause() instanceof IllegalArgumentException) {
                                            messages.send(sender, "password-length");
                                        } else {
                                            messages.send(sender, "db-error");
                                        }
                                    } else {
                                        messages.send(sender, "admin-password-changed",
                                                Map.of("name", record.playerName()));
                                    }
                                }));
                    }
                }));
    }

    private boolean require(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }
        messages.send(sender, "no-permission");
        return false;
    }
}
