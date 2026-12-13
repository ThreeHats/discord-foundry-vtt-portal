package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.relay.FoundryCoreClient;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that an alert with a Foundry name pings only the verified link of the actor. */
class AlertMentionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String LINKED = "111111111111111111";
    private static final String UNLINKED = "999999999999999999";

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void anUnlinkedIdInAnActorNameDoesNotPing() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        guild.encounterChannelId = "700";

        UserMapping link = new UserMapping();
        link.discordUserId = LINKED;
        link.foundryUserId = "VerifiedUser0001";
        link.verifiedAt = LocalDateTime.now();
        UserMappingRepository mappings = mock(UserMappingRepository.class);
        when(mappings.findByActiveActorUuid("900", "client-a", "Actor.abc")).thenReturn(Optional.of(link));

        FoundryCoreClient core = mock(FoundryCoreClient.class);
        when(core.getEntity(any(), eq("Actor.abc"), any())).thenReturn(
            MAPPER.readTree("{\"data\":{\"name\":\"<@" + UNLINKED + "> @everyone\"}}"));

        MessageCreateAction action = mock(MessageCreateAction.class, RETURNS_SELF);
        TextChannel channel = mock(TextChannel.class);
        when(channel.sendMessage(anyString())).thenReturn(action);
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "700")).thenReturn(channel);
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);

        SseSubscriptionManager manager = new SseSubscriptionManager();
        set(manager, "userMappingRepo", mappings);
        set(manager, "coreClient", core);
        set(manager, "botService", bot);
        ActiveActorService actors = mock(ActiveActorService.class);
        when(actors.readPlayerOf(guild, "Actor.abc")).thenReturn(Optional.of(link));
        set(manager, "activeActors", actors);

        JsonNode data = MAPPER.readTree("{\"actorUuid\":\"Actor.abc\",\"effect\":{\"name\":\"Prone\"}}");
        Method announce = SseSubscriptionManager.class.getDeclaredMethod(
            "announceActorEvent", GuildConfig.class, String.class, String.class, JsonNode.class);
        announce.setAccessible(true);
        announce.invoke(manager, guild, "actor-effect-add", "Actor.abc", data);

        verify(action).setAllowedMentions(EnumSet.noneOf(Message.MentionType.class));
        verify(action).mentionUsers(LINKED);
        verify(action, never()).mentionUsers(UNLINKED);
        verify(action).queue();
    }
}
