package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.KeyCipher;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import okhttp3.*;
import okio.Buffer;
import okio.BufferedSink;
import okio.BufferedSource;

import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Sends the HTTP calls to the relay. A keyed call carries the relay URL, the client id and the
 * key of the guild. A status other than 2xx becomes a {@link RelayException}. The endpoint
 * clients use this class and add no transport of their own. The client sends no call to the
 * world of a guild whose key has a user binding.
 */
@ApplicationScoped
public class FoundryRelayClient {

    @Inject FoundryServers servers = FoundryServers.UNRESTRICTED;
    @Inject
    BotConfig config;

    @Inject
    ObjectMapper objectMapper;

    @Inject
    KeyCipher keyCipher;

    @Inject
    Event<ScopeDenied> scopeDenials;

    @Inject
    BoundKeys boundKeys;

    private OkHttpClient httpClient;

    /** The limit of {@link #withCallTimeout} for the GET calls of the thread, or no value. */
    private static final ThreadLocal<Duration> CALL_TIMEOUT = new ThreadLocal<>();

    static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    /** The relay sends this text with a 403 when the key has no scope for the route. */
    static final String MISSING_SCOPE_TEXT = "lacks required scope";

    /** The relay sends this text with a 400 when the key has no scope for a conditional parameter. */
    static final Pattern MISSING_CONDITIONAL_SCOPE_TEXT = Pattern.compile("[a-z0-9-]+:[a-z0-9-]+ scope is required");

    /**
     * The most bytes that the bot reads of a JSON answer. A larger answer stops the call.
     *
     * <p>The limit must not refuse a correct world. The scene list holds each scene in full,
     * and that of a world with a bought adventure can be 13 MiB.
     *
     * <p>The limit does not bound the heap that one answer needs. It counts bytes, and the
     * tree of an answer needs from 1 to 31 times its bytes: 1 for long texts, 7 for the walls
     * of a scene, 31 for empty objects. A heap of 256 MiB, of which the bot uses 48 MiB,
     * holds the tree of one scene list of the largest size, not of two. Nothing limits the
     * number of answers at one time. A relay that sends many small values up to the limit
     * can thus fill the heap.
     */
    static final long MAX_JSON_BYTES = 16L * 1024 * 1024;

    /**
     * The most bytes that the bot reads of a binary answer. The image of a large scene is a
     * PNG of 15 MiB or more. A Discord server with no boost accepts a file of 10 MiB, and a
     * server with boosts accepts a larger file.
     *
     * <p>The limit bounds the heap of one binary answer, at two times the limit for an answer
     * with no length. It does not bound the number of answers at one time.
     */
    static final long MAX_BINARY_BYTES = 25L * 1024 * 1024;

    /** The most bytes that the bot reads of an answer with a status other than 2xx. */
    static final long MAX_ERROR_BYTES = 64L * 1024;

    long maxJsonBytes = MAX_JSON_BYTES;
    long maxBinaryBytes = MAX_BINARY_BYTES;

    /** Checked in order, so "data" wins when an endpoint sends both. */
    private static final List<String> ENVELOPE_KEYS = List.of("data", "clients", "encounters");

    @PostConstruct
    void init() {
        httpClient = new OkHttpClient.Builder()
            .connectTimeout(config.connectTimeoutMs(), TimeUnit.MILLISECONDS)
            .readTimeout(config.readTimeoutMs(), TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build();
    }

    private static String normalizeUrl(String url) {
        if (url == null || url.isBlank()) throw new RelayException("The relay URL is empty");
        if (!url.contains("://")) throw new RelayException("The relay URL has no scheme");
        return url;
    }

    /**
     * Encodes one value for use as one segment of a relay path.
     *
     * <p>Each character that is not a letter, a digit or one of {@code - _ . *} becomes a
     * percent sequence, a space included. Thus a value cannot add a path segment or a query
     * string of its own. Each caller that puts a value in a path uses this method.
     */
    public static String pathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String apiKey(GuildConfig guild) {
        try {
            return guild.apiKey(keyCipher);
        } catch (IllegalStateException e) {
            throw new RelayException(e.getMessage(), e);
        }
    }

    private static HttpUrl.Builder parseUrl(String url) {
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) throw new RelayException("Invalid relay URL: " + url);
        return parsed.newBuilder();
    }

    public JsonNode get(GuildConfig guild, String path, Map<String, String> queryParams) {
        Duration limit = CALL_TIMEOUT.get();
        if (limit != null) return get(guild, path, queryParams, limit);
        return execute(httpClient, guild, request("GET", guild, path, queryParams, null), this::readJson);
    }

    /**
     * Runs {@code reads} with a time limit for each GET of this thread that names no limit of
     * its own. It is for a read that goes through a feed or an endpoint client, which have no
     * parameter for the limit. A call that is not a GET keeps the timeouts of the normal client.
     */
    public static <T> T withCallTimeout(Duration timeout, Supplier<T> reads) {
        Duration before = CALL_TIMEOUT.get();
        CALL_TIMEOUT.set(timeout);
        try {
            return reads.get();
        } finally {
            if (before == null) {
                CALL_TIMEOUT.remove();
            } else {
                CALL_TIMEOUT.set(before);
            }
        }
    }

    /**
     * A GET that ends after {@code timeout}, from the connect to the last byte of the answer.
     * It is for a read that many callers wait on together, where the read timeout of the
     * normal client is too long. Without the limit, a relay that accepts the connection and
     * sends nothing holds the thread for the read timeout.
     */
    public JsonNode get(GuildConfig guild, String path, Map<String, String> queryParams, Duration timeout) {
        OkHttpClient quick = httpClient.newBuilder().callTimeout(timeout).build();
        return execute(quick, guild, request("GET", guild, path, queryParams, null), this::readJson);
    }

    /**
     * A keyed GET with no {@code clientId}, for a call about the account or the key and not
     * one world. The relay refuses a call that names a world that is offline, so a call such
     * as {@code /clients} must not name one.
     */
    public JsonNode getWithoutWorld(GuildConfig guild, String path) {
        return execute(httpClient, guild, requestWithoutWorld(guild, path), this::readJson);
    }

    /**
     * Like {@link #getWithoutWorld(GuildConfig, String)}, but the call ends after
     * {@code timeout}, from the connect to the last byte of the answer.
     */
    public JsonNode getWithoutWorld(GuildConfig guild, String path, Duration timeout) {
        OkHttpClient quick = httpClient.newBuilder().callTimeout(timeout).build();
        return execute(quick, guild, requestWithoutWorld(guild, path), this::readJson);
    }

    private Request requestWithoutWorld(GuildConfig guild, String path) {
        return new Request.Builder()
            .url(parseUrl(normalizeUrl(guild.relayUrl) + path).build())
            .header("x-api-key", apiKey(guild))
            .get()
            .build();
    }

    public JsonNode post(GuildConfig guild, String path, Map<String, Object> body) {
        return post(guild, path, body, null);
    }

    public JsonNode post(GuildConfig guild, String path, Map<String, Object> body, Map<String, String> queryParams) {
        return execute(httpClient, guild, request("POST", guild, path, queryParams, json(body)), this::readJson);
    }

    public JsonNode put(GuildConfig guild, String path, Map<String, Object> body, Map<String, String> queryParams) {
        return execute(httpClient, guild, request("PUT", guild, path, queryParams, json(body)), this::readJson);
    }

    public JsonNode patch(GuildConfig guild, String path, Map<String, Object> body, Map<String, String> queryParams) {
        return execute(httpClient, guild, request("PATCH", guild, path, queryParams, json(body)), this::readJson);
    }

    public JsonNode delete(GuildConfig guild, String path, Map<String, Object> body, Map<String, String> queryParams) {
        return execute(httpClient, guild, request("DELETE", guild, path, queryParams, json(body)), this::readJson);
    }

    public byte[] getRawBytes(GuildConfig guild, String path, Map<String, String> queryParams) {
        return execute(httpClient, guild, request("GET", guild, path, queryParams, null),
            r -> bounded(r, maxBinaryBytes));
    }

    /**
     * A raw answer with its headers.
     *
     * @param bytes   the body
     * @param headers the response headers
     */
    public record RawAnswer(byte[] bytes, Headers headers) {}

    /** Like {@link #getRawBytes}, but also gives the response headers. */
    public RawAnswer getRaw(GuildConfig guild, String path, Map<String, String> queryParams) {
        return execute(httpClient, guild, request("GET", guild, path, queryParams, null),
            r -> new RawAnswer(bounded(r, maxBinaryBytes), r.headers()));
    }

    /**
     * Sends a file as the raw request body, with the file's MIME type as the content type.
     *
     * <p>The body streams from the file, thus the heap never holds the whole file.
     *
     * @param timeout the time that the call can take, from the connect to the last byte of
     *                the answer. It replaces the read timeout of the normal client.
     */
    public JsonNode postFile(GuildConfig guild, String path, Path file, String mimeType,
                             Map<String, String> queryParams, Duration timeout) {
        OkHttpClient slow = httpClient.newBuilder()
            .readTimeout(timeout)
            .writeTimeout(timeout)
            .callTimeout(timeout)
            .build();
        return execute(slow, guild,
            request("POST", guild, path, queryParams, new FileBody(file, MediaType.parse(mimeType))), this::readJson);
    }

    /**
     * Builds a keyed relay call: the guild's relay URL, its {@code clientId} and its {@code x-api-key}.
     *
     * <p>Each call to a world goes through this method, thus the refusal of a key with a user
     * binding is here. The relay replaces the {@code userId} of such a call with the bound
     * user, and the call would run with the authority of that user and not of the caller. The
     * calls about the key and the pairing do not go through this method: the bot needs them
     * to learn of the binding and to replace the key.
     *
     * <p>The refusal check does not wait for the relay, thus a time limit of the caller starts
     * with the call itself. Only a test that builds the client by hand has no {@code boundKeys}.
     *
     * @throws RelayException when the key of the guild has a user binding. The call is not sent.
     */
    private Request request(String method, GuildConfig guild, String path,
                            Map<String, String> queryParams, RequestBody body) {
        if (!servers.permits(guild)) {
            throw new RelayException("This Foundry server is unavailable or not allowed.", 403, true);
        }
        if (boundKeys != null && boundKeys.refuses(guild)) {
            throw RelayException.keyBound(Texts.KEY_BOUND);
        }
        HttpUrl.Builder url = parseUrl(normalizeUrl(guild.relayUrl) + path);
        if (guild.clientId != null && !guild.clientId.isBlank()) {
            url.addQueryParameter("clientId", guild.clientId);
        }
        if (queryParams != null) {
            queryParams.forEach(url::addQueryParameter);
        }
        return new Request.Builder()
            .url(url.build())
            .header("x-api-key", apiKey(guild))
            .method(method, body)
            .build();
    }

    /** Builds a relay call that needs no key. */
    private static Request unkeyedRequest(String method, String relayUrl, String path, RequestBody body) {
        return new Request.Builder()
            .url(parseUrl(normalizeUrl(relayUrl) + path).build())
            .method(method, body)
            .build();
    }

    private RequestBody json(Object body) {
        try {
            return RequestBody.create(objectMapper.writeValueAsString(body), JSON);
        } catch (IOException e) {
            throw new RelayException("Failed to serialize the request body", e);
        }
    }

    /** A request body that writes a file in parts of {@value #CHUNK_BYTES} bytes. */
    static final class FileBody extends RequestBody {

        static final int CHUNK_BYTES = 64 * 1024;

        private final Path file;
        private final MediaType type;

        FileBody(Path file, MediaType type) {
            this.file = file;
            this.type = type;
        }

        @Override
        public MediaType contentType() {
            return type;
        }

        @Override
        public long contentLength() throws IOException {
            return Files.size(file);
        }

        @Override
        public void writeTo(BufferedSink sink) throws IOException {
            byte[] chunk = new byte[CHUNK_BYTES];
            try (InputStream in = Files.newInputStream(file)) {
                int read;
                while ((read = in.read(chunk)) != -1) {
                    sink.write(chunk, 0, read);
                    sink.flush();
                }
            }
        }
    }

    /** Reads the public status of a relay: {@code GET /api/status}. It needs no key. */
    public JsonNode getStatus(String relayUrl) {
        return execute(httpClient, null, unkeyedRequest("GET", relayUrl, "/api/status", null), this::readJson);
    }

    /** Times one {@code GET /api/health} to the relay, in milliseconds. It needs no key. */
    public long healthRoundTrip(String relayUrl) {
        Request request = unkeyedRequest("GET", relayUrl, "/api/health", null);
        long start = System.nanoTime();
        execute(httpClient, null, request, this::readJson);
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    public JsonNode requestKey(String relayUrl, Map<String, Object> body) {
        return execute(httpClient, null, unkeyedRequest("POST", relayUrl, "/auth/key-request", json(body)), this::readJson);
    }

    public JsonNode pollKeyStatus(String relayUrl, String code) {
        return execute(httpClient, null,
            unkeyedRequest("GET", relayUrl, "/auth/key-request/" + pathSegment(code) + "/status", null), this::readJson);
    }

    /**
     * Deletes a key at its relay: {@code DELETE /key} with that key. A key that the relay
     * does not know any more (401 or 404) counts as deleted.
     */
    public void revokeKey(String relayUrl, String apiKey) {
        Request request = new Request.Builder()
            .url(parseUrl(normalizeUrl(relayUrl) + "/key").build())
            .header("x-api-key", apiKey)
            .delete()
            .build();
        try {
            execute(httpClient, null, request, this::readJson);
        } catch (RelayException e) {
            if (e.getHttpStatus() != 401 && e.getHttpStatus() != 404) throw e;
        }
    }

    /** Asks for a new read of the key scopes when the relay refused a call for a missing scope. */
    private void reportScopeDenial(GuildConfig guild, RelayException failure) {
        String message = failure.getMessage();
        if (message == null) return;
        boolean missingScope = failure.getHttpStatus() == 403 && message.contains(MISSING_SCOPE_TEXT);
        boolean missingConditionalScope = failure.getHttpStatus() == 400
            && MISSING_CONDITIONAL_SCOPE_TEXT.matcher(message).find();
        if (!missingScope && !missingConditionalScope) return;
        if (scopeDenials != null && guild != null && guild.guildId != null) {
            scopeDenials.fireAsync(new ScopeDenied(guild.guildId));
        }
    }

    /** Reads one successful answer. */
    @FunctionalInterface
    private interface BodyReader<T> {
        T read(Response response) throws IOException;
    }

    /**
     * Sends one relay call. A status other than 2xx becomes a {@link RelayException}, and a
     * refusal for a missing key scope on a keyed call asks for a new read of the key scopes.
     * A 2xx answer with a body that the reader cannot read becomes a failure with that status.
     *
     * @param guild the guild of a keyed call, or {@code null} for a call that needs no key
     */
    private <T> T execute(OkHttpClient client, GuildConfig guild, Request request, BodyReader<T> reader) {
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                RelayException failure = statusFailure(errorText(response), response.code());
                reportScopeDenial(guild, failure);
                throw failure;
            }
            try {
                return reader.read(response);
            } catch (IOException e) {
                // The relay accepted the call, thus this is not a failure to connect. A reader
                // who gets "could not reach the relay" runs a write again.
                throw RelayException.unreadableAnswer(response.code(), e);
            }
        } catch (IOException e) {
            throw new RelayException("Failed to connect to the relay: " + e.getMessage(), e);
        }
    }

    /**
     * Reads a JSON answer, up to the limit. The parser reads from the connection, thus the
     * heap holds the tree and not also the bytes of the answer. The tree can be much larger
     * than the bytes: see {@link #MAX_JSON_BYTES}.
     *
     * @throws RelayException when the body is larger than the limit. The rest stays unread.
     */
    JsonNode readJson(Response response) throws IOException {
        ResponseBody body = response.body();
        // An answer that gives a length above the limit stops before the bot reads one byte of it.
        if (body.contentLength() > maxJsonBytes) {
            throw RelayException.answerTooLarge(response.code(), maxJsonBytes);
        }
        return objectMapper.readTree(new BoundedStream(body.byteStream(), response.code(), maxJsonBytes));
    }

    /** A stream that stops the call when the body has more bytes than a limit. */
    private static final class BoundedStream extends FilterInputStream {

        private final int status;
        private final long limit;
        private long count;

        BoundedStream(InputStream in, int status, long limit) {
            super(in);
            this.status = status;
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) counted(1);
            return value;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            int read = super.read(target, offset, length);
            if (read > 0) counted(read);
            return read;
        }

        private void counted(int bytes) {
            count += bytes;
            if (count > limit) throw RelayException.answerTooLarge(status, limit);
        }
    }

    /**
     * Reads the body of a successful binary answer, up to a limit.
     *
     * <p>When the answer gives its length, the bytes go from the connection into the result,
     * and the heap holds the body one time. An answer with no length is in the heap two times
     * for a moment: the parts, and the result that joins them. The two ways give the same
     * result, thus no test can tell them apart.
     *
     * @throws RelayException when the body is larger than the limit. The rest stays unread.
     */
    static byte[] bounded(Response response, long limit) throws IOException {
        ResponseBody body = response.body();
        long length = body.contentLength();
        if (length > limit) {
            throw RelayException.answerTooLarge(response.code(), limit);
        }
        BufferedSource source = body.source();
        if (length >= 0) {
            byte[] bytes = new byte[(int) length];
            int filled = 0;
            while (filled < bytes.length) {
                int read = source.read(bytes, filled, bytes.length - filled);
                // HTTP/1.1 fails in the connection for a body that is too short. A different
                // protocol can give the end of the stream here, and the loop must then stop.
                if (read < 0) throw new EOFException("The answer stopped before its end");
                filled += read;
            }
            return bytes;
        }
        if (source.request(limit + 1)) {
            throw RelayException.answerTooLarge(response.code(), limit);
        }
        return source.readByteArray();
    }

    /** The start of the body of a refusal. The text after {@link #MAX_ERROR_BYTES} is cut. */
    private static String errorText(Response response) throws IOException {
        BufferedSource source = response.body().source();
        source.request(MAX_ERROR_BYTES);
        Buffer buffer = source.getBuffer();
        return buffer.readString(Math.min(buffer.size(), MAX_ERROR_BYTES), StandardCharsets.UTF_8);
    }

    /**
     * Returns the payload of a relay response. The relay wraps a result in "data", but a few
     * endpoints use their own key ("clients", "encounters") and some answer with a bare array.
     * Every caller goes through this, so one endpoint shape cannot surprise one call site.
     */
    public static JsonNode unwrap(JsonNode response) {
        if (response == null || response.isMissingNode()) return NullNode.getInstance();
        if (response.isArray()) return response;
        for (String key : ENVELOPE_KEYS) {
            JsonNode node = response.get(key);
            if (node != null && !node.isMissingNode() && !node.isNull()) return node;
        }
        return response;
    }

    /** Only the {@code error} field of a JSON body is relay text. Any other body can come from any host. */
    private RelayException statusFailure(String responseBody, int status) {
        try {
            JsonNode node = objectMapper.readTree(responseBody);
            if (node != null && node.has("error")) {
                return new RelayException(node.get("error").asText(), status, true);
            }
        } catch (Exception ignored) {}
        return new RelayException(responseBody, status);
    }

    public OkHttpClient getHttpClient() {
        return httpClient;
    }
}
