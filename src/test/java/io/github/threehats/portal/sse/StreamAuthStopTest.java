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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that a refused key stops the stream, and that a world offline or a relay fault retries. */
class StreamAuthStopTest {

    private final List<Handler<Long>> timers = new ArrayList<>();
    private HttpClient client;
    private SseSubscriptionManager manager;
    private Runnable resets;

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = SseSubscriptionManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @SuppressWarnings("unchecked")
    private void subscribeWithStatus(int status) throws Exception {
        subscribeWithStatus(status, "refused");
    }

    @SuppressWarnings("unchecked")
    private void subscribeWithStatus(int status, String body) throws Exception {
        Vertx vertx = mock(Vertx.class);
        when(vertx.setTimer(anyLong(), any(Handler.class))).thenAnswer(inv -> {
            timers.add(inv.getArgument(1));
            return (long) timers.size();
        });
        client = mock(HttpClient.class);
        when(vertx.createHttpClient(any(HttpClientOptions.class))).thenReturn(client);

        HttpClientRequest request = mock(HttpClientRequest.class);
        HttpClientResponse response = mock(HttpClientResponse.class);
        when(client.request(any(RequestOptions.class))).thenReturn(Future.succeededFuture(request));
        when(request.putHeader(anyString(), anyString())).thenReturn(request);
        when(request.send()).thenReturn(Future.succeededFuture(response));
        when(response.statusCode()).thenReturn(status);
        when(response.request()).thenReturn(request);
        resets = () -> verify(request, times(1)).reset();
        when(response.handler(any())).thenAnswer(inv -> {
            ((Handler<Buffer>) inv.getArgument(0)).handle(Buffer.buffer(body));
            return response;
        });
        when(response.endHandler(any())).thenAnswer(inv -> {
            ((Handler<Void>) inv.getArgument(0)).handle(null);
            return response;
        });

        KeyCipher cipher = mock(KeyCipher.class);
        when(cipher.decrypt(any())).thenReturn("key");

        manager = new SseSubscriptionManager();
        set(manager, "vertx", vertx);
        set(manager, "keyCipher", cipher);

        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.relayUrl = "http://relay.local:3010";
        guild.clientId = "client-a";
        guild.chatChannelId = "123";
        manager.subscribe(guild);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aRefusedKeyStopsTheStream(int status) throws Exception {
        subscribeWithStatus(status);

        assertEquals(0, timers.size());
        verify(client, times(1)).request(any(RequestOptions.class));
    }

    /** A stopped stream must not hold its HTTP client until the next change of the settings. */
    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aRefusedKeyClosesTheClientOneTime(int status) throws Exception {
        subscribeWithStatus(status);
        verify(client, times(1)).close();

        manager.unsubscribe("900");
        verify(client, times(1)).close();
    }

    @Test
    void aBoundKeyGetsItsOwnText() throws Exception {
        List<String> lines = StreamLog.capture(() -> subscribeWithStatus(403,
            "{\"error\":\"This API key is bound to a Foundry user. The hooks, actor and scene streams carry\"}"));

        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("with a key that has no Foundry user"), lines.get(0));
        assertFalse(lines.get(0).contains("approve every scope"), lines.get(0));
    }

    @Test
    void aRefusedKeyGetsTheRepairText() throws Exception {
        List<String> lines = StreamLog.capture(() -> subscribeWithStatus(403, "Access denied"));

        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("approve every scope"), lines.get(0));
    }

    /** A relay that an admin chose can answer with a body of any size. The log gets only its start. */
    @Test
    void aLargeRefusalBodyIsCutAndDropped() throws Exception {
        List<String> lines = StreamLog.capture(() -> subscribeWithStatus(500, "x".repeat(100_000)));

        assertEquals(1, lines.size());
        assertTrue(lines.get(0).length() < SseSubscriptionManager.MAX_ERROR_BODY_BYTES + 200, lines.get(0));
        resets.run();
        assertEquals(1, timers.size());
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 500, 503})
    void aWorldOfflineOrARelayFaultRetries(int status) throws Exception {
        subscribeWithStatus(status);

        assertEquals(1, timers.size());
        timers.get(0).handle(0L);
        verify(client, times(2)).request(any(RequestOptions.class));
    }
}
