package io.proauth.auth;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthTimeoutTrackerTest {
    @Test
    void countdownDrainsFromFullToEmptyAndExpiresAtDeadline() {
        AuthTimeoutTracker tracker = new AuthTimeoutTracker();
        UUID uuid = UUID.randomUUID();
        tracker.start(uuid, 1_000L, 60_000L);

        AuthTimeoutSnapshot initial = tracker.snapshot(uuid, 1_000L).orElseThrow();
        assertEquals(60L, initial.remainingSeconds());
        assertEquals(1.0f, initial.progress(), 0.0001f);

        AuthTimeoutSnapshot halfway = tracker.snapshot(uuid, 31_000L).orElseThrow();
        assertEquals(30L, halfway.remainingSeconds());
        assertEquals(0.5f, halfway.progress(), 0.0001f);

        AuthTimeoutSnapshot rounding = tracker.snapshot(uuid, 60_001L).orElseThrow();
        assertEquals(1L, rounding.remainingSeconds());
        assertFalse(tracker.isExpired(uuid, 60_999L));

        AuthTimeoutSnapshot expired = tracker.snapshot(uuid, 61_000L).orElseThrow();
        assertEquals(0L, expired.remainingSeconds());
        assertEquals(0.0f, expired.progress(), 0.0001f);
        assertTrue(tracker.isExpired(uuid, 61_000L));
    }

    @Test
    void changingTimeoutDurationUpdatesActiveDeadlineAndProgress() {
        AuthTimeoutTracker tracker = new AuthTimeoutTracker();
        UUID uuid = UUID.randomUUID();
        tracker.start(uuid, 10_000L, 60_000L);

        tracker.updateDuration(120_000L);
        AuthTimeoutSnapshot extended = tracker.snapshot(uuid, 20_000L).orElseThrow();
        assertEquals(110L, extended.remainingSeconds());
        assertEquals(120_000L, extended.totalMillis());
        assertEquals(110_000f / 120_000f, extended.progress(), 0.0001f);
        assertFalse(tracker.isExpired(uuid, 70_000L));

        tracker.updateDuration(30_000L);
        AuthTimeoutSnapshot shortened = tracker.snapshot(uuid, 20_000L).orElseThrow();
        assertEquals(20L, shortened.remainingSeconds());
        assertEquals(30_000L, shortened.totalMillis());
        assertEquals(20_000f / 30_000f, shortened.progress(), 0.0001f);
        assertTrue(tracker.isExpired(uuid, 40_000L));
    }

    @Test
    void restartAndRemoveKeepTrackerClean() {
        AuthTimeoutTracker tracker = new AuthTimeoutTracker();
        UUID uuid = UUID.randomUUID();
        tracker.start(uuid, 1_000L, 60_000L);
        tracker.start(uuid, 20_000L, 45_000L);

        AuthTimeoutSnapshot restarted = tracker.snapshot(uuid, 20_000L).orElseThrow();
        assertEquals(45L, restarted.remainingSeconds());
        assertEquals(1.0f, restarted.progress(), 0.0001f);

        tracker.remove(uuid);
        assertTrue(tracker.snapshot(uuid, 20_000L).isEmpty());
        assertFalse(tracker.isExpired(uuid, 100_000L));
    }

    @Test
    void clampsDurationToAtLeastOneSecond() {
        AuthTimeoutTracker tracker = new AuthTimeoutTracker();
        UUID uuid = UUID.randomUUID();
        tracker.start(uuid, 0L, 0L);

        AuthTimeoutSnapshot snapshot = tracker.snapshot(uuid, 0L).orElseThrow();
        assertEquals(1_000L, snapshot.totalMillis());
        assertEquals(1L, snapshot.remainingSeconds());
        assertEquals(1.0f, snapshot.progress(), 0.0001f);
    }
}
