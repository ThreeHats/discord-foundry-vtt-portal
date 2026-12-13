package io.github.threehats.portal.sse;

import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.KeyCipher;
import io.vertx.core.Future;
import io.vertx.core.Handler;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpClientRequest;
import io.vertx.core.http.HttpClientResponse;
import io.vertx.core.http.RequestOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves the delays between two tries of a stream that the relay does not open. */
class StreamReconnectTest {

    private final List<Long> delays = new ArrayList<>();
    private final List<Handler<Long>> timers = new ArrayList<>();
    private final SseSubscriptionManager manager = new SseSubscriptionManager();
    private int status = 404;

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = SseSubscriptionManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        Vertx vertx = mock(Vertx.class);
        when(vertx.setTimer(anyLong(), any(Handler.class))).thenAnswer(inv -> {
            delays.add(inv.getArgument(0));
            timers.add(inv.getArgument(1));
            return (long) timers.size();
        });
        HttpClient client = mock(HttpClient.class);
        when(vertx.createHttpClient(any(HttpClientOptions.class))).thenReturn(client);
        HttpClientRequest request = mock(HttpClientRequest.class);
        HttpClientResponse response = mock(HttpClientResponse.class);
        when(client.request(any(RequestOptions.class))).thenReturn(Future.succeededFuture(request));
        when(request.putHeader(anyString(), anyString())).thenReturn(request);
        when(request.send()).thenReturn(Future.succeededFuture(response));
        when(response.statusCode()).thenAnswer(inv -> status);
        when(response.request()).thenReturn(request);
        when(response.endHandler(any())).thenAnswer(inv -> {
            ((Handler<Void>) inv.getArgument(0)).handle(null);
            return response;
        });
        KeyCipher cipher = mock(KeyCipher.class);
        when(cipher.decrypt(any())).thenReturn("key");
        set(manager, "vertx", vertx);
        set(manager, "keyCipher", cipher);
    }

    private void subscribe() {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.relayUrl = "http://relay.local:3010";
        guild.clientId = "client-a";
        guild.chatChannelId = "123";
        manager.subscribe(guild);
    }

    /** Runs the timer of the last try, which makes the next try. */
    private void nextTry() {
        timers.get(timers.size() - 1).handle(0L);
    }

    @Test
    void aWorldThatStaysOfflineIsTriedEachMinute() {
        manager.jitter = delay -> delay;
        subscribe();
        for (int i = 0; i < 7; i++) nextTry();

        // A GM who starts the world must not wait longer than this for the streams.
        assertEquals(List.of(5000L, 10000L, 20000L, 40000L, 60000L, 60000L, 60000L, 60000L), delays);
    }

    @Test
    void aWorldThatStaysOfflineGetsOneWarningForItsState() throws Exception {
        manager.jitter = delay -> delay;
        List<String> lines = StreamLog.capture(() -> {
            subscribe();
            for (int i = 0; i < 7; i++) nextTry();
        });

        // Four lines for the first four tries, then one line that names the state, then none.
        assertEquals(5, lines.size(), lines.toString());
        assertTrue(lines.get(4).contains("the world is not connected") && lines.get(4).contains("each 60 seconds"),
            lines.get(4));
    }

    @Test
    void aRelayFaultBetweenTwoNotFoundAnswersStartsTheCountAgain() {
        manager.jitter = delay -> delay;
        subscribe();
        for (int i = 0; i < 3; i++) nextTry();
        status = 503;
        nextTry();
        status = 404;
        for (int i = 0; i < 3; i++) nextTry();

        assertEquals(List.of(5000L, 10000L, 20000L, 40000L, 60000L, 60000L, 60000L, 60000L), delays);
    }

    @Test
    void eachDelayGetsTheRandomPart() {
        manager.jitter = delay -> delay + 123;
        subscribe();
        nextTry();

        // The random part does not go into the next base delay.
        assertEquals(List.of(5123L, 10123L), delays);
    }

    @Test
    void theRandomPartIsAtMostAQuarterAndNotAlwaysTheSame() {
        long least = Long.MAX_VALUE;
        long most = 0;
        for (int i = 0; i < 500; i++) {
            long delay = manager.jitter.applyAsLong(4000);
            least = Math.min(least, delay);
            most = Math.max(most, delay);
        }
        assertTrue(least >= 4000 && most <= 5000, least + " to " + most);
        assertTrue(most - least > 100, least + " to " + most);
    }
}
