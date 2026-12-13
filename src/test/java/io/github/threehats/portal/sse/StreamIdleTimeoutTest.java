package io.github.threehats.portal.sse;

import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.KeyCipher;
import io.vertx.core.Future;
import io.vertx.core.Handler;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpClientRequest;
import io.vertx.core.http.HttpClientResponse;
import io.vertx.core.http.RequestOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that a stream with no event and no keepalive for 90 s connects again. */
class StreamIdleTimeoutTest {

    private record Timer(long delay, Handler<Long> handler) {}

    private final List<Timer> timers = new ArrayList<>();
    private long now = 1_000_000;
    private SseSubscriptionManager manager;
    private HttpClient client;
    private HttpClientRequest request;
    private HttpClientResponse response;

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
            timers.add(new Timer(inv.getArgument(0), inv.getArgument(1)));
            return (long) timers.size();
        });
        client = mock(HttpClient.class);
        when(vertx.createHttpClient(any(HttpClientOptions.class))).thenReturn(client);

        request = mock(HttpClientRequest.class);
        response = mock(HttpClientResponse.class);
        when(client.request(any(RequestOptions.class))).thenReturn(Future.succeededFuture(request));
        when(request.putHeader(anyString(), anyString())).thenReturn(request);
        when(request.send()).thenReturn(Future.succeededFuture(response));
        when(response.statusCode()).thenReturn(200);
        when(response.request()).thenReturn(request);

        KeyCipher cipher = mock(KeyCipher.class);
        when(cipher.decrypt(any())).thenReturn("key");

        manager = new SseSubscriptionManager();
        manager.jitter = delay -> delay;
        set(manager, "vertx", vertx);
        set(manager, "keyCipher", cipher);
        manager.clock = () -> now;

        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.relayUrl = "http://relay.local:3010";
        guild.clientId = "client-a";
        guild.chatChannelId = "123";
        manager.subscribe(guild);
    }

    private void fire(Timer timer) {
        now += timer.delay();
        timer.handler().handle(0L);
    }

    @Test
    void aSilentStreamConnectsAgainAfterTheIdleTimeout() {
        assertEquals(1, timers.size());
        assertEquals(SseSubscriptionManager.IDLE_TIMEOUT_MS, timers.get(0).delay());

        fire(timers.get(0));

        verify(request).reset();
        assertEquals(2, timers.size());
        assertEquals(5000, timers.get(1).delay());
        fire(timers.get(1));
        verify(client, times(2)).request(any(RequestOptions.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aKeepaliveKeepsTheStreamOpen() {
        ArgumentCaptor<Handler<Buffer>> data = ArgumentCaptor.forClass(Handler.class);
        verify(response).handler(data.capture());

        now += 60_000;
        data.getValue().handle(Buffer.buffer(": keepalive\n\n"));
        now += 30_000;
        timers.get(0).handler().handle(0L);

        verify(request, never()).reset();
        assertEquals(2, timers.size());
        assertEquals(60_000, timers.get(1).delay());
        verify(client, times(1)).request(any(RequestOptions.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theEndOfTheDroppedStreamDoesNotConnectTwice() {
        ArgumentCaptor<Handler<Void>> end = ArgumentCaptor.forClass(Handler.class);
        verify(response).endHandler(end.capture());
        Handler<Void> firstEnd = end.getValue();

        fire(timers.get(0));
        fire(timers.get(1));
        assertEquals(3, timers.size());
        firstEnd.handle(null);

        assertEquals(3, timers.size());
    }
}
