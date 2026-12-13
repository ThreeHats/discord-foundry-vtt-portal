package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.GuildConfig;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.NewsChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves which channels a stream can post in, and what the log says for a channel that it cannot use. */
class StreamChannelTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final GuildConfig guild = new GuildConfig();
    private final JDA jda = mock(JDA.class);
    private SseSubscriptionManager manager;

    @BeforeEach
    void setUp() throws Exception {
        guild.guildId = "900";
        guild.rollChannelId = "123";
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);
        manager = new SseSubscriptionManager();
        Field field = SseSubscriptionManager.class.getDeclaredField("botService");
        field.setAccessible(true);
        field.set(manager, bot);
    }

    private void publicRoll() throws Exception {
        JsonNode data = MAPPER.readTree(
            "{\"data\":{\"rollMode\":\"public\",\"whisper\":[],\"blind\":false,\"flavor\":\"Attack\",\"formula\":\"1d20\",\"rollTotal\":12}}");
        Method handle = SseSubscriptionManager.class.getDeclaredMethod(
            "handleRollEvent", GuildConfig.class, String.class, JsonNode.class);
        handle.setAccessible(true);
        handle.invoke(manager, guild, "roll", data);
    }

    @Test
    void anAnnouncementChannelGetsThePost() throws Exception {
        NewsChannel channel = mock(NewsChannel.class);
        when(channel.sendMessageEmbeds(any(MessageEmbed.class))).thenReturn(mock(MessageCreateAction.class));
        when(jda.getChannelById(GuildMessageChannel.class, "123")).thenReturn(channel);

        publicRoll();

        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void aChannelThatDiscordDoesNotKnowGivesOneWarning() throws Exception {
        List<String> lines = StreamLog.capture(() -> {
            publicRoll();
            publicRoll();
            publicRoll();
        });

        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).contains("roll") && lines.get(0).contains("900") && lines.get(0).contains("123"),
            lines.get(0));
    }

    /** JDA knows no channel of a server during an outage of Discord. The channel is not deleted then. */
    @Test
    void aServerThatDiscordCannotReachGivesNoWarningAboutItsChannel() throws Exception {
        when(jda.isUnavailable(900L)).thenReturn(true);
        List<String> during = StreamLog.capture(this::publicRoll);
        when(jda.isUnavailable(900L)).thenReturn(false);
        List<String> after = StreamLog.capture(this::publicRoll);

        assertEquals(List.of(), during);
        assertEquals(1, after.size(), "a channel that is still missing after the outage gets its warning");
    }

    @Test
    void theWarningComesAgainAfterTheStreamsOfTheGuildStartAgain() throws Exception {
        List<String> lines = StreamLog.capture(() -> {
            publicRoll();
            manager.unsubscribe("900");
            publicRoll();
        });

        assertEquals(2, lines.size(), lines.toString());
    }

    /** The embed builder throws for an author above 256 characters, and the message would be lost. */
    @Test
    void aChatMessageWithAVeryLongSpeakerNameStillArrives() throws Exception {
        guild.chatChannelId = "800";
        NewsChannel channel = mock(NewsChannel.class);
        when(channel.sendMessageEmbeds(any(MessageEmbed.class))).thenReturn(mock(MessageCreateAction.class));
        when(jda.getChannelById(GuildMessageChannel.class, "800")).thenReturn(channel);
        JsonNode data = MAPPER.valueToTree(java.util.Map.of("data", java.util.Map.of("data", java.util.Map.of(
            "content", "hello", "speaker", java.util.Map.of("alias", "N".repeat(300))))));
        Method handle = SseSubscriptionManager.class.getDeclaredMethod(
            "handleChatEvent", GuildConfig.class, String.class, JsonNode.class);
        handle.setAccessible(true);

        handle.invoke(manager, guild, "chat-create", data);

        org.mockito.ArgumentCaptor<MessageEmbed> post = org.mockito.ArgumentCaptor.forClass(MessageEmbed.class);
        verify(channel).sendMessageEmbeds(post.capture());
        assertEquals(MessageEmbed.AUTHOR_MAX_LENGTH, post.getValue().getAuthor().getName().length());
    }
}
