package io.github.threehats.portal.bot;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateWindowsTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-04T12:00:00Z"));

    @Test
    void grantsTheCapacityThenRefuses() {
        RateWindows windows = new RateWindows(5, Duration.ofSeconds(10), clock);

        for (int i = 0; i < 5; i++) assertTrue(windows.tryAcquire("user"), "call " + i);
        assertFalse(windows.tryAcquire("user"));
    }

    @Test
    void aCallComesBackOnlyWhenTheOldestCallLeavesTheWindow() {
        RateWindows windows = new RateWindows(5, Duration.ofSeconds(10), clock);
        for (int i = 0; i < 5; i++) {
            assertTrue(windows.tryAcquire("user"), "call " + i);
            clock.advance(Duration.ofMillis(400));
        }

        // Two seconds after the first call: a token bucket would grant the sixth call here.
        assertFalse(windows.tryAcquire("user"));
        clock.advance(Duration.ofMillis(7999));
        assertFalse(windows.tryAcquire("user"));
        clock.advance(Duration.ofMillis(1));
        assertTrue(windows.tryAcquire("user"));
        assertFalse(windows.tryAcquire("user"));

        clock.advance(Duration.ofMinutes(5));
        for (int i = 0; i < 5; i++) assertTrue(windows.tryAcquire("user"), "call " + i);
        assertFalse(windows.tryAcquire("user"));
    }

    @Test
    void keysHaveTheirOwnWindows() {
        RateWindows windows = new RateWindows(1, Duration.ofSeconds(10), clock);

        assertTrue(windows.tryAcquire("a"));
        assertFalse(windows.tryAcquire("a"));
        assertTrue(windows.tryAcquire("b"));
    }

    @Test
    void zeroCapacityGrantsEveryCall() {
        RateWindows windows = new RateWindows(0, Duration.ofSeconds(10), clock);

        for (int i = 0; i < 100; i++) assertTrue(windows.tryAcquire("user"));
        assertEquals(0, windows.size());
    }

    @Test
    void quietKeysAreRemovedAfterAWindow() {
        RateWindows windows = new RateWindows(5, Duration.ofSeconds(10), clock);
        windows.tryAcquire("a");
        windows.tryAcquire("b");
        assertEquals(2, windows.size());

        clock.advance(Duration.ofSeconds(10));
        windows.tryAcquire("c");

        assertEquals(1, windows.size());
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
