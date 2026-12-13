package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.KeyCipher;
import com.sun.net.httpserver.HttpServer;
import okhttp3.MediaType;
import okio.Buffer;
import okio.BufferedSink;
import okio.ForwardingSink;
import okio.Okio;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The upload is a raw body with the file's MIME type, and every other value is in the query. */
class BinaryUploadTest {

    private static final String CIPHER_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @TempDir
    Path dir;

    private HttpServer server;
    private FoundryMediaClient media;
    private GuildConfig guild;

    private final AtomicReference<String> contentType = new AtomicReference<>();
    private final AtomicReference<String> query = new AtomicReference<>();
    private final AtomicReference<byte[]> body = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/upload", exchange -> {
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            query.set(exchange.getRequestURI().getRawQuery());
            body.set(exchange.getRequestBody().readAllBytes());
            byte[] answer = "{\"success\":true,\"path\":\"discord-uploads/w/map.png\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();

        BotConfig config = mock(BotConfig.class);
        when(config.connectTimeoutMs()).thenReturn(5000L);
        when(config.readTimeoutMs()).thenReturn(5000L);
        KeyCipher cipher = new KeyCipher(CIPHER_KEY);
        FoundryRelayClient client = new FoundryRelayClient();
        client.config = config;
        client.objectMapper = new ObjectMapper();
        client.keyCipher = cipher;
        client.init();
        media = new FoundryMediaClient();
        media.client = client;

        guild = new GuildConfig();
        guild.guildId = "42";
        guild.clientId = "world-client";
        guild.relayUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        guild.storeApiKey(cipher, "relay-key");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void theUploadIsBinaryWithTheQueryFields() throws IOException {
        byte[] data = new byte[200_000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) i;
        Path file = Files.write(dir.resolve("map.part"), data);

        media.upload(guild, file, "image/png", "discord-uploads/w", "map-abc.png", data.length, "user-1");

        assertEquals("image/png", contentType.get());
        assertArrayEquals(data, body.get());
        Map<String, String> fields = parse(query.get());
        assertEquals("discord-uploads/w", fields.get("path"));
        assertEquals("map-abc.png", fields.get("filename"));
        assertEquals("data", fields.get("source"));
        assertEquals("image/png", fields.get("mimeType"));
        assertEquals("false", fields.get("overwrite"));
        assertEquals("user-1", fields.get("userId"));
        assertEquals("world-client", fields.get("clientId"));
        assertFalse(fields.containsKey("fileData"));
        assertFalse(new String(body.get(), StandardCharsets.ISO_8859_1).contains("fileData"));
    }

    @Test
    void theTimeoutGrowsWithTheFile() {
        assertEquals(Duration.ofSeconds(100), FoundryMediaClient.uploadTimeout(0));
        assertEquals(Duration.ofSeconds(103), FoundryMediaClient.uploadTimeout(1));
        assertEquals(Duration.ofSeconds(100 + 3 * 500), FoundryMediaClient.uploadTimeout(500L << 20));
    }

    @Test
    void theBodyWritesTheFileInChunks() throws IOException {
        int size = 5 * FoundryRelayClient.FileBody.CHUNK_BYTES + 123;
        byte[] data = new byte[size];
        for (int i = 0; i < size; i++) data[i] = (byte) (i * 7);
        Path file = Files.write(dir.resolve("big.part"), data);
        FoundryRelayClient.FileBody fileBody = new FoundryRelayClient.FileBody(file, MediaType.get("video/webm"));

        Buffer received = new Buffer();
        List<Long> writes = new ArrayList<>();
        BufferedSink sink = Okio.buffer(new ForwardingSink(received) {
            @Override
            public void write(Buffer source, long byteCount) throws IOException {
                writes.add(byteCount);
                super.write(source, byteCount);
            }
        });
        fileBody.writeTo(sink);
        sink.flush();

        assertEquals(size, fileBody.contentLength());
        assertEquals("video/webm", fileBody.contentType().toString());
        assertArrayEquals(data, received.readByteArray());
        assertTrue(writes.size() >= 6, "the body wrote " + writes.size() + " parts");
        for (long part : writes) {
            assertTrue(part <= FoundryRelayClient.FileBody.CHUNK_BYTES, "one part held " + part + " bytes");
        }
    }

    private static Map<String, String> parse(String raw) {
        Map<String, String> out = new HashMap<>();
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            out.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }
}
