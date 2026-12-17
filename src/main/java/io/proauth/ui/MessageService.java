package io.proauth.ui;

import io.proauth.ProAuthPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;

import java.util.Map;
import java.util.Locale;

public final class MessageService {
    private final ProAuthPlugin plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacyAmpersand();

    public MessageService(ProAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public Component component(String message) {
        if (message.indexOf('&') >= 0) {
            return legacy.deserialize(message);
        }
        return miniMessage.deserialize(message);
    }

    public Component text(String key, Map<String, String> replacements) {
        String language = plugin.getConfig().getString("language", "en").toLowerCase(Locale.ROOT);
        String template = plugin.getMessagesConfig().getString(language + "." + key,
                plugin.getMessagesConfig().getString("en." + key, "<red>Missing message: " + key + "</red>"));
        for (Map.Entry<String, String> replacement : replacements.entrySet()) {
            template = template.replace("{" + replacement.getKey() + "}", replacement.getValue());
        }
        String prefix = plugin.getMessagesConfig().getString(language + ".prefix",
                plugin.getMessagesConfig().getString("en.prefix", ""));
        if (!key.equals("prefix") && !prefix.isBlank()) {
            template = prefix + template;
        }
        return component(template);
    }

    public Component text(String key) {
        return text(key, Map.of());
    }

    public void send(CommandSender sender, String key) {
        sender.sendMessage(text(key));
    }

    public void send(CommandSender sender, String key, Map<String, String> replacements) {
        sender.sendMessage(text(key, replacements));
    }

    public void sendConfigured(CommandSender sender, String template, Map<String, String> replacements) {
        String message = template;
        for (Map.Entry<String, String> replacement : replacements.entrySet()) {
            message = message.replace("{" + replacement.getKey() + "}", replacement.getValue());
        }
        sender.sendMessage(component(message));
    }
}
