package io.github.threehats.portal.bot;

import io.github.threehats.portal.persistence.GuildConfigChanged;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatChannelCacheTest {

    private final Map<String, String> rows = new HashMap<>();
    private final AtomicInteger reads = new AtomicInteger();
    private final ChatChannelCache cache = new ChatChannelCache(guildId -> {
        reads.incrementAndGet();
        return Optional.ofNullable(rows.get(guildId));
    });

    @Test
    void readsTheDatabaseOnceForEachGuild() {
        rows.put("guild-a", "chan-1");

        for (int i = 0; i < 10; i++) {
            assertTrue(cache.isChatChannel("guild-a", "chan-1"));
            assertFalse(cache.isChatChannel("guild-a", "chan-2"));
        }

        assertEquals(1, reads.get());
    }

    @Test
    void aGuildWithNoChatChannelIsAlsoKept() {
        assertFalse(cache.isChatChannel("guild-a", "chan-1"));
        assertFalse(cache.isChatChannel("guild-a", "chan-1"));

        assertEquals(1, reads.get());
    }

    @Test
    void aConfigChangeClearsTheCachedChannel() {
        rows.put("guild-a", "chan-1");
        rows.put("guild-b", "chan-9");
        assertTrue(cache.isChatChannel("guild-a", "chan-1"));
        assertTrue(cache.isChatChannel("guild-b", "chan-9"));

        rows.put("guild-a", "chan-2");
        cache.onConfigChanged(new GuildConfigChanged("guild-a", false));

        assertTrue(cache.isChatChannel("guild-a", "chan-2"));
        assertFalse(cache.isChatChannel("guild-a", "chan-1"));
        assertTrue(cache.isChatChannel("guild-b", "chan-9"));
        assertEquals(3, reads.get());
    }
}
