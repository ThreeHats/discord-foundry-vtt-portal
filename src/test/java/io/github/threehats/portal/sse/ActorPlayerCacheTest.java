package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActiveActorService;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that the alerts of one actor do not read its player from the relay for each event. */
class ActorPlayerCacheTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void manyEventsOfOneMonsterCostOneReadOfItsPlayer() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        guild.encounterChannelId = "700";
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "700")).thenReturn(mock(TextChannel.class));
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);
        ActiveActorService actors = mock(ActiveActorService.class);
        when(actors.readPlayerOf(any(), anyString())).thenReturn(Optional.empty());

        SseSubscriptionManager manager = new SseSubscriptionManager();
        set(manager, "botService", bot);
        set(manager, "activeActors", actors);

        Method announce = SseSubscriptionManager.class.getDeclaredMethod(
            "announceActorEvent", GuildConfig.class, String.class, String.class, JsonNode.class);
        announce.setAccessible(true);
        JsonNode data = MAPPER.readTree("{\"effect\":{\"name\":\"Prone\"}}");
        for (int i = 0; i < 5; i++) {
            announce.invoke(manager, guild, "actor-effect-add", "Actor.goblin", data);
        }
        announce.invoke(manager, guild, "actor-effect-add", "Actor.orc", data);

        verify(actors, times(1)).readPlayerOf(guild, "Actor.goblin");
        verify(actors, times(1)).readPlayerOf(guild, "Actor.orc");
    }

    /** A stored "no player" after a relay fault would hide the turn ping of a player for 30 seconds. */
    @Test
    void aReadThatFailsIsNotKept() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        UserMapping link = new UserMapping();
        link.discordUserId = "42";
        ActiveActorService actors = mock(ActiveActorService.class);
        when(actors.readPlayerOf(any(), anyString()))
            .thenThrow(new RelayException("the relay gave no answer"))
            .thenReturn(Optional.of(link));
        SseSubscriptionManager manager = new SseSubscriptionManager();
        set(manager, "activeActors", actors);
        Method turnPlayer = SseSubscriptionManager.class.getDeclaredMethod(
            "turnPlayer", GuildConfig.class, String.class);
        turnPlayer.setAccessible(true);

        assertNull(turnPlayer.invoke(manager, guild, "Actor.pc"));
        assertEquals("42", turnPlayer.invoke(manager, guild, "Actor.pc"));
        assertEquals("42", turnPlayer.invoke(manager, guild, "Actor.pc"));
        verify(actors, times(2)).readPlayerOf(guild, "Actor.pc");
    }
}
