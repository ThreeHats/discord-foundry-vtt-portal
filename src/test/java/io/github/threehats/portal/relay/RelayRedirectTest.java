package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.config.BotConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves that the relay client gives a redirect back as an error and does not follow it. */
class RelayRedirectTest {

    private HttpServer server;
    private final AtomicInteger targetHits = new AtomicInteger();
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/auth/key-request", exchange -> {
            exchange.getResponseHeaders().add("Location", baseUrl + "/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/target", exchange -> {
            targetHits.incrementAndGet();
            byte[] body = "{\"code\":\"ABC\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        baseUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void redirectIsNotFollowed() {
        BotConfig config = mock(BotConfig.class);
        when(config.connectTimeoutMs()).thenReturn(5000L);
        when(config.readTimeoutMs()).thenReturn(5000L);
        FoundryRelayClient client = new FoundryRelayClient();
        client.config = config;
        client.objectMapper = new ObjectMapper();
        client.init();

        RelayException e = assertThrows(RelayException.class,
            () -> client.requestKey(baseUrl, Map.of("appName", "test")));
        assertEquals(302, e.getHttpStatus());
        assertEquals(0, targetHits.get());
    }

    @Test
    void urlWithNoSchemeFails() {
        FoundryRelayClient client = new FoundryRelayClient();
        client.objectMapper = new ObjectMapper();
        assertThrows(RelayException.class, () -> client.requestKey("relay.example.com", Map.of()));
    }
}
