package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The time limit of a relay read that comes before the first answer to an interaction. */
class FirstAnswerReadTest {

    @Test
    void aReadInTimeGivesItsAnswer() {
        assertEquals(List.of("a"), FirstAnswerRead.of(2000).orElse("900", () -> List.of("a"), List.of()));
    }

    @Test
    void aLateReadGivesTheFallbackAndTheCallerDoesNotWaitForIt() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);

        long start = System.nanoTime();
        List<String> answer = FirstAnswerRead.of(50).orElse("900", () -> {
            await(release);
            done.countDown();
            return List.of("late");
        }, List.of());
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertEquals(List.of(), answer);
        assertTrue(waited < 1500, "the caller waited " + waited + " ms");
        release.countDown();
        assertTrue(done.await(2, TimeUnit.SECONDS), "the late read continues, thus a store gets the list");
    }

    @Test
    void aReadThatFailsOrGivesNothingGivesTheFallback() {
        FirstAnswerRead reader = FirstAnswerRead.of(2000);

        assertEquals(List.of("x"), reader.<List<String>>orElse("900", () -> {
            throw new IllegalStateException("relay down");
        }, List.of("x")));
        assertEquals(List.of("x"), reader.<List<String>>orElse("900", () -> null, List.of("x")));
    }

    @Test
    void aGuildAtItsLimitGetsTheFallbackAndAnotherGuildStillReads() throws Exception {
        FirstAnswerRead reader = FirstAnswerRead.of(100);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        Supplier<String> slow = () -> {
            started.incrementAndGet();
            await(release);
            return "slow";
        };
        for (int i = 0; i < FirstAnswerRead.READS_PER_GUILD; i++) {
            assertEquals("fallback", reader.orElse("guild-a", slow, "fallback"));
        }

        assertEquals("fallback", reader.orElse("guild-a", slow, "fallback"));
        assertEquals(FirstAnswerRead.READS_PER_GUILD, started.get(), "a read above the limit does not start");
        assertEquals("fast", reader.orElse("guild-b", () -> "fast", "fallback"));

        release.countDown();
        assertEquals("fast", eventually(() -> reader.orElse("guild-a", () -> "fast", "fallback"), "fast"),
            "a read that ends gives its place back");
    }

    @Test
    void aFullQueueGivesTheFallbackAtOnceAndStartsNoRead() {
        FirstAnswerRead reader = FirstAnswerRead.of(20);
        CountDownLatch release = new CountDownLatch(1);
        int places = FirstAnswerRead.READ_THREADS + FirstAnswerRead.WAITING_READS;
        for (int i = 0; i < places; i++) {
            reader.orElse("guild-" + i, () -> {
                await(release);
                return "slow";
            }, "fallback");
        }
        AtomicInteger started = new AtomicInteger();

        long start = System.nanoTime();
        String answer = FirstAnswerRead.of(2000).orElse("other", () -> "fast", "fallback");
        assertEquals("fast", answer, "each reader has its own threads in a test");
        for (int i = 0; i < FirstAnswerRead.READS_PER_GUILD; i++) {
            answer = reader.orElse("guild-late", () -> {
                started.incrementAndGet();
                return "fast";
            }, "fallback");
            assertEquals("fallback", answer);
        }
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertEquals(places, ((ThreadPoolExecutor) reader.readers).getQueue().size()
            + ((ThreadPoolExecutor) reader.readers).getActiveCount());
        release.countDown();
        assertEquals("fast", eventually(() -> reader.orElse("guild-late", () -> "fast", "fallback"), "fast"),
            "a read that did not start leaves no count for its guild");
        assertEquals(0, started.get());
        assertTrue(waited < 1500, "the caller waited " + waited + " ms");
    }

    @Test
    void aReaderThatStoppedGivesTheFallback() {
        FirstAnswerRead reader = FirstAnswerRead.of(2000);
        reader.stop();

        assertEquals("fallback", reader.orElse("900", () -> "fast", "fallback"));
    }

    @Test
    void aReadOfARelayThatDoesNotAnswerEndsAtTheCallTimeout() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/scene", exchange -> await(hold));
        server.start();
        try {
            BotConfig config = mock(BotConfig.class);
            when(config.connectTimeoutMs()).thenReturn(5000L);
            when(config.readTimeoutMs()).thenReturn(8000L);
            FoundryRelayClient client = relayClient(config);
            GuildConfig guild = mock(GuildConfig.class);
            when(guild.apiKey(any())).thenReturn("key");
            guild.relayUrl = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
            FirstAnswerRead reader = FirstAnswerRead.of(50);
            reader.callTimeout = Duration.ofMillis(300);
            CountDownLatch ended = new CountDownLatch(1);

            String answer = reader.orElse("900", () -> {
                try {
                    return client.get(guild, "/scene", Map.of()).toString();
                } finally {
                    ended.countDown();
                }
            }, "fallback");

            assertEquals("fallback", answer);
            assertTrue(ended.await(3, TimeUnit.SECONDS), "the thread is free before the read timeout of 8 seconds");
        } finally {
            hold.countDown();
            server.stop(0);
        }
    }

    /** A relay client outside a container. Its fields and its start method are not public. */
    private static FoundryRelayClient relayClient(BotConfig config) throws Exception {
        FoundryRelayClient client = new FoundryRelayClient();
        Field configField = FoundryRelayClient.class.getDeclaredField("config");
        configField.setAccessible(true);
        configField.set(client, config);
        Field mapper = FoundryRelayClient.class.getDeclaredField("objectMapper");
        mapper.setAccessible(true);
        mapper.set(client, new ObjectMapper());
        Method init = FoundryRelayClient.class.getDeclaredMethod("init");
        init.setAccessible(true);
        init.invoke(client);
        return client;
    }

    /** The first answer that is equal to {@code wanted}, or the last answer after 2 seconds. */
    private static String eventually(Supplier<String> read, String wanted) {
        String answer = read.get();
        for (int i = 0; i < 40 && !wanted.equals(answer); i++) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            answer = read.get();
        }
        return answer;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
