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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves how the stream reader joins the network chunks of one event. */
class StreamChunkTest {

    private final List<Handler<Long>> timers = new ArrayList<>();
    private final List<String> parsed = new ArrayList<>();
    private HttpClientRequest request;
    private Handler<Buffer> data;

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = SseSubscriptionManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void openAStream() throws Exception {
        Vertx vertx = mock(Vertx.class);
        when(vertx.setTimer(anyLong(), any(Handler.class))).thenAnswer(inv -> {
            timers.add(inv.getArgument(1));
            return (long) timers.size();
        });
        HttpClient client = mock(HttpClient.class);
        when(vertx.createHttpClient(any(HttpClientOptions.class))).thenReturn(client);
        request = mock(HttpClientRequest.class);
        HttpClientResponse response = mock(HttpClientResponse.class);
        when(client.request(any(RequestOptions.class))).thenReturn(Future.succeededFuture(request));
        when(request.putHeader(anyString(), anyString())).thenReturn(request);
        when(request.send()).thenReturn(Future.succeededFuture(response));
        when(response.statusCode()).thenReturn(200);
        when(response.request()).thenReturn(request);
        KeyCipher cipher = mock(KeyCipher.class);
        when(cipher.decrypt(any())).thenReturn("key");

        ObjectMapper mapper = spy(new ObjectMapper());
        when(mapper.readTree(anyString())).thenAnswer(inv -> {
            parsed.add(inv.getArgument(0));
            return inv.callRealMethod();
        });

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

        ArgumentCaptor<Handler<Buffer>> handler = ArgumentCaptor.forClass(Handler.class);
        verify(response).handler(handler.capture());
        data = handler.getValue();
    }

    @Test
    void aCharacterThatTwoChunksSplitArrivesWhole() {
        String json = "{\"content\":\"café 龍\"}";
        byte[] frame = ("event: other\ndata: " + json + "\n\n").getBytes(StandardCharsets.UTF_8);

        // Each cut point, thus also each cut inside the two bytes of "é" and the three of "龍".
        for (int cut = 1; cut < frame.length; cut++) {
            parsed.clear();
            data.handle(Buffer.buffer(Arrays.copyOfRange(frame, 0, cut)));
            data.handle(Buffer.buffer(Arrays.copyOfRange(frame, cut, frame.length)));
            assertEquals(List.of(json), parsed, "cut at byte " + cut);
        }
    }

    @Test
    void aFrameWithCarriageReturnsGivesTheSameEvent() {
        data.handle(Buffer.buffer("event: other\r\ndata: {\"a\":1}\r\n\r\n"));

        assertEquals(List.of("{\"a\":1}"), parsed);
    }

    /** The relay refuses a stream at its connection limit with an error event inside a 200 answer. */
    @Test
    void anErrorEventOfTheRelayGoesToTheLog() throws Exception {
        List<String> lines = StreamLog.capture(() -> data.handle(Buffer.buffer(
            "event: error\ndata: {\"error\":\"Too many SSE connections\"}\n\n")));

        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("Too many SSE connections"), lines.get(0));
        assertTrue(lines.get(0).contains("900"), lines.get(0));
    }

    /** All guilds share the heap, thus one relay must not fill it with a line that never ends. */
    @Test
    void aLineAboveTheLimitIsSkippedAndTheStreamStays() throws Exception {
        int timersBefore = timers.size();
        Buffer part = Buffer.buffer("x".repeat(SseSubscriptionManager.MAX_EVENT_BYTES / 2 + 1));

        List<String> lines = StreamLog.capture(() -> {
            data.handle(Buffer.buffer("event: other\ndata: "));
            data.handle(part);
            data.handle(part);
            // More bytes and more lines of the same event give no second line in the log.
            data.handle(part);
            data.handle(Buffer.buffer("\r\ndata: {\"lost\":1}\r\n\r\n"));
        });

        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).contains("a line above 1024 KB") && lines.get(0).contains("900"), lines.get(0));
        assertEquals(List.of(), parsed);

        // The relay keeps no history, thus the events after the large one must still arrive.
        data.handle(Buffer.buffer("event: other\ndata: {\"a\":1}\n\n"));
        assertEquals(List.of("{\"a\":1}"), parsed);
        verify(request, never()).reset();
        assertEquals(timersBefore, timers.size(), "no reconnect");
    }

    @Test
    void anEventOfManyLinesAboveTheLimitIsSkippedAndTheStreamStays() throws Exception {
        Buffer line = Buffer.buffer("data: " + "x".repeat(SseSubscriptionManager.MAX_EVENT_BYTES / 4) + "\n");

        List<String> lines = StreamLog.capture(() -> {
            for (int i = 0; i < 6; i++) data.handle(line);
            data.handle(Buffer.buffer("\n"));
        });

        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).contains("an event above 1024 KB"), lines.get(0));
        assertEquals(List.of(), parsed);

        data.handle(Buffer.buffer("data: {\"a\":1}\n\n"));
        assertEquals(List.of("{\"a\":1}"), parsed);
        verify(request, never()).reset();
    }

    private static List<String> events(String... chunks) {
        List<String> events = new ArrayList<>();
        SseSubscriptionManager.FrameParser parser =
            new SseSubscriptionManager.FrameParser((type, raw) -> events.add(type + "|" + raw), what -> {});
        for (String chunk : chunks) parser.feed(chunk.getBytes(StandardCharsets.UTF_8));
        return events;
    }

    @Test
    void anEventWithNoDataDoesNotGiveItsTypeToTheNextEvent() {
        assertEquals(List.of("message|{\"a\":1}"), events("event: ping\n\n", "data: {\"a\":1}\n\n"));
        assertEquals(List.of("message|2"), events("event: ping\ndata:\n\n", "data: 2\n\n"));
    }

    @Test
    void aCommentLineIsNotPartOfAnEvent() {
        assertEquals(List.of("roll|1"), events(": keepalive\n\n", "event: roll\n: comment\ndata: 1\n\n"));
        // A comment is not data. The empty line after it ends an event with no data, and the type goes with it.
        assertEquals(List.of("message|1"), events("event: roll\n: keepalive\n\n", "data: 1\n\n"));
    }

    /** The parser alone: the bytes of an event that it skips do not stay in memory. */
    @Test
    void theParserKeepsNoByteOfAnEventThatItSkips() throws Exception {
        List<String> events = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        SseSubscriptionManager.FrameParser parser =
            new SseSubscriptionManager.FrameParser((type, raw) -> events.add(type + "|" + raw), skipped::add);
        byte[] part = "x".repeat(SseSubscriptionManager.MAX_EVENT_BYTES / 2 + 1).getBytes(StandardCharsets.UTF_8);

        parser.feed("event: big\ndata: ".getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < 4; i++) parser.feed(part);

        Field held = SseSubscriptionManager.FrameParser.class.getDeclaredField("partialLine");
        held.setAccessible(true);
        assertEquals(0, ((java.io.ByteArrayOutputStream) held.get(parser)).size());

        parser.feed("\n\ndata: 2\n\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of("a line"), skipped);
        // The type of the event that the parser skipped does not go to the next event.
        assertEquals(List.of("message|2"), events);
    }

    @Test
    void anEventBelowTheLimitArrives() {
        String json = "{\"content\":\"" + "x".repeat(SseSubscriptionManager.MAX_EVENT_BYTES / 2) + "\"}";

        data.handle(Buffer.buffer("data: " + json + "\n\n"));

        assertEquals(List.of(json), parsed);
    }

    @Test
    void theDataLinesOfOneEventJoinWithALineBreak() {
        data.handle(Buffer.buffer("data: {\"a\":\ndata: 1}\n\n"));

        assertEquals(List.of("{\"a\":\n1}"), parsed);
    }
}
