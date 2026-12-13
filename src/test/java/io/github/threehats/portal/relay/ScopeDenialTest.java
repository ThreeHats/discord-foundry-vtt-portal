package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.KeyCipher;
import com.sun.net.httpserver.HttpServer;
import jakarta.enterprise.event.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that only a refusal for a missing key scope starts a new read of the key scopes. */
class ScopeDenialTest {

    private static final String CIPHER_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private HttpServer server;
    private FoundryRelayClient client;
    private Event<ScopeDenied> denials;
    private GuildConfig guild;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        answer("/scope", 403, "{\"error\":\"API key lacks required scope: macro:write\"}");
        answer("/conditional", 400, "{\"error\":\"encounter:manage scope is required when addToCombat is true\"}");
        answer("/no-scopes", 400, "{\"error\":\"At least one scope is required\"}");
        answer("/invalid", 400, "{\"error\":\"tokenId is required\"}");
        answer("/permission", 403, "{\"error\":\"You do not have permission to do that\"}");
        answer("/missing", 404, "{\"error\":\"API key lacks required scope: macro:write\"}");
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
        guild.relayUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        guild.storeApiKey(cipher, "relay-key");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void aMissingScopeAsksForOneRead() {
        assertThrows(RelayException.class, () -> client.get(guild, "/scope", Map.of()));
        verify(denials).fireAsync(new ScopeDenied("42"));
    }

    @Test
    void aMissingConditionalScopeAsksForOneRead() {
        assertThrows(RelayException.class, () -> client.post(guild, "/conditional", Map.of()));
        verify(denials).fireAsync(new ScopeDenied("42"));
    }

    @Test
    void anotherRefusalAsksForNoRead() {
        assertThrows(RelayException.class, () -> client.get(guild, "/permission", Map.of()));
        assertThrows(RelayException.class, () -> client.post(guild, "/missing", Map.of()));
        assertThrows(RelayException.class, () -> client.post(guild, "/no-scopes", Map.of()));
        assertThrows(RelayException.class, () -> client.post(guild, "/invalid", Map.of()));
        verify(denials, never()).fireAsync(any());
    }

    private void answer(String path, int status, String json) {
        server.createContext(path, exchange -> {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }
}
