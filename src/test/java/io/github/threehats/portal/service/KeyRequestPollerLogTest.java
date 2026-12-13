package io.github.threehats.portal.service;

import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.vertx.core.Vertx;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The log never shows the pairing code, and it names a delete of links only when links went. */
class KeyRequestPollerLogTest {

    private static final String CODE = "PAIR-7Q4X-91ZD";

    private static void inject(KeyRequestPoller poller, String name, Object value) throws Exception {
        Field field = KeyRequestPoller.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(poller, value);
    }

    /** The log lines of the poller during {@code action}. */
    private static List<String> linesOf(Runnable action) {
        List<LogRecord> records = new ArrayList<>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        capture.setLevel(Level.ALL);
        Logger logger = Logger.getLogger(KeyRequestPoller.class.getName());
        Level previous = logger.getLevel();
        logger.setLevel(Level.ALL);
        logger.addHandler(capture);
        try {
            action.run();
        } finally {
            logger.removeHandler(capture);
            logger.setLevel(previous);
        }
        return records.stream().map(new java.util.logging.SimpleFormatter()::formatMessage).toList();
    }

    @Test
    void startLineHasNoPairingCode() throws Exception {
        KeyRequestPoller poller = new KeyRequestPoller();
        inject(poller, "vertx", mock(Vertx.class));

        List<String> lines = linesOf(() -> poller.startPolling("900", "https://relay.example", CODE, "111",
            mock(BotHook.class), Instant.parse("2026-10-04T12:00:00Z"), null));

        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("900"), lines.get(0));
        assertFalse(lines.get(0).contains(CODE), lines.get(0));
    }

    @Test
    void theLogNamesADeleteOfLinksOnlyWhenTheGuildHadLinks() throws Exception {
        KeyRequestPoller poller = new KeyRequestPoller();
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        UserMappingRepository links = mock(UserMappingRepository.class);
        GuildConfig stored = new GuildConfig();
        stored.guildId = "900";
        when(guilds.findById("900", LockModeType.PESSIMISTIC_WRITE)).thenReturn(stored);
        inject(poller, "guildConfigRepo", guilds);
        inject(poller, "userMappingRepo", links);
        inject(poller, "keyCipher", mock(KeyCipher.class));

        when(links.deleteGuild("900")).thenReturn(0L);
        List<String> withNoLinks = linesOf(() ->
            poller.storeApprovedKey("900", "https://relay.example", "KEY", "fvtt_aaaa", null));
        when(links.deleteGuild("900")).thenReturn(2L);
        List<String> withLinks = linesOf(() ->
            poller.storeApprovedKey("900", "https://relay.example", "KEY", "fvtt_aaaa", null));

        assertEquals(List.of(), withNoLinks);
        assertEquals(List.of("Guild 900 paired again, deleted 2 links"), withLinks);
    }
}
