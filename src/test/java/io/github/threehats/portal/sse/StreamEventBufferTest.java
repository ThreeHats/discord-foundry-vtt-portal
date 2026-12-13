package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that an event that ends in an Error does not stay in the buffer of the stream. */
class StreamEventBufferTest {

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = SseSubscriptionManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anErrorInOneEventLeavesTheNextEventWhole() throws Exception {
        Vertx vertx = mock(Vertx.class);
        when(vertx.setTimer(anyLong(), any(Handler.class))).thenReturn(1L);
        HttpClient client = mock(HttpClient.class);
        when(vertx.createHttpClient(any(HttpClientOptions.class))).thenReturn(client);
        HttpClientRequest request = mock(HttpClientRequest.class);
        HttpClientResponse response = mock(HttpClientResponse.class);
        when(client.request(any(RequestOptions.class))).thenReturn(Future.succeededFuture(request));
        when(request.putHeader(anyString(), anyString())).thenReturn(request);
        when(request.send()).thenReturn(Future.succeededFuture(response));
        when(response.statusCode()).thenReturn(200);
        when(response.request()).thenReturn(request);
        KeyCipher cipher = mock(KeyCipher.class);
        when(cipher.decrypt(any())).thenReturn("key");

        ObjectMapper mapper = mock(ObjectMapper.class);
        when(mapper.readTree(anyString()))
            .thenThrow(new StackOverflowError())
            .thenReturn(new ObjectMapper().readTree("{}"));

        SseSubscriptionManager manager = new SseSubscriptionManager();
        set(manager, "vertx", vertx);
        set(manager, "keyCipher", cipher);
        set(manager, "objectMapper", mapper);

        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.relayUrl = "http://relay.local:3010";
        guild.clientId = "client-a";
        guild.chatChannelId = "123";
        manager.subscribe(guild);

        ArgumentCaptor<Handler<Buffer>> data = ArgumentCaptor.forClass(Handler.class);
        verify(response).handler(data.capture());

        assertThrows(StackOverflowError.class,
            () -> data.getValue().handle(Buffer.buffer("data: {\"bad\":1}\n\n")));
        data.getValue().handle(Buffer.buffer("data: {\"good\":2}\n\n"));

        ArgumentCaptor<String> raw = ArgumentCaptor.forClass(String.class);
        verify(mapper, times(2)).readTree(raw.capture());
        assertEquals("{\"good\":2}", raw.getAllValues().get(1));
    }
}
