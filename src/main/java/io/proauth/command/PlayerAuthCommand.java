package io.proauth.command;

import io.proauth.auth.AuthService;
import io.proauth.ui.MessageService;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;

public final class PlayerAuthCommand implements CommandExecutor {
    private final AuthService auth;
    private final MessageService messages;

    public PlayerAuthCommand(AuthService auth, MessageService messages) {
        this.auth = auth;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "register" -> {
                if (args.length != 2) {
                    messages.send(player, "usage-register");
                } else {
                    auth.register(player, args[0], args[1]);
                }
            }
            case "login" -> {
                if (args.length != 1) {
                    messages.send(player, "usage-login");
                } else {
                    auth.login(player, args[0]);
                }
            }
            case "logout" -> auth.logout(player);
            case "changepassword" -> {
                if (args.length != 2) {
                    messages.send(player, "usage-change");
                } else {
                    auth.changePassword(player, args[0], args[1]);
                }
            }
            case "unregister" -> {
                if (args.length != 1) {
                    messages.send(player, "usage-unregister");
                } else {
                    auth.unregister(player, args[0]);
                }
            }
            default -> messages.send(player, "admin-usage");
        }
        return true;
    }
}
