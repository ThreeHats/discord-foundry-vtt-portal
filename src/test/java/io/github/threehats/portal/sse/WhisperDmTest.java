package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Proves that a whisper goes as a DM only to a verified link of the current world. */
class WhisperDmTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** A user who takes no DM made a choice. A network fault or a rate limit is a fault that the log must show. */
    @Test
    void onlyTheRefusalOfTheUserIsNotAFaultOfTheDm() {
        ErrorResponseException refused = mock(ErrorResponseException.class);
        when(refused.getErrorResponse()).thenReturn(ErrorResponse.CANNOT_SEND_TO_USER);
        ErrorResponseException missing = mock(ErrorResponseException.class);
        when(missing.getErrorResponse()).thenReturn(ErrorResponse.UNKNOWN_USER);

        assertTrue(SseSubscriptionManager.userRefusesDms(refused));
        assertFalse(SseSubscriptionManager.userRefusesDms(missing));
        assertFalse(SseSubscriptionManager.userRefusesDms(new java.net.SocketTimeoutException("timeout")));
    }

    /** The failure of the send goes to the log at the level of its cause. */
    @Test
    @SuppressWarnings("unchecked")
    void aDmThatFailsForANetworkFaultGivesAWarning() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        UserMappingRepository mappings = mock(UserMappingRepository.class);
        UserMapping verified = new UserMapping();
        verified.discordUserId = "111111111111111111";
        when(mappings.findVerifiedByFoundryUser("900", "client-a", "VerifiedUser0001"))
            .thenReturn(Optional.of(verified));
        Vertx vertx = mock(Vertx.class);
        doAnswer(inv -> Future.succeededFuture(((Callable<Object>) inv.getArgument(0)).call()))
            .when(vertx).executeBlocking(any(Callable.class), anyBoolean());
        JDA jda = mock(JDA.class, RETURNS_DEEP_STUBS);
        User user = mock(User.class);
        when(jda.retrieveUserById("111111111111111111").complete()).thenReturn(user);
        CacheRestAction<PrivateChannel> open = mock(CacheRestAction.class);
        when(user.openPrivateChannel()).thenReturn(open);
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);
        SseSubscriptionManager manager = new SseSubscriptionManager();
        set(manager, "vertx", vertx);
        set(manager, "userMappingRepo", mappings);
        set(manager, "botService", bot);
        Method handler = SseSubscriptionManager.class.getDeclaredMethod(
            "handleWhisperEvent", GuildConfig.class, String.class, JsonNode.class);
        handler.setAccessible(true);
        handler.invoke(manager, guild, "chat-create", MAPPER.readTree("{\"data\":{\"data\":{"
            + "\"content\":\"secret\",\"author\":{\"name\":\"GM\"},\"whisper\":[\"VerifiedUser0001\"]}}}"));
        ArgumentCaptor<Consumer<Throwable>> failure = ArgumentCaptor.forClass(Consumer.class);
        verify(open).queue(any(), failure.capture());

        ErrorResponseException refused = mock(ErrorResponseException.class);
        when(refused.getErrorResponse()).thenReturn(ErrorResponse.CANNOT_SEND_TO_USER);
        List<String> forRefusal = StreamLog.capture(() -> failure.getValue().accept(refused));
        List<String> forFault = StreamLog.capture(
            () -> failure.getValue().accept(new java.net.SocketTimeoutException("timeout")));

        assertEquals(List.of(), forRefusal);
        assertEquals(1, forFault.size());
        assertTrue(forFault.get(0).contains("111111111111111111") && forFault.get(0).contains("timeout"),
            forFault.get(0));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aWhisperToAnUnverifiedUserSendsNoDm() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";

        UserMappingRepository mappings = mock(UserMappingRepository.class);
        when(mappings.findVerifiedByFoundryUser(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        UserMapping verified = new UserMapping();
        verified.discordUserId = "111111111111111111";
        verified.foundryUserId = "VerifiedUser0001";
        verified.verifiedAt = LocalDateTime.now();
        when(mappings.findVerifiedByFoundryUser("900", "client-a", "VerifiedUser0001"))
            .thenReturn(Optional.of(verified));

        Vertx vertx = mock(Vertx.class);
        doAnswer(inv -> Future.succeededFuture(((Callable<Object>) inv.getArgument(0)).call()))
            .when(vertx).executeBlocking(any(Callable.class), anyBoolean());

        JDA jda = mock(JDA.class, RETURNS_DEEP_STUBS);
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);
        FoundryCoreClient core = mock(FoundryCoreClient.class);

        SseSubscriptionManager manager = new SseSubscriptionManager();
        set(manager, "vertx", vertx);
        set(manager, "userMappingRepo", mappings);
        set(manager, "coreClient", core);
        set(manager, "botService", bot);

        JsonNode event = MAPPER.readTree("{\"data\":{\"data\":{"
            + "\"content\":\"secret\",\"author\":{\"name\":\"GM\"},"
            + "\"whisper\":[\"VerifiedUser0001\",\"OldRowUser000001\"]}}}");
        Method handler = SseSubscriptionManager.class.getDeclaredMethod(
            "handleWhisperEvent", GuildConfig.class, String.class, JsonNode.class);
        handler.setAccessible(true);
        handler.invoke(manager, guild, "chat-create", event);

        verify(jda).retrieveUserById("111111111111111111");
        verify(jda, never()).retrieveUserById("OldRowUser000001");
        verify(mappings).findVerifiedByFoundryUser("900", "client-a", "OldRowUser000001");
        verifyNoInteractions(core);
    }
}
