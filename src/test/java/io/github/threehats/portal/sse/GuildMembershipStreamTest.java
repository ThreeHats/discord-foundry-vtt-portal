package io.github.threehats.portal.sse;

import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.service.KeyCipher;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.RequestOptions;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that the bot opens streams only for a server that it is a member of. */
class GuildMembershipStreamTest {

    private static final String HERE = "900";
    private static final String LEFT = "901";
    private static final String OUTAGE = "902";

    private Vertx vertx;
    private HttpClient client;
    private JDA jda;
    private GuildConfigRepository guilds;
    private SseSubscriptionManager manager;

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = SseSubscriptionManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static GuildConfig guild(String id) {
        GuildConfig guild = new GuildConfig();
        guild.guildId = id;
        guild.relayUrl = "http://relay-" + id + ".local:3010";
        guild.clientId = "client-a";
        guild.chatChannelId = "123";
        guild.sseEnabled = true;
        return guild;
    }

    @BeforeEach
    void setUp() throws Exception {
        vertx = mock(Vertx.class);
        client = mock(HttpClient.class);
        when(vertx.createHttpClient(any(HttpClientOptions.class))).thenReturn(client);
        when(client.request(any(RequestOptions.class))).thenReturn(Future.failedFuture("not used"));
        KeyCipher cipher = mock(KeyCipher.class);
        when(cipher.decrypt(any())).thenReturn("key");

        jda = mock(JDA.class);
        when(jda.getGuildById(HERE)).thenReturn(mock(Guild.class));
        when(jda.isUnavailable(902L)).thenReturn(true);
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);
        guilds = mock(GuildConfigRepository.class);

        manager = new SseSubscriptionManager();
        set(manager, "vertx", vertx);
        set(manager, "keyCipher", cipher);
        set(manager, "botService", bot);
        set(manager, "guildConfigRepo", guilds);
    }

    private List<String> hostsOfOpenedStreams() {
        ArgumentCaptor<HttpClientOptions> options = ArgumentCaptor.forClass(HttpClientOptions.class);
        verify(vertx, times(2)).createHttpClient(options.capture());
        return options.getAllValues().stream().map(HttpClientOptions::getDefaultHost).toList();
    }

    @Test
    void aServerThatTheBotLeftGetsNoStreamAtStart() {
        when(guilds.listAll()).thenReturn(List.of(guild(HERE), guild(LEFT), guild(OUTAGE)));

        manager.resubscribeEnabled();

        // A server in a Discord outage is still a server of the bot.
        assertEquals(List.of("relay-900.local", "relay-902.local"), hostsOfOpenedStreams());
    }

    @Test
    void aServerThatTheBotJoinsAgainGetsItsStreams() {
        GuildConfig off = guild(LEFT);
        off.sseEnabled = false;
        when(guilds.findByGuildId(HERE)).thenReturn(Optional.of(guild(HERE)));
        when(guilds.findByGuildId(LEFT)).thenReturn(Optional.of(off));
        when(guilds.findByGuildId(OUTAGE)).thenReturn(Optional.empty());

        manager.resubscribeGuild(HERE);
        manager.resubscribeGuild(LEFT);
        manager.resubscribeGuild(OUTAGE);

        verify(vertx, times(1)).createHttpClient(any(HttpClientOptions.class));
        verify(jda, never()).getGuildById(LEFT);
    }

    @Test
    void theClientIdGoesIntoTheQueryAsOneValue() {
        GuildConfig odd = guild(HERE);
        odd.clientId = "client a&x=1";
        when(guilds.findByGuildId(HERE)).thenReturn(Optional.of(odd));

        manager.resubscribeGuild(HERE);

        ArgumentCaptor<RequestOptions> request = ArgumentCaptor.forClass(RequestOptions.class);
        verify(client).request(request.capture());
        assertEquals("/chat/subscribe?clientId=client+a%26x%3D1", request.getValue().getURI());
    }
}
