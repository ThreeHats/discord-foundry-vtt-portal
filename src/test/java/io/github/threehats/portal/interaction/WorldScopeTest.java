package io.github.threehats.portal.interaction;

import io.github.threehats.portal.bot.BotEventListener;
import io.github.threehats.portal.bot.MessageRelayService;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.channel.concrete.Category;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.entities.channel.unions.IThreadContainerUnion;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.guild.GuildJoinEvent;
import net.dv8tion.jda.api.events.guild.GuildLeaveEvent;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

@Isolated
class WorldScopeTest {
    private static final String PROPERTY = "bot.world-categories";
    private final Guild guild = mock(Guild.class);
    private final TextChannel channel = mock(TextChannel.class,
        withSettings().extraInterfaces(MessageChannelUnion.class, IThreadContainerUnion.class));
    private String previous;

    @BeforeEach
    void configure() {
        previous = System.setProperty(PROPERTY, "101,102,103");
        when(guild.getId()).thenReturn("900");
        when(channel.getGuild()).thenReturn(guild);
        when(channel.getParentCategoryId()).thenReturn("101");
    }

    @AfterEach
    void restore() {
        if (previous == null) System.clearProperty(PROPERTY);
        else System.setProperty(PROPERTY, previous);
    }

    @Test
    void threeCategoriesAndTheOriginalServerCanCoexist() {
        for (String id : new String[] {"101", "102", "103", "104"}) {
            when(channel.getParentCategoryId()).thenReturn(id);
            assertEquals(id.equals("104") ? "900" : "900/" + id, WorldScope.key("900", channel));
        }
        when(channel.getParentCategoryId()).thenReturn(null);
        assertEquals("900", WorldScope.key("900", channel));
        System.setProperty(PROPERTY, "");
        when(channel.getParentCategoryId()).thenReturn("101");
        assertEquals("900", WorldScope.key("900", channel));
    }

    @Test
    void aSwitchUsesTheClickIdToRejectOlderCharacterMenus() {
        var click = mock(StringSelectInteractionEvent.class);
        when(click.getGuild()).thenReturn(guild);
        when(click.getChannel()).thenReturn((MessageChannelUnion) channel);
        when(click.getMessageIdLong()).thenReturn(100L);
        when(click.getIdLong()).thenReturn(200L);
        var select = new JdaBotSelectInteraction(click);
        assertEquals(100L, select.getGuild().sourceMessageId());
        assertEquals(200L, select.interactionId());
        assertEquals("900/101", select.getGuild().getId());
    }

    @Test
    void commandsModalsThreadsAndChatUseTheSameWorld() {
        var command = mock(SlashCommandInteractionEvent.class);
        when(command.getGuild()).thenReturn(guild);
        when(command.getChannel()).thenReturn((MessageChannelUnion) channel);
        assertEquals("900/101", new JdaBotInteraction(command).getGuild().getId());

        var modal = mock(ModalInteractionEvent.class);
        when(modal.getGuild()).thenReturn(guild);
        when(modal.getChannel()).thenReturn((MessageChannelUnion) channel);
        assertEquals("900/101", new JdaBotModalInteraction(modal).getGuild().getId());

        var thread = mock(ThreadChannel.class);
        when(thread.getParentChannel()).thenReturn((IThreadContainerUnion) channel);
        assertEquals("900/101", WorldScope.key("900", thread));

        var message = mock(MessageReceivedEvent.class, RETURNS_DEEP_STUBS);
        when(message.isFromGuild()).thenReturn(true);
        when(message.getGuild()).thenReturn(guild);
        when(message.getChannel()).thenReturn((MessageChannelUnion) channel);
        when(channel.getId()).thenReturn("700");
        when(message.getAuthor().getId()).thenReturn("42");
        when(message.getMessage().getContentDisplay()).thenReturn("hello");
        var relay = mock(MessageRelayService.class);
        new BotEventListener(null, relay, null).onMessageReceived(message);
        verify(relay).submit("900/101", "700", "42", "hello");
    }

    @Test
    void movingAChannelStopsPostsFromThePreviousWorld() {
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "700")).thenReturn(channel);
        assertSame(channel, WorldScope.channel(jda, "900/101", "700"));
        assertNull(WorldScope.channel(jda, "900", "700"));
        assertNull(WorldScope.channel(jda, "901/101", "700"));
        when(channel.getParentCategoryId()).thenReturn("102");
        assertNull(WorldScope.channel(jda, "900/101", "700"));
        assertSame(channel, WorldScope.channel(jda, "900/102", "700"));
    }

    @Test
    void rejoiningOpensOnlyCategoriesOfThisServerAndLeavingClosesThem() {
        var streams = mock(SseSubscriptionManager.class);
        var listener = new BotEventListener(null, null, streams);
        var joined = mock(GuildJoinEvent.class);
        when(joined.getGuild()).thenReturn(guild);
        Category first = mock(Category.class);
        Category second = mock(Category.class);
        when(first.getId()).thenReturn("101");
        when(second.getId()).thenReturn("102");
        when(guild.getCategories()).thenReturn(List.of(first, second));
        listener.onGuildJoin(joined);
        verify(streams).resubscribeGuild("900");
        verify(streams).resubscribeGuild("900/101");
        verify(streams).resubscribeGuild("900/102");
        verify(streams, never()).resubscribeGuild("900/103");

        var left = mock(GuildLeaveEvent.class);
        when(left.getGuild()).thenReturn(guild);
        listener.onGuildLeave(left);
        verify(streams).unsubscribe("900");
        verify(streams).unsubscribe("900/101");
        verify(streams).unsubscribe("900/102");
    }
}
