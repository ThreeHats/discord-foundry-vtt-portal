package io.github.threehats.portal.format;

import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotHookAction;
import io.github.threehats.portal.persistence.GuildConfig;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that the reader gets the card of a roll for each kind of roll channel. */
class RollPostTest {

    private final MessageEmbed card = new EmbedBuilder().setTitle("Roll").build();
    private GuildConfig guild;
    private JDA jda;
    private ThreadChannel thread;
    private BotHook hook;

    @BeforeEach
    void setUp() {
        guild = new GuildConfig();
        guild.guildId = "100";
        guild.rollChannelId = "123";
        thread = mock(ThreadChannel.class, RETURNS_DEEP_STUBS);
        jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "123")).thenReturn(thread);
        hook = mock(BotHook.class);
        when(hook.sendMessage(anyString())).thenReturn(mock(BotHookAction.class, RETURNS_DEEP_STUBS));
    }

    @Test
    void aPersonalWorldNeverPostsToTheSharedRollChannel() {
        guild.personalUserId = "42";
        assertTrue(RollPost.privateReply(guild, jda));
        RollPost.postOrReply(guild, jda, card, hook);
        verify(hook).sendEphemeral(card);
        verify(thread, never()).sendMessageEmbeds(card);
    }

    @Test
    void postsTheCardInARollChannelThatIsAThread() {
        assertTrue(RollPost.privateReply(guild, jda));

        RollPost.postOrReply(guild, jda, card, hook);

        verify(thread).sendMessageEmbeds(card);
        verify(hook).sendMessage("The result is in <#123>.");
        verify(hook, never()).sendEphemeral(card);
    }

    @Test
    void givesTheCardAsThePrivateReplyWhenTheBotCannotWriteToTheRollChannel() {
        when(thread.sendMessageEmbeds(card)).thenThrow(new IllegalStateException("Missing permission"));

        RollPost.postOrReply(guild, jda, card, hook);

        verify(hook).sendEphemeral(card);
        verify(hook, never()).sendMessage(anyString());
    }
}
