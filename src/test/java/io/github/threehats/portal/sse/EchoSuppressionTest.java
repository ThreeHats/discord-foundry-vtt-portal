package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.format.FoundryHtml;
import io.github.threehats.portal.persistence.GuildConfig;
import io.vertx.core.Vertx;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that a Discord message does not come back from Foundry as a duplicate. */
class EchoSuppressionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SseSubscriptionManager manager;
    private TextChannel channel;
    private GuildConfig guild;

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @BeforeEach
    void setUp() throws Exception {
        guild = new GuildConfig();
        guild.guildId = "900";
        guild.chatChannelId = "800";

        channel = mock(TextChannel.class);
        when(channel.sendMessageEmbeds(any(MessageEmbed.class))).thenReturn(mock(MessageCreateAction.class));
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "800")).thenReturn(channel);
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);

        manager = new SseSubscriptionManager();
        set(manager, "botService", bot);
        set(manager, "vertx", mock(Vertx.class));
    }

    private void chatEvent(String content) throws Exception {
        JsonNode data = MAPPER.valueToTree(Map.of("data", Map.of("data", Map.of("content", content))));
        Method handle = SseSubscriptionManager.class.getDeclaredMethod(
            "handleChatEvent", GuildConfig.class, String.class, JsonNode.class);
        handle.setAccessible(true);
        handle.invoke(manager, guild, "chat-create", data);
    }

    @Test
    void theContentThatFoundryStoresMatchesTheEscapedKey() throws Exception {
        manager.suppressNextEcho("900", FoundryHtml.escape("don't \"x\" <b>"));

        chatEvent("don't \"x\" &lt;b&gt;");

        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void anotherMessageStillReachesDiscord() throws Exception {
        manager.suppressNextEcho("900", FoundryHtml.escape("don't \"x\" <b>"));

        chatEvent("something else");

        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void theSameTextFromAnotherGuildIsNotSuppressed() throws Exception {
        manager.suppressNextEcho("901", "hello");

        chatEvent("hello");

        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void twoEqualMessagesStopTwoEchoesAndNoMore() throws Exception {
        manager.suppressNextEcho("900", "ok");
        manager.suppressNextEcho("900", "ok");

        chatEvent("ok");
        chatEvent("ok");
        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));

        // A Foundry user types the same text. No message of Discord waits for it.
        chatEvent("ok");
        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void anEntryStopsNoMessageAfterItsTime() throws Exception {
        long[] now = {1_000};
        manager.clock = () -> now[0];
        manager.suppressNextEcho("900", "ok");
        now[0] += SseSubscriptionManager.ECHO_WINDOW_MS;

        chatEvent("ok");

        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
    }
}
