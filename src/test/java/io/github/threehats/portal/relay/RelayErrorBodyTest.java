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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Only the error field of a JSON body is relay text. */
class RelayErrorBodyTest {

    private HttpServer server;
    private FoundryRelayClient client;
    private String baseUrl;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        answer("/auth/key-request", 400, "{\"error\":\"The scope list is empty\"}");
        answer("/plain/auth/key-request", 404, "nginx Not Found");
        server.start();

        BotConfig config = mock(BotConfig.class);
        when(config.connectTimeoutMs()).thenReturn(5000L);
        when(config.readTimeoutMs()).thenReturn(5000L);
        client = new FoundryRelayClient();
        client.config = config;
        client.objectMapper = new ObjectMapper();
        client.init();

        baseUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void jsonErrorFieldIsRelayText() {
        RelayException failure = assertThrows(RelayException.class,
            () -> client.requestKey(baseUrl, Map.of()));
        assertEquals(400, failure.getHttpStatus());
        assertEquals("The scope list is empty", failure.getMessage());
        assertTrue(failure.isRelayText());
    }

    @Test
    void plainTextBodyIsNotRelayText() {
        RelayException failure = assertThrows(RelayException.class,
            () -> client.requestKey(baseUrl + "/plain", Map.of()));
        assertEquals(404, failure.getHttpStatus());
        assertFalse(failure.isRelayText());
    }

    private void answer(String path, int status, String text) {
        server.createContext(path, exchange -> {
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }
}
