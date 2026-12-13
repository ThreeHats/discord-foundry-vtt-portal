package io.github.threehats.portal.menu;

import jakarta.enterprise.context.ApplicationScoped;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * The token store of the menu.
 *
 * <p>The store has three properties.
 *
 * <p>First, it holds a size bound. The map keeps at most {@link #DEFAULT_MAX_ENTRIES}
 * entries and drops the least recently read entry above that number, so a busy guild does
 * not hold every panel of a whole evening in memory. Inside that bound, one user holds at most {@link #DEFAULT_MAX_PER_OWNER}
 * entries. Thus one user who clicks without a stop drops only the older entries of that user,
 * and not the open panels of all other users. A new state keeps its parent screens, thus
 * Back still has a target after many pages of one list.
 *
 * <p>Second, a miss recovers. The token carries the hub and the step as two plain
 * characters in front of the random part. A reader gets them back with no store at all.
 * Therefore {@link #recover} rebuilds the landing screen of the correct hub after a restart
 * or after an eviction, and only an unreadable token reaches the "panel expired" message.
 *
 * <p>Third, a token belongs to one user in one guild. {@link #put} takes the Discord user id
 * and the guild id, and {@link #recover} refuses a token that another user sends, or that the
 * same user sends in another guild. A panel is ephemeral, and its collected values are
 * private to the user who opened it. The values are ids of one world, thus they mean nothing
 * in the world of another guild.
 *
 * <p>The store is in memory and process local. That is correct for the data, because a menu
 * position has no value after a restart. The recovery path, not persistence, is what keeps
 * a restart from dead ending an open panel.
 */
@ApplicationScoped
public class MenuStateCache {

    /** The marker in front of every token. */
    public static final String PREFIX = "~";

    /** The number of random characters after the hub character and the step character. */
    public static final int RANDOM_LENGTH = 10;

    /** The full token length, the marker included. */
    public static final int TOKEN_LENGTH = PREFIX.length() + 2 + RANDOM_LENGTH;

    /** The size bound. Above this number the store drops the least recently read entry. */
    public static final int DEFAULT_MAX_ENTRIES = 4000;

    /** The bound for one user. Above this number the store drops the least recently read entry of that user. */
    public static final int DEFAULT_MAX_PER_OWNER = 50;

    /** How long an entry stays readable. */
    public static final Duration DEFAULT_TTL = Duration.ofMinutes(30);

    /** How many parent screens one new state keeps alive. A menu is four screens deep. */
    private static final int PARENT_DEPTH = 8;

    private static final long SWEEP_INTERVAL_MILLIS = 60_000L;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private record Entry(MenuState state, String ownerId, String guildId, long expiresAt) {}

    /**
     * The outcome of a token lookup.
     *
     * @param state the state to render, or null when the token gives nothing
     * @param exact true when the store held the state, false when the hub character rebuilt it
     * @param hub   the hub that the token names, or null when the token is unreadable
     */
    public record Recovery(MenuState state, boolean exact, MenuHub hub) {

        /** True when the caller renders a panel. */
        public boolean found() {
            return state != null;
        }

        /** True when the caller shows the "panel expired" message. */
        public boolean expired() {
            return state == null;
        }

        /** True when the panel opens again at the landing screen after a miss. */
        public boolean rebuilt() {
            return state != null && !exact;
        }
    }

    private final int maxEntries;
    private final int maxPerOwner;
    private final long ttlMillis;
    private final LongSupplier clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Entry> store;
    private final Map<String, LinkedHashSet<String>> byOwner = new HashMap<>();
    private long nextSweep;

    /** The store that the application uses. */
    public MenuStateCache() {
        this(DEFAULT_MAX_ENTRIES, DEFAULT_MAX_PER_OWNER, DEFAULT_TTL, System::currentTimeMillis);
    }

    /**
     * A store with its own bound, lifetime and clock, and the default bound for one user.
     * Tests use this constructor.
     */
    public MenuStateCache(int maxEntries, Duration ttl, LongSupplier clock) {
        this(maxEntries, DEFAULT_MAX_PER_OWNER, ttl, clock);
    }

    /**
     * A store with its own bound, lifetime and clock. Tests use this constructor.
     *
     * @param maxEntries  the size bound, 1 or more
     * @param maxPerOwner the bound for one user, 1 or more
     * @param ttl         how long an entry stays readable
     * @param clock       the source of the current time in milliseconds
     */
    public MenuStateCache(int maxEntries, int maxPerOwner, Duration ttl, LongSupplier clock) {
        if (maxEntries < 1 || maxPerOwner < 1) {
            throw new IllegalArgumentException("The store holds at least one entry.");
        }
        this.maxEntries = maxEntries;
        this.maxPerOwner = maxPerOwner;
        this.ttlMillis = ttl.toMillis();
        this.clock = clock;
        this.store = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                if (size() <= MenuStateCache.this.maxEntries) {
                    return false;
                }
                forgetOwner(eldest.getKey(), eldest.getValue());
                return true;
            }
        };
        this.nextSweep = clock.getAsLong() + SWEEP_INTERVAL_MILLIS;
    }

    /**
     * Stores a state and gives back the token for a component id.
     *
     * @param ownerId the Discord user who opened the panel, never null
     * @param guildId the guild of the panel, or null when the caller does not know it
     * @param state   the state to store
     * @return a token of {@link #TOKEN_LENGTH} characters, the {@link #PREFIX} included
     */
    public String put(String ownerId, String guildId, MenuState state) {
        if (state == null) {
            throw new IllegalArgumentException("The store holds no null state.");
        }
        if (ownerId == null) {
            // A state with no owner would be readable by each user who sends its token.
            throw new IllegalArgumentException("The store holds no state without an owner.");
        }
        long now = clock.getAsLong();
        String token = PREFIX + state.hub().code() + state.step().code() + randomPart();
        synchronized (store) {
            sweep(now);
            Entry entry = new Entry(state, ownerId, guildId, now + ttlMillis);
            store.put(token, entry);
            LinkedHashSet<String> owned = byOwner.computeIfAbsent(ownerId, k -> new LinkedHashSet<>());
            keepParents(state, ownerId, owned);
            owned.add(token);
            if (owned.size() > maxPerOwner) {
                Iterator<String> oldest = owned.iterator();
                String dropped = oldest.next();
                oldest.remove();
                store.remove(dropped);
            }
        }
        return token;
    }

    /**
     * Moves the parent screens of a new state to the newest position of their owner.
     *
     * <p>Each page of a long list is one new state with the same parent. Without this move
     * the bound for one user drops the parent first, and Back then finds no screen. The
     * caller holds the lock.
     */
    private void keepParents(MenuState state, String ownerId, LinkedHashSet<String> owned) {
        String parent = state.backToken();
        for (int depth = 0; parent != null && depth < PARENT_DEPTH; depth++) {
            Entry held = store.get(parent);
            if (held == null || !held.ownerId().equals(ownerId) || !owned.remove(parent)) {
                return;
            }
            owned.add(parent);
            parent = held.state().backToken();
        }
    }

    /**
     * Reads a token back, and rebuilds a landing screen when the store lost it.
     *
     * <p>The result is exact after a hit. After a miss the result holds a fresh landing
     * state for the hub that the token names, and {@link Recovery#rebuilt} is true. Only an
     * unreadable token gives an empty result, and the caller then shows the "panel expired"
     * message.
     *
     * @param token   the token from the component id
     * @param ownerId the Discord user who clicked. A token of another user counts as a miss
     * @param guildId the guild of the click, or null when the caller does not know it. A token
     *                of another guild counts as a miss
     */
    public Recovery recover(String token, String ownerId, String guildId) {
        MenuHub hub = hubOf(token).orElse(null);
        Optional<MenuState> hit = resolve(token, ownerId, guildId);
        if (hit.isPresent()) {
            return new Recovery(hit.get(), true, hub);
        }
        if (hub == null) {
            return new Recovery(null, false, null);
        }
        return new Recovery(MenuState.landing(hub), false, hub);
    }

    /** Reads a token back with no rebuild. The result is empty after a miss. */
    public Optional<MenuState> resolve(String token, String ownerId, String guildId) {
        if (token == null || !token.startsWith(PREFIX)) {
            return Optional.empty();
        }
        long now = clock.getAsLong();
        Entry entry;
        synchronized (store) {
            entry = store.get(token);
            if (entry != null && entry.expiresAt() < now) {
                store.remove(token);
                forgetOwner(token, entry);
                entry = null;
            } else if (entry != null && entry.ownerId().equals(ownerId)) {
                LinkedHashSet<String> owned = byOwner.get(entry.ownerId());
                if (owned != null && owned.remove(token)) {
                    owned.add(token);
                }
            }
        }
        if (entry == null) {
            return Optional.empty();
        }
        if (!entry.ownerId().equals(ownerId)) {
            return Optional.empty();
        }
        if (entry.guildId() != null && guildId != null && !entry.guildId().equals(guildId)) {
            return Optional.empty();
        }
        return Optional.of(entry.state());
    }

    /**
     * The hub that a token names, read from the token alone.
     *
     * <p>The method needs no store entry. It therefore still answers after a restart.
     */
    public static Optional<MenuHub> hubOf(String token) {
        if (token == null || token.length() < PREFIX.length() + 2 || !token.startsWith(PREFIX)) {
            return Optional.empty();
        }
        return MenuHub.byCode(token.charAt(PREFIX.length()));
    }

    /**
     * The step that a token names, read from the token alone.
     *
     * <p>The navigator reads it after a miss. A lost landing screen continues with the click,
     * and a lost screen below the landing screen opens again at the top with a notice.
     */
    public static MenuStep stepOf(String token) {
        if (token == null || token.length() < PREFIX.length() + 2) {
            return MenuStep.HUB;
        }
        return MenuStep.byCode(token.charAt(PREFIX.length() + 1));
    }

    /** The number of entries that the store holds. */
    public int size() {
        synchronized (store) {
            return store.size();
        }
    }

    /** The size bound of the store. A test reads this. */
    public int maxEntries() {
        return maxEntries;
    }

    /** Drops every entry. */
    public void clear() {
        synchronized (store) {
            store.clear();
            byOwner.clear();
        }
    }

    /** Drops every entry that outlived its time. A test calls this. {@link #put} sweeps for the application. */
    public int evictExpired() {
        long now = clock.getAsLong();
        synchronized (store) {
            int before = store.size();
            dropExpired(now);
            nextSweep = now + SWEEP_INTERVAL_MILLIS;
            return before - store.size();
        }
    }

    /**
     * Drops expired entries, at most once per minute.
     *
     * <p>A full sweep walks every entry. The size bound already caps the memory, so the
     * sweep only frees memory sooner. Once per minute is enough for that, and it keeps a
     * burst of panel opens off an order n walk each time. The caller holds the lock.
     */
    private void sweep(long now) {
        if (now < nextSweep) {
            return;
        }
        dropExpired(now);
        nextSweep = now + SWEEP_INTERVAL_MILLIS;
    }

    /** Drops every expired entry from the store and from the list of its owner. The caller holds the lock. */
    private void dropExpired(long now) {
        Iterator<Map.Entry<String, Entry>> it = store.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Entry> e = it.next();
            if (e.getValue().expiresAt() < now) {
                it.remove();
                forgetOwner(e.getKey(), e.getValue());
            }
        }
    }

    /** Removes a token from the list of its owner. The caller holds the lock. */
    private void forgetOwner(String token, Entry entry) {
        LinkedHashSet<String> owned = byOwner.get(entry.ownerId());
        if (owned == null) {
            return;
        }
        owned.remove(token);
        if (owned.isEmpty()) {
            byOwner.remove(entry.ownerId());
        }
    }

    private String randomPart() {
        byte[] bytes = new byte[(RANDOM_LENGTH + 1) / 2];
        random.nextBytes(bytes);
        char[] out = new char[RANDOM_LENGTH];
        for (int i = 0; i < RANDOM_LENGTH; i++) {
            int b = bytes[i / 2] & 0xFF;
            out[i] = HEX[(i % 2 == 0 ? b >> 4 : b) & 0x0F];
        }
        return new String(out);
    }
}
