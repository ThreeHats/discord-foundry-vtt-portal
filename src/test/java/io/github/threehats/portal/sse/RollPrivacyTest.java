package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.GuildConfig;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that only a public roll goes to the Discord roll channel. */
class RollPrivacyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ROLL_FIELDS = "\"id\":\"msg1\",\"user\":{\"id\":\"u1\",\"name\":\"Alice\"},"
        + "\"flavor\":\"Attack\",\"formula\":\"1d20\",\"rollTotal\":12";

    private TextChannel channel;

    private void handle(String privacyFields) throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.rollChannelId = "123";

        channel = mock(TextChannel.class, RETURNS_DEEP_STUBS);
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "123")).thenReturn(channel);
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);

        SseSubscriptionManager manager = new SseSubscriptionManager();
        Field field = SseSubscriptionManager.class.getDeclaredField("botService");
        field.setAccessible(true);
        field.set(manager, bot);

        JsonNode event = MAPPER.readTree("{\"data\":{" + ROLL_FIELDS + privacyFields + "}}");
        Method handler = SseSubscriptionManager.class.getDeclaredMethod(
            "handleRollEvent", GuildConfig.class, String.class, JsonNode.class);
        handler.setAccessible(true);
        handler.invoke(manager, guild, "roll", event);
    }

    @Test
    void aPublicRollPosts() throws Exception {
        handle(",\"rollMode\":\"public\",\"whisper\":[],\"blind\":false");
        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        ",\"rollMode\":\"gm\",\"whisper\":[\"gm1\"],\"blind\":false",
        ",\"rollMode\":\"blind\",\"whisper\":[\"gm1\"],\"blind\":true",
        ",\"rollMode\":\"self\",\"whisper\":[\"u1\"],\"blind\":false",
        ",\"rollMode\":\"gm\",\"whisper\":[\"player2\"],\"blind\":false",
        ""
    })
    void aPrivateRollOrARollWithNoModeDoesNotPost(String privacyFields) throws Exception {
        handle(privacyFields);
        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));
    }
}
