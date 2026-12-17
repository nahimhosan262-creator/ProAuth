package io.proauth.integration;

import io.proauth.ProAuthPlugin;

import java.lang.reflect.InvocationTargetException;
import java.util.UUID;

public final class FloodgateSupport {
    private final ProAuthPlugin plugin;
    private boolean warned;

    public FloodgateSupport(ProAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isFloodgatePlayer(UUID uuid) {
        var floodgate = plugin.getServer().getPluginManager().getPlugin("floodgate");
        if (floodgate == null || !floodgate.isEnabled()) {
            return false;
        }
        try {
            Class<?> apiClass = Class.forName(
                    "org.geysermc.floodgate.api.FloodgateApi", true, floodgate.getClass().getClassLoader());
            Object api = apiClass.getMethod("getInstance").invoke(null);
            return (boolean) apiClass.getMethod("isFloodgatePlayer", UUID.class).invoke(api, uuid);
        } catch (ReflectiveOperationException | LinkageError exception) {
            if (!warned) {
                Throwable cause = exception instanceof InvocationTargetException invocation
                        && invocation.getCause() != null ? invocation.getCause() : exception;
                plugin.getLogger().warning("Floodgate was detected, but its API could not identify Bedrock players; "
                        + "Bedrock authentication will remain enabled: " + cause.getMessage());
                warned = true;
            }
            return false;
        }
    }
}
