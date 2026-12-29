package io.proauth.auth;

public record AuthTimeoutSnapshot(long remainingMillis, long totalMillis) {
    public long remainingSeconds() {
        return Math.max(0L, (remainingMillis + 999L) / 1_000L);
    }

    public float progress() {
        return totalMillis <= 0L ? 0.0f
                : (float) Math.max(0.0, Math.min(1.0, (double) remainingMillis / totalMillis));
    }
}
