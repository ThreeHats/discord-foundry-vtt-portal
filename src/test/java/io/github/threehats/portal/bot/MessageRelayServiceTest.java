package io.github.threehats.portal.bot;

import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessageRelayServiceTest {

    private static final String GUILD = "guild-a";
    private static final String CHANNEL = "chan-1";

    private final MessageRelayService service = new MessageRelayService();
    private final GuildConfig guild = new GuildConfig();

    @BeforeEach
    void setUp() {
        guild.guildId = GUILD;
        guild.clientId = "client-1";
        guild.chatChannelId = CHANNEL;

        service.guildConfigRepo = mock(GuildConfigRepository.class);
        when(service.guildConfigRepo.findShared(GUILD)).thenReturn(Optional.of(guild));
        service.guildCtx = mock(GuildContextService.class);
        when(service.guildCtx.callerLink(any(), anyString(), anyBoolean())).thenReturn(Optional.empty());
        when(service.guildCtx.callerLink(eq(guild), eq("linked"), anyBoolean()))
            .thenReturn(Optional.of(CallerLink.code("foundry-user", 1)));
        service.userMappingRepo = mock(UserMappingRepository.class);
        when(service.userMappingRepo.findActiveActorUuid(anyString(), anyString(), anyString()))
            .thenReturn(Optional.empty());
        service.coreClient = mock(FoundryCoreClient.class);
        service.sseManager = mock(SseSubscriptionManager.class);
        service.activeActors = mock(io.github.threehats.portal.service.ActiveActorService.class);
        service.chatChannels = new ChatChannelCache(guildId -> Optional.of(CHANNEL));
        service.config = mock(BotConfig.class);
        when(service.config.chatRelayUserLimit()).thenReturn(5);
        when(service.config.chatRelayGuildLimit()).thenReturn(20);
        when(service.config.chatRelayWindowSeconds()).thenReturn(3600);
        service.start();
    }

    @AfterEach
    void tearDown() {
        service.stop();
    }

    @Test
    void unlinkedSendersDoNotUseUpTheGuildLimit() {
        for (int user = 0; user < 4; user++) {
            for (int i = 0; i < 5; i++) {
                assertEquals(MessageRelayService.Outcome.IGNORED,
                    service.submit(GUILD, CHANNEL, "unlinked-" + user, "hello"));
            }
        }

        assertEquals(MessageRelayService.Outcome.QUEUED,
            service.submit(GUILD, CHANNEL, "linked", "hello"));
        verify(service.coreClient, timeout(5000)).sendChatMessage(
            eq(guild), eq("hello"), isNull(), isNull(), eq("foundry-user"), isNull());
    }

    @Test
    void anUnlinkedSenderGetsNoRefusalUnderTheUserLimit() {
        for (int i = 0; i < 5; i++) {
            assertEquals(MessageRelayService.Outcome.IGNORED,
                service.submit(GUILD, CHANNEL, "unlinked", "hello"));
        }
    }

    @Test
    void anUnlinkedSenderOverTheUserLimitIsIgnoredWithOneMoreLinkRead() {
        for (int i = 0; i < 5; i++) {
            service.submit(GUILD, CHANNEL, "unlinked", "hello");
        }
        for (int i = 0; i < 3; i++) {
            assertEquals(MessageRelayService.Outcome.IGNORED,
                service.submit(GUILD, CHANNEL, "unlinked", "hello"));
        }

        verify(service.guildCtx, times(6)).callerLink(guild, "unlinked", false);
    }

    @Test
    void aLinkedSenderOverTheUserLimitIsRefused() {
        for (int i = 0; i < 5; i++) {
            assertEquals(MessageRelayService.Outcome.QUEUED,
                service.submit(GUILD, CHANNEL, "linked", "hello"));
        }

        assertEquals(MessageRelayService.Outcome.REFUSED,
            service.submit(GUILD, CHANNEL, "linked", "hello"));
    }

    @Test
    void theUserLimitCoversAllCategoriesButLinkChecksStaySeparate() {
        String other = GUILD + "/101";
        when(service.guildConfigRepo.findShared(other)).thenReturn(Optional.of(new GuildConfig()));
        for (int i = 0; i < 5; i++) service.submit(GUILD, CHANNEL, "linked", "hello");
        assertEquals(MessageRelayService.Outcome.REFUSED, service.submit(GUILD, CHANNEL, "linked", "hello"));
        assertEquals(MessageRelayService.Outcome.IGNORED, service.submit(other, CHANNEL, "linked", "hello"));
    }

    @Test
    void theMessageTextCarriesTheAttachmentUrls() {
        String url = "https://cdn.discordapp.com/attachments/1/2/map.png";

        assertEquals(url, MessageRelayService.messageText("", List.of(url)));
        assertEquals("look\n" + url, MessageRelayService.messageText("look", List.of(url)));
        assertEquals("", MessageRelayService.messageText(" ", List.of()));
    }

    @Test
    void linkedSendersStillMeetTheGuildLimit() {
        when(service.guildCtx.callerLink(eq(guild), anyString(), anyBoolean()))
            .thenReturn(Optional.of(CallerLink.code("foundry-user", 1)));
        for (int user = 0; user < 4; user++) {
            for (int i = 0; i < 5; i++) {
                assertEquals(MessageRelayService.Outcome.QUEUED,
                    service.submit(GUILD, CHANNEL, "linked-" + user, "hello"));
            }
        }

        assertEquals(MessageRelayService.Outcome.REFUSED,
            service.submit(GUILD, CHANNEL, "linked-5", "hello"));
    }

    @Test
    void aGmLinkWithAnOldRoleIsSentAfterTheRoleRead() throws Exception {
        CountDownLatch roleRead = new CountDownLatch(1);
        when(service.guildCtx.callerLink(guild, "gm-linked", false))
            .thenReturn(Optional.of(CallerLink.roleUnknown("foundry-user", false)));
        when(service.guildCtx.callerLink(guild, "gm-linked", true)).thenAnswer(call -> {
            roleRead.await(5, TimeUnit.SECONDS);
            return Optional.of(CallerLink.byGm("foundry-user", 1));
        });

        assertEquals(MessageRelayService.Outcome.QUEUED,
            service.submit(GUILD, CHANNEL, "gm-linked", "hello"));
        verify(service.coreClient, never()).sendChatMessage(
            any(), anyString(), any(), any(), anyString(), any());

        roleRead.countDown();
        verify(service.coreClient, timeout(5000)).sendChatMessage(
            eq(guild), eq("hello"), isNull(), isNull(), eq("foundry-user"), isNull());
    }

    @Test
    void aCodeLinkWithAnUnknownRoleStillSendsTheMessage() {
        when(service.guildCtx.callerLink(eq(guild), eq("gm"), anyBoolean()))
            .thenReturn(Optional.of(CallerLink.roleUnknown("foundry-gm", true)));

        assertEquals(MessageRelayService.Outcome.QUEUED, service.submit(GUILD, CHANNEL, "gm", "hello"));

        verify(service.coreClient, timeout(5000)).sendChatMessage(
            eq(guild), eq("hello"), isNull(), isNull(), eq("foundry-gm"), isNull());
    }

    /**
     * A transaction holds a connection of the pool until the method returns, and this method
     * waits for the relay. The request context gives each read a connection for its own time.
     */
    @Test
    void theRelayCallsRunWithNoDatabaseTransaction() throws Exception {
        java.lang.reflect.Method method = MessageRelayService.class.getMethod("relayMessageToFoundry", String.class, String.class, String.class, String.class);

        assertNull(method.getAnnotation(jakarta.transaction.Transactional.class));
        assertNull(MessageRelayService.class.getAnnotation(jakarta.transaction.Transactional.class));
        assertNotNull(method.getAnnotation(jakarta.enterprise.context.control.ActivateRequestContext.class));
    }
}
