package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.KeyCipher;
import jakarta.enterprise.event.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Every keyed verb sends the client ID, the query, the key and the body in the same way. */
class RelayRequestTest {

    private static final String CIPHER_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    record Seen(String method, String query, String key, String body) {}

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private FoundryRelayClient client;
    private Event<ScopeDenied> denials;
    private GuildConfig guild;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/echo", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getRawQuery(),
                exchange.getRequestHeaders().getFirst("x-api-key"), body));
            byte[] answer = "{\"data\":{\"ok\":true}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.createContext("/scope", exchange -> {
            byte[] answer = "{\"error\":\"API key lacks required scope: file:read\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(403, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();

        BotConfig config = mock(BotConfig.class);
        when(config.connectTimeoutMs()).thenReturn(5000L);
        when(config.readTimeoutMs()).thenReturn(5000L);
        KeyCipher cipher = new KeyCipher(CIPHER_KEY);
        denials = mock(Event.class);
        client = new FoundryRelayClient();
        client.config = config;
        client.objectMapper = new ObjectMapper();
        client.keyCipher = cipher;
        client.scopeDenials = denials;
        client.init();

        guild = new GuildConfig();
        guild.guildId = "42";
        guild.clientId = "world-1";
        guild.relayUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        guild.storeApiKey(cipher, "relay-key");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void anExcludedWorldNeverReceivesRequestsEvenWithAStoredClientId() throws Exception {
        FoundryServers servers = new FoundryServers(List.of("foundry01"));
        client.servers = servers;
        FoundryCoreClient core = new FoundryCoreClient();
        core.client = client;
        core.servers = servers;
        server.createContext("/clients", exchange -> {
            byte[] answer = """
                {"clients":[{"customName":"foundry02","clientId":"world-1","isOnline":true},
                            {"customName":"foundry01","clientId":"world-2","isOnline":true}]}
                """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        guild.foundryServer = "foundry02";
        assertEquals(1, core.getClients(guild).size());
        assertThrows(RelayException.class, () -> client.get(guild, "/echo", null));
        assertThrows(RelayException.class, () -> client.post(guild, "/echo", Map.of()));
        assertEquals(0, seen.size());
        servers.select(guild, "world-2");
        client.get(guild, "/echo", null);
        assertEquals("clientId=world-2", seen.getFirst().query());
    }

    @Test
    void everyVerbSendsTheSameRequestShape() {
        Map<String, String> query = Map.of("uuid", "Actor.1");
        Map<String, Object> body = Map.of("name", "Aria");

        JsonNode answer = client.get(guild, "/echo", query);
        client.post(guild, "/echo", body, query);
        client.put(guild, "/echo", body, query);
        client.patch(guild, "/echo", body, query);
        client.delete(guild, "/echo", body, query);
        byte[] raw = client.getRawBytes(guild, "/echo", query);

        assertEquals(true, answer.path("data").path("ok").asBoolean());
        assertArrayEquals("{\"data\":{\"ok\":true}}".getBytes(StandardCharsets.UTF_8), raw);
        assertEquals(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "GET"),
            seen.stream().map(Seen::method).toList());
        for (Seen request : seen) {
            assertEquals("clientId=world-1&uuid=Actor.1", request.query());
            assertEquals("relay-key", request.key());
        }
        for (Seen request : seen.subList(1, 5)) {
            assertEquals("{\"name\":\"Aria\"}", request.body());
        }
    }

    @Test
    void aGuildWithNoClientIdSendsOnlyTheQuery() {
        guild.clientId = null;
        client.get(guild, "/echo", null);
        assertNull(seen.get(0).query());
    }

    @Test
    void aMissingScopeOnRawBytesAsksForOneRead() {
        assertThrows(RelayException.class, () -> client.getRawBytes(guild, "/scope", Map.of()));
        verify(denials).fireAsync(new ScopeDenied("42"));
    }
}
