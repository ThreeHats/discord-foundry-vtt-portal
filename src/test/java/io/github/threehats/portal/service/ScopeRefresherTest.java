package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.RelayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that the stored scope list follows {@code GET /key}, and that a refusal reads it once. */
class ScopeRefresherTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-10-04T12:00:00Z");

    private FoundryCoreClient core;
    private GuildConfigRepository guilds;
    private MutableClock clock;
    private ScopeRefresher refresher;
    private GuildConfig guild;

    @BeforeEach
    void setUp() {
        core = mock(FoundryCoreClient.class);
        guilds = mock(GuildConfigRepository.class);
        clock = new MutableClock(T0);
        refresher = new ScopeRefresher(core, guilds, clock);
        guild = new GuildConfig();
        guild.guildId = "7";
        when(guilds.findByGuildId("7")).thenReturn(Optional.of(guild));
        when(core.getKeyInfo(any())).thenReturn(json("{\"kind\":\"scoped\",\"scopes\":[\"entity:read\",\"roll:execute\"]}"));
    }

    @Test
    void aReadFillsAGuildWithNoList() {
        assertTrue(refresher.refreshIfUnknown("7"));

        verify(guilds).saveGrantedScopes("7", "entity:read,roll:execute");
        assertEquals("entity:read,roll:execute", guild.grantedScopes);
    }

    @Test
    void aGuildWithAListIsNotReadByTheFillCheck() {
        guild.grantedScopes = "entity:read";

        assertFalse(refresher.refreshIfUnknown("7"));
        verify(core, never()).getKeyInfo(any());
    }

    @Test
    void aRefusalReadsTheKeyOnceInThePause() {
        guild.grantedScopes = "entity:read";

        assertTrue(refresher.refreshAfterDenial("7"));
        assertFalse(refresher.refreshAfterDenial("7"));
        verify(core, times(1)).getKeyInfo(any());
        verify(guilds).saveGrantedScopes("7", "entity:read,roll:execute");

        clock.now = T0.plus(ScopeRefresher.DENIAL_PAUSE);
        assertTrue(refresher.refreshAfterDenial("7"));
        verify(core, times(2)).getKeyInfo(any());
    }

    @Test
    void anUnchangedListIsNotWrittenAgain() {
        guild.grantedScopes = "entity:read,roll:execute";

        assertTrue(refresher.refresh(guild));
        verify(guilds, never()).saveGrantedScopes(anyString(), any());
    }

    @Test
    void aKeyWithAUserBindingIsRefusedUntilAReadShowsNoBinding() {
        when(core.getKeyInfo(any())).thenReturn(
            json("{\"kind\":\"scoped\",\"scopes\":[\"entity:read\"],\"userBinding\":{\"userId\":\"gmUser0000000001\"}}"));

        assertTrue(refresher.refresh(guild));
        assertTrue(refresher.boundKeys.refuses(guild), "a bound key must stop the actions of the guild");

        when(core.getKeyInfo(any(), any())).thenReturn(
            json("{\"kind\":\"scoped\",\"scopes\":[\"entity:read\"],\"userBinding\":null}"));
        assertTrue(refresher.boundKeys.refuses(guild), "a guild with a binding causes no key read for each call");
        verify(core, never()).getKeyInfo(any(), any());
        clock.now = T0.plusSeconds(10);
        // This call starts the key read and answers from the read before it.
        assertTrue(refresher.boundKeys.refuses(guild));
        assertFalse(refresher.boundKeys.refuses(guild), "the refusal must stop when the binding is gone");
    }

    @Test
    void aKeyWithNoUserBindingIsNotRefused() {
        assertTrue(refresher.refresh(guild));

        assertFalse(refresher.boundKeys.refuses(guild));
    }

    @Test
    void aFailedReadKeepsTheStoredList() {
        guild.grantedScopes = "entity:read";
        when(core.getKeyInfo(any())).thenThrow(new RelayException("Invalid API key", 401));

        assertFalse(refresher.refresh(guild));
        assertEquals("entity:read", guild.grantedScopes);
        verify(guilds, never()).saveGrantedScopes(anyString(), any());
    }

    @Test
    void anAnswerWithNoScopeArrayKeepsTheStoredList() {
        when(core.getKeyInfo(any())).thenReturn(json("{\"error\":\"Not found\"}"));

        assertFalse(refresher.refresh(guild));
        verify(guilds, never()).saveGrantedScopes(anyString(), any());
    }

    @Test
    void refreshAllReadsEveryGuild() {
        GuildConfig other = new GuildConfig();
        other.guildId = "8";
        when(guilds.listAll()).thenReturn(List.of(guild, other));

        assertEquals(2, refresher.refreshAll());
        verify(guilds).saveGrantedScopes("7", "entity:read,roll:execute");
        verify(guilds).saveGrantedScopes("8", "entity:read,roll:execute");
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
