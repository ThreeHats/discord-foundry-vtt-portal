package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.KeyCipher;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.Okio;
import okio.Source;
import okio.Timeout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.EOFException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves how the client reads an answer: up to a size limit, and with a failure of its own for a bad body. */
class RelayAnswerTest {

    private static final String CIPHER_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private HttpServer server;
    private FoundryRelayClient client;
    private GuildConfig guild;
    private String baseUrl;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        String large = "{\"data\":\"" + "x".repeat(4000) + "\"}";
        answer("/known/api/status", 200, large, true);
        answer("/chunked/api/status", 200, large, false);
        answer("/small/api/status", 200, "{\"data\":\"ok\"}", false);
        answer("/html/api/status", 200, "<html><body>Welcome to nginx</body></html>", true);
        answer("/cut/api/status", 200, "{\"data\":{\"name\":\"Gob", true);
        answer("/file", 200, "b".repeat(4000), false);
        answer("/sized-file", 200, "b".repeat(4000), true);
        answer("/rows/api/status", 200, "{\"data\":[" + "1234567,".repeat(19_999) + "1]}", false);
        server.createContext("/short-file", exchange -> {
            exchange.sendResponseHeaders(200, 4000);
            exchange.getResponseBody().write(new byte[1000]);
            exchange.getResponseBody().flush();
            exchange.close();
        });
        answer("/refused/api/status", 500, "e".repeat(200_000), false);
        server.start();

        BotConfig config = mock(BotConfig.class);
        when(config.connectTimeoutMs()).thenReturn(5000L);
        when(config.readTimeoutMs()).thenReturn(5000L);
        KeyCipher cipher = new KeyCipher(CIPHER_KEY);
        client = new FoundryRelayClient();
        client.config = config;
        client.objectMapper = new ObjectMapper();
        client.keyCipher = cipher;
        client.init();

        baseUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = baseUrl;
        guild.storeApiKey(cipher, "key");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void aJsonAnswerAboveTheLimitStopsTheCall() {
        client.maxJsonBytes = 1000;

        RelayException known = assertThrows(RelayException.class, () -> client.getStatus(baseUrl + "/known"));
        assertTrue(known.isAnswerTooLarge(), known.getMessage());
        assertEquals(200, known.getHttpStatus());

        RelayException chunked = assertThrows(RelayException.class, () -> client.getStatus(baseUrl + "/chunked"));
        assertTrue(chunked.isAnswerTooLarge(), chunked.getMessage());
    }

    @Test
    void aBinaryAnswerAboveTheLimitStopsTheCall() {
        client.maxBinaryBytes = 1000;

        RelayException bytes = assertThrows(RelayException.class, () -> client.getRawBytes(guild, "/file", Map.of()));
        assertTrue(bytes.isAnswerTooLarge(), bytes.getMessage());
        RelayException raw = assertThrows(RelayException.class, () -> client.getRaw(guild, "/file", Map.of()));
        assertTrue(raw.isAnswerTooLarge(), raw.getMessage());
    }

    @Test
    void anAnswerAtTheLimitIsRead() {
        client.maxJsonBytes = "{\"data\":\"ok\"}".length();
        client.maxBinaryBytes = 4000;

        assertEquals("ok", client.getStatus(baseUrl + "/small").path("data").asText());
        assertEquals(4000, client.getRawBytes(guild, "/file", Map.of()).length);
    }

    /**
     * This test is arithmetic on measured factors. It does not fill a heap. It holds only for
     * an answer of a correct world: the tree of an answer of empty objects needs 31 times its
     * bytes, and no limit on bytes makes such an answer fit.
     */
    @Test
    void theAnswersOfTheLargestSizeThatFitTheHeapOfTheShippedContainer() {
        long mib = 1024 * 1024;
        // The container of the compose file has 512 MB, and the JVM gets 50 percent of it as heap.
        // A measurement gave 48 MiB as a safe value for the bot itself.
        long free = 256 * mib - 48 * mib;
        // An answer with no length is in the heap two times while the client joins its parts.
        long binary = 2 * FoundryRelayClient.MAX_BINARY_BYTES;
        // Measured for 16 MiB of scene walls: the tree needs 6.6 times the bytes of the answer.
        long json = 7 * FoundryRelayClient.MAX_JSON_BYTES;

        assertTrue(3 * binary <= free, "three binary answers at one time");
        assertTrue(json <= free, "one JSON answer");
        assertTrue(json + binary <= free, "one JSON answer and one binary answer at one time");
        assertTrue(2 * json > free, "two JSON answers of the largest size do not fit: this test must say so");
        assertEquals(FoundryRelayClient.MAX_JSON_BYTES, client.maxJsonBytes);
        assertEquals(FoundryRelayClient.MAX_BINARY_BYTES, client.maxBinaryBytes);
        // The decision for the release: the limits must not refuse a correct world.
        assertEquals(16 * mib, FoundryRelayClient.MAX_JSON_BYTES);
        assertEquals(25 * mib, FoundryRelayClient.MAX_BINARY_BYTES);
    }

    @Test
    void aBinaryAnswerThatGivesItsLengthIsReadToThatLength() {
        client.maxBinaryBytes = 4000;

        assertArrayEquals("b".repeat(4000).getBytes(StandardCharsets.UTF_8),
            client.getRawBytes(guild, "/sized-file", Map.of()));

        client.maxBinaryBytes = 3999;
        RelayException large = assertThrows(RelayException.class, () -> client.getRaw(guild, "/sized-file", Map.of()));
        assertTrue(large.isAnswerTooLarge(), large.getMessage());
    }

    @Test
    void aBinaryAnswerThatStopsBeforeItsLengthIsNotAResult() {
        RelayException cut = assertThrows(RelayException.class, () -> client.getRawBytes(guild, "/short-file", Map.of()));

        assertTrue(cut.isUnreadableAnswer(), cut.getMessage());
    }

    @Test
    void aBodyThatEndsBeforeItsLengthWithNoFailureOfTheConnectionStopsTheRead() {
        Buffer part = new Buffer().write(new byte[1000]);

        assertThrows(EOFException.class, () -> FoundryRelayClient.bounded(answerOf(part, 4000), 10_000));
    }

    @Test
    void aJsonAnswerThatGivesALengthAboveTheLimitIsNotRead() {
        client.maxJsonBytes = 1000;
        BufferedSource unread = Okio.buffer(new Source() {
            @Override
            public long read(Buffer sink, long byteCount) {
                throw new AssertionError("the bot read an answer that it must refuse by its length");
            }

            @Override
            public Timeout timeout() {
                return Timeout.NONE;
            }

            @Override
            public void close() {
            }
        });

        RelayException large = assertThrows(RelayException.class, () -> client.readJson(answerOf(unread, 1001)));

        assertTrue(large.isAnswerTooLarge(), large.getMessage());
    }

    /** A 200 answer with a body that gives {@code length} as its length. */
    private static Response answerOf(BufferedSource source, long length) {
        return new Response.Builder()
            .request(new Request.Builder().url("http://relay.test/").build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(ResponseBody.create(source, null, length))
            .build();
    }

    @Test
    void aJsonAnswerOfManyPartsIsReadToItsEnd() {
        client.maxJsonBytes = 200_000;

        assertEquals(20_000, client.getStatus(baseUrl + "/rows").path("data").size());
    }

    @Test
    void a2xxAnswerThatIsNotJsonIsNotAFailureToConnect() {
        for (String path : new String[] {"/html", "/cut"}) {
            RelayException failure = assertThrows(RelayException.class, () -> client.getStatus(baseUrl + path));

            assertTrue(failure.isUnreadableAnswer(), failure.getMessage());
            assertEquals(200, failure.getHttpStatus(), "status 0 means that the bot did not reach the relay");
        }
    }

    @Test
    void aRelayThatIsDownIsStillAFailureToConnect() {
        server.stop(0);

        RelayException failure = assertThrows(RelayException.class, () -> client.getStatus(baseUrl + "/small"));

        assertEquals(0, failure.getHttpStatus());
        assertFalse(failure.isUnreadableAnswer());
    }

    @Test
    void theBodyOfARefusalIsCut() {
        RelayException failure = assertThrows(RelayException.class, () -> client.getStatus(baseUrl + "/refused"));

        assertEquals(500, failure.getHttpStatus());
        assertFalse(failure.isAnswerTooLarge());
        assertEquals(FoundryRelayClient.MAX_ERROR_BYTES, failure.getMessage().length());
    }

    private void answer(String path, int status, String text, boolean withLength) {
        server.createContext(path, exchange -> {
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, withLength ? body.length : 0);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }
}
