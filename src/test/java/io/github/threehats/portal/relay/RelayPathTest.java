package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Each client that puts a value in a relay path encodes it as one segment, with one rule. */
class RelayPathTest {

    private static final String VALUE = "a b/../c?d=e+f";
    private static final String ENCODED = "a%20b%2F..%2Fc%3Fd%3De%2Bf";

    private final GuildConfig guild = new GuildConfig();

    @Test
    void theEncoderKeepsAValueInOneSegment() {
        assertEquals(ENCODED, FoundryRelayClient.pathSegment(VALUE));
        assertEquals("Scene.abc-1_2", FoundryRelayClient.pathSegment("Scene.abc-1_2"));
    }

    @Test
    void theCombatantPathEncodesBothIds() {
        FoundryEncounterClient encounters = new FoundryEncounterClient();
        encounters.client = mock(FoundryRelayClient.class);

        encounters.rerollInitiative(guild, VALUE, "c 1", "u1");

        verify(encounters.client).post(guild, "/encounters/" + ENCODED + "/combatants/c%201/reroll",
            Map.of(), Map.of("userId", "u1"));
    }

    @Test
    void thePromptStatusPathEncodesTheId() {
        FoundryCoreClient core = new FoundryCoreClient();
        core.client = mock(FoundryRelayClient.class);

        core.getPromptStatus(guild, VALUE);

        verify(core.client).get(guild, "/players/prompt/" + ENCODED, Map.of());
    }

    @Test
    void theKeyRequestStatusPathEncodesTheCode() throws Exception {
        List<String> paths = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getRawPath());
            byte[] answer = "{\"status\":\"pending\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        try {
            BotConfig config = mock(BotConfig.class);
            when(config.connectTimeoutMs()).thenReturn(5000L);
            when(config.readTimeoutMs()).thenReturn(5000L);
            FoundryRelayClient client = new FoundryRelayClient();
            client.config = config;
            client.objectMapper = new ObjectMapper();
            client.init();

            client.pollKeyStatus("http://" + server.getAddress().getHostString() + ":"
                + server.getAddress().getPort(), VALUE);

            assertEquals(List.of("/auth/key-request/" + ENCODED + "/status"), paths);
        } finally {
            server.stop(0);
        }
    }
}
