package io.github.threehats.portal.menu.feed;

import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.persistence.GuildConfig;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * A small store that holds a relay answer for a short time.
 *
 * <p>The relay accepts 300 requests each minute for one key. A menu that reads a list on
 * every click can reach that limit with one busy guild. Each list therefore goes into this
 * store, and a second read inside the time limit gets the stored copy.
 *
 * <p>The store holds at most {@link #DEFAULT_MAX_ENTRIES} entries. Above that number it
 * drops the entry that a reader used least recently. Therefore the memory stays bounded
 * when many guilds open many menus.
 *
 * <p>Two threads that miss on the same key both call the loader. That is safe, because
 * every loader here sends a GET request, and a GET changes nothing.
 *
 * @param <V> the type that the store holds
 */
public final class FeedCache<V> {

    /** The number of entries that the store holds before it drops the oldest one. */
    public static final int DEFAULT_MAX_ENTRIES = 512;

    private record Entry<V>(V value, long expiresAt) {}

    private final long ttlMillis;
    private final int maxEntries;
    private final Map<String, Entry<V>> store;

    /**
     * Builds a store.
     *
     * @param ttl        how long one entry stays readable
     * @param maxEntries the size limit, 1 or more
     */
    public FeedCache(Duration ttl, int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("The store holds at least one entry.");
        }
        this.ttlMillis = ttl.toMillis();
        this.maxEntries = maxEntries;
        this.store = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry<V>> eldest) {
                return size() > FeedCache.this.maxEntries;
            }
        };
    }

    /** A store with the default size limit. */
    public FeedCache(Duration ttl) {
        this(ttl, DEFAULT_MAX_ENTRIES);
    }

    /**
     * The key of one list for one reader.
     *
     * <p>The key holds the guild, the world ({@code client_id}), the Foundry user and the GM
     * flag. The relay answers a claimed request with the documents of that user alone, and
     * a GM sees more than a player. Thus a player never gets a list that a GM loaded, and a
     * world switch never gives the list of the old world.
     */
    public static String key(MenuContext ctx, GuildConfig guild, String name) {
        return ctx.guildId() + "|" + guild.clientId + "|" + ctx.foundryUserId()
                + "|" + (ctx.gm() ? "gm" : "player") + "|" + name;
    }

    /**
     * Reads one entry, and calls the loader on a miss.
     *
     * <p>A loader gives null when its request failed. The method does not store a null
     * answer, thus the next read tries the relay again.
     *
     * @param key    the cache key, from {@link #key}
     * @param loader the code that reads the list from the relay
     */
    public V get(String key, Supplier<V> loader) {
        long now = System.currentTimeMillis();
        synchronized (store) {
            Entry<V> entry = store.get(key);
            if (entry != null && entry.expiresAt() > now) {
                return entry.value();
            }
        }
        V loaded = loader.get();
        if (loaded == null) {
            return null;
        }
        synchronized (store) {
            store.put(key, new Entry<>(loaded, System.currentTimeMillis() + ttlMillis));
        }
        return loaded;
    }

    /**
     * Reads one entry, and gives null on a miss.
     *
     * <p>Use this where a read must not wait. Discord gives a slash command autocomplete
     * request 3 seconds, and a relay call can take longer than that.
     */
    public V peek(String key) {
        long now = System.currentTimeMillis();
        synchronized (store) {
            Entry<V> entry = store.get(key);
            return entry != null && entry.expiresAt() > now ? entry.value() : null;
        }
    }

    /** Drops one entry, thus the next read asks the loader again. */
    public void remove(String key) {
        synchronized (store) {
            store.remove(key);
        }
    }

    /** The number of entries that the store holds now. */
    public int size() {
        synchronized (store) {
            return store.size();
        }
    }

    /** Drops every entry. */
    public void clear() {
        synchronized (store) {
            store.clear();
        }
    }
}
