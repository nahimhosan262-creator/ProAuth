package io.proauth.auth;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class AuthTimeoutTracker {
    record Entry(long startedAtMillis, long totalMillis) {
        long deadlineMillis() {
            return startedAtMillis + totalMillis;
        }

        long remainingMillis(long nowMillis) {
            return Math.max(0L, deadlineMillis() - nowMillis);
        }
    }

    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();

    void start(UUID uuid, long nowMillis, long durationMillis) {
        entries.put(uuid, new Entry(nowMillis, Math.max(1_000L, durationMillis)));
    }

    void updateDuration(long durationMillis) {
        long sanitized = Math.max(1_000L, durationMillis);
        entries.replaceAll((uuid, entry) -> new Entry(entry.startedAtMillis(), sanitized));
    }

    Optional<AuthTimeoutSnapshot> snapshot(UUID uuid, long nowMillis) {
        Entry entry = entries.get(uuid);
        if (entry == null) {
            return Optional.empty();
        }
        return Optional.of(new AuthTimeoutSnapshot(entry.remainingMillis(nowMillis), entry.totalMillis()));
    }

    boolean isExpired(UUID uuid, long nowMillis) {
        Entry entry = entries.get(uuid);
        return entry != null && entry.deadlineMillis() <= nowMillis;
    }

    Set<Map.Entry<UUID, Entry>> entries() {
        return entries.entrySet();
    }

    void remove(UUID uuid) {
        entries.remove(uuid);
    }

    void clear() {
        entries.clear();
    }
}
