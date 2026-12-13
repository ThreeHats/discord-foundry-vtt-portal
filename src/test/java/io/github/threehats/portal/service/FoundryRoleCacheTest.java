package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigChanged;
import io.github.threehats.portal.persistence.LinkMethod;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.FoundryRoleCache.Lookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Proves that the bot reads a Foundry role at most once in 5 minutes, and how a failed read ends. */
class FoundryRoleCacheTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "FoundryUser00001";

    private FoundryRelayClient relay;
    private MutableClock clock;
    private final List<Runnable> queued = new ArrayList<>();
    private FoundryRoleCache cache;
    private GuildConfig guild;
    private UserMapping link;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        clock = new MutableClock(Instant.parse("2026-10-04T12:00:00Z"));
        cache = new FoundryRoleCache(coreOf(relay), clock, Runnable::run);
        guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        link = new UserMapping();
        link.foundryUserId = USER;
        link.foundryRole = 1;
    }

    private void answerRole(int role) throws Exception {
        when(relay.get(any(), eq("/user"), eq(Map.of("id", USER)), any()))
            .thenReturn(MAPPER.readTree("{\"data\":{\"_id\":\"" + USER + "\",\"role\":" + role + "}}"));
    }

    @Test
    void readsTheRoleOnceInFiveMinutes() throws Exception {
        answerRole(4);

        assertEquals(Lookup.of(4), cache.role(guild, link));
        clock.advance(Duration.ofMinutes(4));
        assertEquals(Lookup.of(4), cache.role(guild, link));
        verify(relay, times(1)).get(any(), eq("/user"), any(), any());

        answerRole(2);
        clock.advance(Duration.ofMinutes(2));
        assertEquals(Lookup.of(2), cache.role(guild, link));
        verify(relay, times(2)).get(any(), eq("/user"), any(), any());
    }

    @Test
    void aUserThatTheWorldDoesNotHaveIsGone() {
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("User not found", 404));

        assertEquals(Lookup.GONE, cache.role(guild, link));
    }

    @Test
    void aFailedReadGivesTheLastKnownRole() throws Exception {
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("offline", 502));
        assertEquals(Lookup.of(1), cache.role(guild, link), "the role that the link stored");

        answerRole(3);
        clock.advance(FoundryRoleCache.RETRY_AFTER.plusSeconds(1));
        assertEquals(Lookup.of(3), cache.role(guild, link));
        clock.advance(Duration.ofMinutes(6));
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("offline", 502));
        assertEquals(Lookup.of(3), cache.role(guild, link), "the old copy");
    }

    @Test
    void anOfflineWorldKeepsTheStoredRole() throws Exception {
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("Invalid client ID", 404));

        assertEquals(Lookup.of(1), cache.role(guild, link), "a missing client is not a missing user");
        assertEquals(Lookup.of(1), cache.role(guild, link));
        verify(relay, times(1)).get(any(), eq("/user"), any(), any());

        answerRole(1);
        clock.advance(FoundryRoleCache.RETRY_AFTER.plusSeconds(1));
        assertEquals(Lookup.of(1), cache.role(guild, link), "no gone entry from the failed read");
        verify(relay, times(2)).get(any(), eq("/user"), any(), any());
    }

    @Test
    void aDroppedGuildReadsTheRoleAgain() throws Exception {
        GuildConfig neighbor = new GuildConfig();
        neighbor.guildId = "9001";
        neighbor.clientId = "client-a";
        answerRole(4);
        assertEquals(Lookup.of(4), cache.role(guild, link));
        assertEquals(Lookup.of(4), cache.role(neighbor, link));

        answerRole(1);
        cache.dropGuild("900");

        assertEquals(Lookup.of(1), cache.role(guild, link), "a new read");
        assertEquals(Lookup.of(4), cache.role(neighbor, link), "a different guild keeps its copy");
    }

    @Test
    void aDroppedGuildDoesNotKeepTheAnswerOfAReadThatRan() throws Exception {
        answerRole(4);
        FoundryRoleCache later = new FoundryRoleCache(coreOf(relay), clock, queued::add);
        later.cachedRole(guild, link);

        later.dropGuild("900");
        List.copyOf(queued).forEach(Runnable::run);

        assertEquals(Lookup.of(1), later.cachedRole(guild, link), "the answer of the previous relay is gone");
    }

    @Test
    void aDroppedGuildDoesNotKeepTheFailureOfAReadThatRan() throws Exception {
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("offline", 502));
        FoundryRoleCache later = new FoundryRoleCache(coreOf(relay), clock, queued::add);
        later.cachedRole(guild, link);

        later.dropGuild("900");
        List.copyOf(queued).forEach(Runnable::run);
        queued.clear();
        later.cachedRole(guild, link);

        assertEquals(1, queued.size(), "the failure of the previous relay does not stop the next read");
    }

    @Test
    void aFailedReadStopsTheNextReadForAShortTime() throws Exception {
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("offline", 502));
        FoundryRoleCache later = new FoundryRoleCache(coreOf(relay), clock, queued::add);
        later.cachedRole(guild, link);

        List.copyOf(queued).forEach(Runnable::run);
        queued.clear();
        later.cachedRole(guild, link);

        assertEquals(0, queued.size());
    }

    @Test
    void aReadGivesItsCallersOneWaitTogether() throws Exception {
        answerRole(4);
        FoundryRoleCache later = new FoundryRoleCache(coreOf(relay), clock, queued::add);
        later.cachedRole(guild, link);
        clock.advance(Duration.ofMillis(FoundryRoleCache.WAIT_MS + 100));

        long start = System.nanoTime();
        assertEquals(Lookup.of(1), later.role(guild, link), "the stored role, with no second wait");
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < FoundryRoleCache.WAIT_MS / 2);
        verifyNoInteractions(relay);
    }

    @Test
    void theCachedRoleDoesNotWait() throws Exception {
        answerRole(4);
        FoundryRoleCache later = new FoundryRoleCache(coreOf(relay), clock, queued::add);

        assertEquals(Lookup.of(1), later.cachedRole(guild, link), "the stored role, while the read waits");
        verifyNoInteractions(relay);
        queued.forEach(Runnable::run);
        assertEquals(Lookup.of(4), later.cachedRole(guild, link));
    }

    @Test
    void aGmLinkGetsNoRoleFromASlowRead() throws Exception {
        answerRole(3);
        link.foundryRole = 2;
        link.method = LinkMethod.GM;
        link.linkedBy = "222222222222222222";
        FoundryRoleCache later = new FoundryRoleCache(coreOf(relay), clock, queued::add);

        assertEquals(Lookup.UNKNOWN, later.cachedRole(guild, link), "no stored role while the read waits");
        clock.advance(Duration.ofMillis(FoundryRoleCache.WAIT_MS + 100));
        assertEquals(Lookup.UNKNOWN, later.role(guild, link), "no stored role after the wait");
        queued.forEach(Runnable::run);
        assertEquals(Lookup.of(3), later.role(guild, link));
    }

    @Test
    void aGmLinkGetsNoRoleFromAFailedRead() throws Exception {
        answerRole(2);
        link.foundryRole = 2;
        link.method = LinkMethod.GM;
        link.linkedBy = "222222222222222222";
        assertEquals(Lookup.of(2), cache.role(guild, link));

        clock.advance(Duration.ofMinutes(6));
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("offline", 502));
        assertEquals(Lookup.UNKNOWN, cache.role(guild, link), "no old copy");
        assertEquals(Lookup.UNKNOWN, cache.cachedRole(guild, link));
    }

    @Test
    void aReadThatGivesADifferentRoleStoresIt() throws Exception {
        UserMappingRepository links = mock(UserMappingRepository.class);
        FoundryRoleCache stored = new FoundryRoleCache(coreOf(relay), links, clock, Runnable::run);
        link.foundryRole = 4;
        answerRole(1);

        assertEquals(Lookup.of(1), stored.role(guild, link));

        verify(links).saveFoundryRole("900", "client-a", USER, 1);
    }

    @Test
    void aReadThatGivesTheStoredRoleWritesNothing() throws Exception {
        UserMappingRepository links = mock(UserMappingRepository.class);
        FoundryRoleCache stored = new FoundryRoleCache(coreOf(relay), links, clock, Runnable::run);
        link.foundryRole = 4;
        answerRole(4);
        assertEquals(Lookup.of(4), stored.role(guild, link));

        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("User not found", 404));
        clock.advance(Duration.ofMinutes(6));
        assertEquals(Lookup.GONE, stored.role(guild, link));

        verify(links, never()).saveFoundryRole(any(), any(), any(), anyInt());
    }

    @Test
    void aStoreFaultKeepsTheAnswerOfTheRead() throws Exception {
        UserMappingRepository links = mock(UserMappingRepository.class);
        doThrow(new IllegalStateException("no database")).when(links).saveFoundryRole(any(), any(), any(), anyInt());
        FoundryRoleCache stored = new FoundryRoleCache(coreOf(relay), links, clock, Runnable::run);
        answerRole(3);

        assertEquals(Lookup.of(3), stored.role(guild, link));
    }

    @Test
    void anOldCopyOfAGmRoleCountsForOneHour() throws Exception {
        answerRole(4);
        assertEquals(Lookup.of(4), cache.role(guild, link));
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("offline", 502));

        clock.advance(FoundryRoleCache.STALE_GM.minusSeconds(1));
        assertEquals(Lookup.of(4), cache.role(guild, link), "59 minutes and 59 seconds after the read");
        clock.advance(Duration.ofSeconds(1));
        assertEquals(Lookup.UNKNOWN, cache.role(guild, link), "one hour after the read");
        assertEquals(Lookup.UNKNOWN, cache.cachedRole(guild, link));
    }

    @Test
    void anOldCopyOfAPlayerRoleHasNoTimeLimit() throws Exception {
        answerRole(2);
        assertEquals(Lookup.of(2), cache.role(guild, link));
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("offline", 502));

        clock.advance(Duration.ofDays(2));
        assertEquals(Lookup.of(2), cache.role(guild, link));
    }

    @Test
    void aStoredGmRoleCountsForOneHourAfterTheLink() {
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("offline", 502));
        link.foundryRole = 4;
        link.verifiedAt = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).minusMinutes(59);
        assertEquals(Lookup.of(4), cache.role(guild, link), "the link is 59 minutes old");

        link.verifiedAt = link.verifiedAt.minusMinutes(1);
        assertEquals(Lookup.UNKNOWN, cache.role(guild, link), "the link is one hour old");
        link.verifiedAt = null;
        assertEquals(Lookup.UNKNOWN, cache.role(guild, link), "no time, thus no proof of the age");
    }

    @Test
    void aRoleReadHasAShortLimitOnTheWholeCall() throws Exception {
        answerRole(2);

        assertEquals(Lookup.of(2), cache.role(guild, link));

        verify(relay).get(any(), eq("/user"), any(), eq(Duration.ofSeconds(5)));
    }

    @Test
    void aPairingOfTheGuildForgetsItsRoles() throws Exception {
        answerRole(4);
        assertEquals(Lookup.of(4), cache.role(guild, link));
        answerRole(1);

        cache.onGuildChanged(new GuildConfigChanged("9001", true));
        assertEquals(Lookup.of(4), cache.role(guild, link), "a different guild changed");
        cache.onGuildChanged(new GuildConfigChanged("900", true));
        assertEquals(Lookup.of(1), cache.role(guild, link), "a new read");
    }

    @Test
    void aSettingsChangeWithTheSameRelayKeepsTheRoleOfAGm() throws Exception {
        link.foundryRole = 4;
        link.method = LinkMethod.CODE;
        link.verifiedAt = LocalDateTime.ofInstant(clock.instant().minus(Duration.ofDays(2)), ZoneOffset.UTC);
        answerRole(4);
        assertEquals(Lookup.of(4), cache.role(guild, link));

        cache.onGuildChanged(new GuildConfigChanged("900", false));
        clock.advance(Duration.ofMinutes(6));
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("timeout", 0));

        assertEquals(Lookup.of(4), cache.role(guild, link), "the copy of 6 minutes counts");
    }

    @Test
    void theChangeOfTheGuildSettingsForgetsTheRolesAfterTheTransaction() throws Exception {
        java.lang.reflect.Parameter event = FoundryRoleCache.class
            .getDeclaredMethod("onGuildChanged", io.github.threehats.portal.persistence.GuildConfigChanged.class)
            .getParameters()[0];

        assertEquals(jakarta.enterprise.event.TransactionPhase.AFTER_COMPLETION,
            event.getAnnotation(jakarta.enterprise.event.Observes.class).during(),
            "a drop before the commit lets an answer of the previous relay stay");
    }

    @Test
    void aDroppedUserIsReadAgain() throws Exception {
        UserMapping other = new UserMapping();
        other.foundryUserId = "FoundryUser00002";
        other.foundryRole = 1;
        when(relay.get(any(), eq("/user"), eq(Map.of("id", other.foundryUserId)), any()))
            .thenReturn(MAPPER.readTree("{\"data\":{\"role\":2}}"));
        answerRole(4);
        assertEquals(Lookup.of(4), cache.role(guild, link));
        assertEquals(Lookup.of(2), cache.role(guild, other));

        cache.dropUser(guild, USER);
        cache.role(guild, link);
        cache.role(guild, other);

        verify(relay, times(2)).get(any(), eq("/user"), eq(Map.of("id", USER)), any());
        verify(relay, times(1)).get(any(), eq("/user"), eq(Map.of("id", other.foundryUserId)), any());
    }

    @Test
    void eachWorldHasItsOwnCopy() throws Exception {
        answerRole(4);
        cache.role(guild, link);
        guild.clientId = "client-b";
        cache.role(guild, link);

        verify(relay, times(2)).get(any(), eq("/user"), any(), any());
    }

    private static FoundryCoreClient coreOf(FoundryRelayClient relay) throws Exception {
        FoundryCoreClient core = new FoundryCoreClient();
        Field field = FoundryCoreClient.class.getDeclaredField("client");
        field.setAccessible(true);
        field.set(core, relay);
        return core;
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
