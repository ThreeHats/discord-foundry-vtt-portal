package io.github.threehats.portal.sse;

import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.service.KeyCipher;
import io.github.threehats.portal.service.LinkVerificationService;
import jakarta.persistence.LockModeType;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.RequestOptions;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.channel.concrete.Category;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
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
    void stoppingOneWorldLeavesTheOtherTwoStreamsOpen() {
        Guild server = jda.getGuildById(HERE);
        Category category = mock(Category.class);
        when(server.getCategoryById(any(String.class))).thenReturn(category);
        List<GuildConfig> worlds = List.of(guild("900/101"), guild("900/102"), guild("900/103"), guild("900/104"));
        for (GuildConfig world : worlds) {
            world.relayUrl = "http://relay.local:3010";
            world.clientId = "world-" + WorldScope.categoryId(world.guildId);
        }
        when(guilds.listAll()).thenReturn(worlds);
        try (var scopes = mockStatic(WorldScope.class, CALLS_REAL_METHODS)) {
            scopes.when(WorldScope::categories).thenReturn(Set.of("101", "102", "103"));
            manager.resubscribeEnabled();
        }
        ArgumentCaptor<RequestOptions> requests = ArgumentCaptor.forClass(RequestOptions.class);
        verify(client, times(3)).request(requests.capture());
        assertEquals(List.of("/chat/subscribe?clientId=world-101", "/chat/subscribe?clientId=world-102",
            "/chat/subscribe?clientId=world-103"), requests.getAllValues().stream().map(RequestOptions::getURI).toList());
        manager.unsubscribe("900/102");
        verify(client, times(1)).close();
        manager.unsubscribeAll();
        verify(client, times(3)).close();
    }

    @Test
    void switchingWorldsRestartsOnlyTheStreamOfThePinnedServer() throws Exception {
        manager.servers = new FoundryServers(List.of("foundry01", "foundry02"));
        manager.links = mock(LinkVerificationService.class);
        manager.coreClient = mock(FoundryCoreClient.class);
        GuildConfig guild = guild(HERE);
        guild.foundryServer = "foundry01";
        manager.subscribe(guild);
        verify(vertx, never()).createHttpClient(any(HttpClientOptions.class));
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var first = json.readTree("""
            [{"customName":"foundry01","clientId":"client-a","isOnline":true}]
            """);
        var second = json.readTree("""
            [{"customName":"foundry02","clientId":"other","isOnline":true},
             {"customName":"foundry01","clientId":"client-b","isOnline":true}]
            """);
        when(manager.coreClient.getClients(guild))
            .thenAnswer(call -> manager.servers.filter(guild, first))
            .thenAnswer(call -> manager.servers.filter(guild, second));
        when(guilds.findById(HERE, LockModeType.PESSIMISTIC_WRITE)).thenReturn(guild);
        when(guilds.inTransaction(any())).thenAnswer(call -> ((java.util.function.Supplier<?>) call.getArgument(0)).get());
        manager.refreshServer(guild);
        manager.refreshServer(guild);
        assertEquals("client-b", guild.clientId);
        assertEquals("foundry01", guild.foundryServer);
        verify(client).close();
        verify(manager.links).endRequests(HERE);
        ArgumentCaptor<RequestOptions> requests = ArgumentCaptor.forClass(RequestOptions.class);
        verify(client, times(2)).request(requests.capture());
        assertEquals(List.of("/chat/subscribe?clientId=client-a", "/chat/subscribe?clientId=client-b"),
            requests.getAllValues().stream().map(RequestOptions::getURI).toList());
    }

    @Test
    void aServerThatTheBotJoinsAgainGetsItsStreams() {
        GuildConfig off = guild(LEFT);
        off.sseEnabled = false;
        when(guilds.findShared(HERE)).thenReturn(Optional.of(guild(HERE)));
        when(guilds.findShared(LEFT)).thenReturn(Optional.of(off));
        when(guilds.findShared(OUTAGE)).thenReturn(Optional.empty());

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
        when(guilds.findShared(HERE)).thenReturn(Optional.of(odd));

        manager.resubscribeGuild(HERE);

        ArgumentCaptor<RequestOptions> request = ArgumentCaptor.forClass(RequestOptions.class);
        verify(client).request(request.capture());
        assertEquals("/chat/subscribe?clientId=client+a%26x%3D1", request.getValue().getURI());
    }
}
