package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.GuildConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves when the bot reads a key again to learn of a user binding, and what a failed read does.
 * In most tests the key read runs on the thread of the caller, after the check took its answer.
 * Thus the call that starts a read gives the earlier state, and the next call gives the new one.
 */
class BoundKeysTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-10-04T12:00:00Z");

    /** The two shapes that the relay sends for a binding. */
    private static final String BOUND = "{\"scopes\":[],\"userBinding\":{\"userId\":\"gmUser0000000001\"}}";
    private static final String BOUND_PER_CLIENT =
        "{\"scopes\":[],\"userBinding\":{\"perClient\":{\"world-1\":\"gmUser0000000001\"}}}";
    private static final String UNBOUND = "{\"scopes\":[],\"userBinding\":null}";

    private FoundryCoreClient core;
    private Instant now = T0;
    private BoundKeys keys;
    private GuildConfig guild;

    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    @BeforeEach
    void setUp() {
        core = mock(FoundryCoreClient.class);
        keys = new BoundKeys(core, clock);
        guild = new GuildConfig();
        guild.guildId = "7";
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void after(Duration time) {
        now = T0.plus(time);
    }

    @Test
    void bothShapesOfABindingCount() {
        assertTrue(BoundKeys.hasBinding(json(BOUND)));
        assertTrue(BoundKeys.hasBinding(json(BOUND_PER_CLIENT)));
        assertFalse(BoundKeys.hasBinding(json(UNBOUND)));
        assertFalse(BoundKeys.hasBinding(json("{\"scopes\":[]}")));
    }

    @Test
    void aBindingThatTheRelayOwnerAddsAfterTheLastReadStopsTheGuildFiveMinutesLater() {
        keys.record(guild.guildId, json(UNBOUND));
        when(core.getKeyInfo(any(), any())).thenReturn(json(BOUND));

        after(BoundKeys.RECHECK.minusSeconds(1));
        for (int i = 0; i < 50; i++) assertFalse(keys.refuses(guild));
        verify(core, never()).getKeyInfo(any(), any());

        after(BoundKeys.RECHECK);
        assertFalse(keys.refuses(guild), "the check answers from the last read");
        assertTrue(keys.refuses(guild), "without this read the key acts as the bound user until the next scope read");
        verify(core, times(1)).getKeyInfo(any(), eq(BoundKeys.READ_LIMIT));
    }

    @Test
    void aGuildThatNoReadGaveAnAnswerForIsNotRefusedAndItsFirstCallStartsTheRead() {
        when(core.getKeyInfo(any(), any())).thenReturn(json(BOUND_PER_CLIENT));

        assertFalse(keys.refuses(guild), "a guild with no answer yet must not wait and must not be refused");
        assertTrue(keys.refuses(guild), "the read at start-up can fail, thus the first call must start a key read");
    }

    @Test
    void theCheckAnswersFromTheLastReadAndDoesNotWaitForTheNewRead() {
        Deque<Runnable> waiting = new ArrayDeque<>();
        Executor held = waiting::add;
        keys = new BoundKeys(core, clock, held);
        when(core.getKeyInfo(any(), any())).thenReturn(json(BOUND));
        keys.record(guild.guildId, json(UNBOUND));
        GuildConfig other = new GuildConfig();
        other.guildId = "8";

        after(BoundKeys.RECHECK);
        assertFalse(keys.refuses(guild));
        verify(core, never()).getKeyInfo(any(), any());
        assertEquals(1, waiting.size(), "the read must go to the executor, not to the thread of the caller");

        // The read of the guild still waits when its next time comes: no second read starts.
        after(BoundKeys.RECHECK.plus(BoundKeys.RETRY).plus(BoundKeys.RETRY));
        assertFalse(keys.refuses(guild));
        assertEquals(1, waiting.size(), "one guild has one key read at a time");
        assertFalse(keys.refuses(other));
        assertEquals(2, waiting.size(), "the read of one guild must not stop the read of a different guild");

        waiting.removeFirst().run();
        assertTrue(keys.refuses(guild));
        verify(core, times(1)).getKeyInfo(any(), eq(BoundKeys.READ_LIMIT));

        // The read ended, thus the next read that is due starts.
        waiting.clear();
        after(BoundKeys.RECHECK.plus(BoundKeys.RETRY).plus(BoundKeys.RETRY).plus(BoundKeys.RETRY));
        assertTrue(keys.refuses(guild));
        assertEquals(1, waiting.size());
    }

    @Test
    void aKeyWithNoBindingCostsOneReadInFiveMinutes() {
        when(core.getKeyInfo(any(), any())).thenReturn(json(UNBOUND));

        for (int i = 0; i < 50; i++) assertFalse(keys.refuses(guild));
        after(BoundKeys.RECHECK.minusSeconds(1));
        for (int i = 0; i < 50; i++) assertFalse(keys.refuses(guild));

        verify(core, times(1)).getKeyInfo(any(), any());
    }

    @Test
    void aFailedReadDoesNotRefuseTheGuildAndIsNotMadeForEachCall() {
        when(core.getKeyInfo(any(), any())).thenThrow(new RelayException("Failed to connect to the relay"));

        for (int i = 0; i < 50; i++) assertFalse(keys.refuses(guild), "a relay that is down must not stop a correct guild");
        verify(core, times(1)).getKeyInfo(any(), any());

        after(BoundKeys.RETRY);
        assertFalse(keys.refuses(guild));
        verify(core, times(2)).getKeyInfo(any(), any());
    }

    @Test
    void aFailedReadOfAKeyWithNoBindingIsNotMadeAgainForEachCall() {
        keys.record(guild.guildId, json(UNBOUND));
        when(core.getKeyInfo(any(), any())).thenThrow(new RelayException("Failed to connect to the relay"));

        after(BoundKeys.RECHECK);
        assertFalse(keys.refuses(guild));
        after(BoundKeys.RECHECK.plus(BoundKeys.RETRY).minusSeconds(1));
        assertFalse(keys.refuses(guild));

        verify(core, times(1)).getKeyInfo(any(), any());
    }

    @Test
    void aKeyWithABindingStaysRefusedUntilAReadShowsNoBinding() {
        keys.record(guild.guildId, json(BOUND));
        when(core.getKeyInfo(any(), any())).thenReturn(json(UNBOUND));

        after(BoundKeys.RETRY.minusSeconds(1));
        for (int i = 0; i < 50; i++) assertTrue(keys.refuses(guild));
        verify(core, never()).getKeyInfo(any(), any());

        after(BoundKeys.RETRY);
        assertTrue(keys.refuses(guild), "the check answers from the last read");
        assertFalse(keys.refuses(guild), "the refusal must stop soon after the binding is gone");
    }

    @Test
    void aGuildWithANewKeyIsNotRefusedAndItsNextCallReadsTheNewKey() {
        keys.record(guild.guildId, json(BOUND));
        when(core.getKeyInfo(any(), any())).thenReturn(json(UNBOUND));

        keys.forget(guild.guildId);

        assertFalse(keys.refuses(guild), "the record belongs to the earlier key");
        verify(core, times(1)).getKeyInfo(any(), any());
    }

    @Test
    void aFailedReadKeepsTheRefusalOfAKeyWithABinding() {
        keys.record(guild.guildId, json(BOUND));
        when(core.getKeyInfo(any(), any())).thenThrow(new RelayException("Failed to connect to the relay"));

        after(BoundKeys.RETRY);
        assertTrue(keys.refuses(guild));
        assertTrue(keys.refuses(guild));
        verify(core, times(1)).getKeyInfo(any(), any());
    }
}
