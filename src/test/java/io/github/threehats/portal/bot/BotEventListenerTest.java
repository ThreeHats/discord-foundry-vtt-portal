package io.github.threehats.portal.bot;

import io.github.threehats.portal.sse.SseSubscriptionManager;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.events.guild.GuildJoinEvent;
import net.dv8tion.jda.api.events.guild.GuildLeaveEvent;
import net.dv8tion.jda.api.events.guild.UnavailableGuildLeaveEvent;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** Proves what the listener does when the bot leaves or joins a server. */
class BotEventListenerTest {

    private final SseSubscriptionManager streams = mock(SseSubscriptionManager.class);
    private final BotEventListener listener = new BotEventListener(
        mock(SlashCommandRouter.class), mock(MessageRelayService.class), streams);

    private static Guild guild(String id) {
        Guild guild = mock(Guild.class);
        when(guild.getId()).thenReturn(id);
        return guild;
    }

    @Test
    void aGuildLeaveClosesTheStreamsOfThatGuild() {
        GuildLeaveEvent event = mock(GuildLeaveEvent.class);
        Guild left = guild("900");
        when(event.getGuild()).thenReturn(left);

        listener.onGuildLeave(event);

        verify(streams).unsubscribe("900");
        verifyNoMoreInteractions(streams);
    }

    /** JDA sends no GuildLeaveEvent for a server that Discord cannot reach at that moment. */
    @Test
    void aLeaveOfAGuildThatDiscordCannotReachClosesItsStreamsToo() {
        UnavailableGuildLeaveEvent event = mock(UnavailableGuildLeaveEvent.class);
        when(event.getGuildId()).thenReturn("900");

        listener.onUnavailableGuildLeave(event);

        verify(streams).unsubscribe("900");
        verifyNoMoreInteractions(streams);
    }

    @Test
    void aGuildJoinOpensTheStreamsOfThatGuild() {
        GuildJoinEvent event = mock(GuildJoinEvent.class);
        Guild joined = guild("900");
        when(event.getGuild()).thenReturn(joined);

        listener.onGuildJoin(event);

        verify(streams).resubscribeGuild("900");
        verifyNoMoreInteractions(streams);
    }
}
