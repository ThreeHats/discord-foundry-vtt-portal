package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.KeyCipher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Proves that the client sends no call to the world of a guild whose key has a user binding,
 * and that the calls about the key and the pairing still go out.
 */
class BoundKeyRefusalTest {

    private static final String CIPHER_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    /** The relay names the bound user in an object. */
    private static final String BOUND_KEY = "{\"scopes\":[\"entity:read\"],\"userBinding\":{\"userId\":\"gmUser0000000001\"}}";

    private final List<String> seen = new CopyOnWriteArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private FoundryRelayClient client;
    private GuildConfig guild;
    private String baseUrl;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            String path = exchange.getRequestURI().getPath();
            seen.add(exchange.getRequestMethod() + " " + path);
            String text = path.equals("/key") ? BOUND_KEY : "{\"data\":{\"ok\":true}}";
            byte[] answer = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();

        BotConfig config = mock(BotConfig.class);
        when(config.connectTimeoutMs()).thenReturn(5000L);
        when(config.readTimeoutMs()).thenReturn(5000L);
        KeyCipher cipher = new KeyCipher(CIPHER_KEY);
        client = new FoundryRelayClient();
        client.config = config;
        client.objectMapper = mapper;
        client.keyCipher = cipher;
        client.init();
        FoundryCoreClient core = new FoundryCoreClient();
        core.client = client;
        client.boundKeys = new BoundKeys(core);

        baseUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        guild = new GuildConfig();
        guild.guildId = "42";
        guild.clientId = "world-1";
        guild.relayUrl = baseUrl;
        guild.storeApiKey(cipher, "relay-key");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void noCallToTheWorldGoesOutForAKeyWithAUserBinding(@TempDir Path dir) throws Exception {
        client.boundKeys.record(guild.guildId, mapper.readTree(BOUND_KEY));
        Path file = Files.write(dir.resolve("map.png"), new byte[] {1, 2, 3});
        Map<String, String> query = Map.of("userId", "player0000000001");
        Map<String, Object> body = Map.of("name", "Aria");

        // The direct reads of the commands use these methods, not only the capability engine.
        List<Supplier<Object>> calls = List.of(
            () -> client.get(guild, "/encounters", query),
            () -> client.get(guild, "/chat", query, Duration.ofSeconds(2)),
            () -> client.post(guild, "/roll", body, query),
            () -> client.put(guild, "/update", body, query),
            () -> client.patch(guild, "/update", body, query),
            () -> client.delete(guild, "/delete", body, query),
            () -> client.getRawBytes(guild, "/file", query),
            () -> client.getRaw(guild, "/scene/image", query),
            () -> client.postFile(guild, "/upload", file, "image/png", query, Duration.ofSeconds(2)));
        for (Supplier<Object> call : calls) {
            RelayException refusal = assertThrows(RelayException.class, call::get);
            assertTrue(refusal.isKeyBound(), refusal.getMessage());
            assertEquals(Texts.KEY_BOUND, RelayText.reason(refusal), "the reader must see why the call did not run");
        }

        seen.removeIf("GET /key"::equals);
        assertEquals(List.of(), seen, "a call of a bound key would run as the bound user");
    }

    @Test
    void theCallsAboutTheKeyAndThePairingStillGoOut() throws Exception {
        client.boundKeys.record(guild.guildId, mapper.readTree(BOUND_KEY));

        JsonNode key = client.getWithoutWorld(guild, "/key");
        client.getWithoutWorld(guild, "/clients");
        client.requestKey(baseUrl, Map.of("appName", "bot"));
        client.pollKeyStatus(baseUrl, "ABC123");
        client.healthRoundTrip(baseUrl);
        client.getStatus(baseUrl);
        client.revokeKey(baseUrl, "relay-key");

        assertTrue(BoundKeys.hasBinding(key));
        assertEquals(List.of("GET /key", "GET /clients", "POST /auth/key-request",
            "GET /auth/key-request/ABC123/status", "GET /api/health", "GET /api/status", "DELETE /key"), seen);
    }

    @Test
    void aKeyWithNoUserBindingSendsItsCalls() throws Exception {
        client.boundKeys.record(guild.guildId, mapper.readTree("{\"scopes\":[\"entity:read\"],\"userBinding\":null}"));

        assertTrue(client.get(guild, "/encounters", Map.of()).path("data").path("ok").asBoolean());
        assertEquals(List.of("GET /encounters"), seen);
    }
}
