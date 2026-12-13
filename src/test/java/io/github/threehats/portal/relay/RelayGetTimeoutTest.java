package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves that a GET with a time limit ends at the limit, not at the read timeout of the client. */
class RelayGetTimeoutTest {

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService serverThreads = Executors.newCachedThreadPool();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/dnd5e/get-actor-details", exchange -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        // A call that the server holds must not stop the answer to a different call.
        server.setExecutor(serverThreads);
        server.start();
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        server.stop(0);
        serverThreads.shutdownNow();
    }

    @Test
    void aGetInsideALimitForTheThreadEndsAtThatLimit() {
        FoundryRelayClient client = client();
        GuildConfig guild = guild();

        long start = System.nanoTime();
        RelayException e = assertThrows(RelayException.class, () -> FoundryRelayClient.withCallTimeout(
            Duration.ofMillis(300),
            () -> client.get(guild, "/dnd5e/get-actor-details", Map.of("actorUuid", "Actor.vex"))));
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertEquals(0, e.getHttpStatus());
        assertTrue(tookMs < 3000, "the call took " + tookMs + " ms");
        // This answer comes later than the limit of the block. A limit that stays on the
        // thread stops this call, and on a pooled thread it stops the calls of the next task.
        assertEquals("{}", client.get(guild, "/slow", Map.of()).toString(), "the limit ends with the block");
    }

    @Test
    void aLimitInsideALimitGivesTheOuterLimitBackAtItsEnd() {
        FoundryRelayClient client = client();
        GuildConfig guild = guild();

        long start = System.nanoTime();
        assertThrows(RelayException.class, () -> FoundryRelayClient.withCallTimeout(Duration.ofMillis(300), () -> {
            FoundryRelayClient.withCallTimeout(Duration.ofSeconds(6), () -> "inner");
            return client.get(guild, "/dnd5e/get-actor-details", Map.of());
        }));
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue(tookMs < 3000, "the call took " + tookMs + " ms");
    }

    @Test
    void aCallWithALimitDoesNotWaitForTheKeyReadOfTheRefusalCheck() {
        server.createContext("/key", exchange -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        answerAtOnce("/users");
        FoundryRelayClient client = client();
        FoundryCoreClient core = new FoundryCoreClient();
        core.client = client;
        BoundKeys keys = new BoundKeys();
        keys.core = core;
        keys.start();
        client.boundKeys = keys;
        GuildConfig guild = guild();
        guild.guildId = "9";

        try {
            long start = System.nanoTime();
            assertEquals("{}", client.get(guild, "/users", Map.of(), Duration.ofMillis(1500)).toString());
            assertEquals("{}", FoundryRelayClient.withCallTimeout(Duration.ofMillis(1500),
                () -> client.get(guild, "/users", Map.of())).toString());
            long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertTrue(tookMs < 1500, "the two calls took " + tookMs + " ms");
        } finally {
            keys.stop();
        }
    }

    @Test
    void aKeyReadWithALimitEndsAtThatLimit() {
        server.createContext("/key", exchange -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        FoundryCoreClient core = new FoundryCoreClient();
        core.client = client();
        GuildConfig guild = guild();

        long start = System.nanoTime();
        RelayException e = assertThrows(RelayException.class, () -> core.getKeyInfo(guild, Duration.ofMillis(300)));
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertEquals(0, e.getHttpStatus());
        assertTrue(tookMs < 3000, "the key read took " + tookMs + " ms");
    }

    private void answerAtOnce(String path) {
        server.createContext(path, exchange -> {
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }

    private FoundryRelayClient client() {
        BotConfig config = mock(BotConfig.class);
        when(config.connectTimeoutMs()).thenReturn(5000L);
        when(config.readTimeoutMs()).thenReturn(8000L);
        FoundryRelayClient client = new FoundryRelayClient();
        client.config = config;
        client.objectMapper = new ObjectMapper();
        client.init();
        return client;
    }

    private GuildConfig guild() {
        GuildConfig guild = mock(GuildConfig.class);
        when(guild.apiKey(any())).thenReturn("key");
        guild.relayUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        return guild;
    }

    @Test
    void theCallEndsAtItsLimit() {
        BotConfig config = mock(BotConfig.class);
        when(config.connectTimeoutMs()).thenReturn(5000L);
        when(config.readTimeoutMs()).thenReturn(8000L);
        FoundryRelayClient client = new FoundryRelayClient();
        client.config = config;
        client.objectMapper = new ObjectMapper();
        client.init();
        GuildConfig guild = mock(GuildConfig.class);
        when(guild.apiKey(any())).thenReturn("key");
        guild.relayUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();

        long start = System.nanoTime();
        RelayException e = assertThrows(RelayException.class, () -> client.get(guild, "/dnd5e/get-actor-details",
            Map.of("actorUuid", "Actor.vex"), Duration.ofMillis(300)));
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertEquals(0, e.getHttpStatus());
        assertTrue(tookMs < 3000, "the call took " + tookMs + " ms");
    }
}
