package io.github.threehats.portal.bot;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One sliding window for each key.
 *
 * <p>A key gets at most {@code capacity} granted calls in any span of one window. The window
 * keeps the time of each granted call, thus a burst cannot borrow from the time that passes
 * during the burst. A capacity of 0 or less grants every call.
 */
final class RateWindows {

    private final int capacity;
    private final long windowMillis;
    private final Clock clock;
    private final Map<String, Deque<Long>> windows = new ConcurrentHashMap<>();
    private volatile long lastSweep;

    RateWindows(int capacity, Duration window, Clock clock) {
        this.capacity = capacity;
        this.windowMillis = Math.max(1, window.toMillis());
        this.clock = clock;
        this.lastSweep = clock.millis();
    }

    /** Records one call for the key. Returns false when the key used its capacity in the window. */
    boolean tryAcquire(String key) {
        if (capacity <= 0) return true;
        long now = clock.millis();
        sweep(now);
        boolean[] granted = {false};
        windows.compute(key, (k, calls) -> {
            if (calls == null) calls = new ArrayDeque<>();
            while (!calls.isEmpty() && now - calls.peekFirst() >= windowMillis) calls.pollFirst();
            if (calls.size() < capacity) {
                calls.addLast(now);
                granted[0] = true;
            }
            return calls;
        });
        return granted[0];
    }

    int size() {
        return windows.size();
    }

    /** Once in each window, removes the keys with no call in the last window. */
    private void sweep(long now) {
        if (now - lastSweep < windowMillis) return;
        lastSweep = now;
        for (String key : windows.keySet()) {
            windows.computeIfPresent(key, (k, calls) ->
                calls.isEmpty() || now - calls.peekLast() >= windowMillis ? null : calls);
        }
    }
}
