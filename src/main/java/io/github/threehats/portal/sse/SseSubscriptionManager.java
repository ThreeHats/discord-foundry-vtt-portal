package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.bot.KeyedQueues;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.EncounterEmbeds;
import io.github.threehats.portal.format.FoundryHtml;
import io.github.threehats.portal.format.Pings;
import io.github.threehats.portal.format.RollFormatter;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.format.WhisperDm;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.menu.feed.FeedCache;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.ActorSheetService;
import io.github.threehats.portal.service.EncounterTrackerService;
import io.github.threehats.portal.service.KeyCipher;
import io.github.threehats.portal.service.LinkVerificationService;
import io.github.threehats.portal.service.SceneChannelService;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpClientResponse;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.RequestOptions;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import org.jboss.logging.Logger;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.LongUnaryOperator;

/**
 * Owns the event streams from the relay to Discord. A guild has at most one stream for each
 * use: rolls, chat, encounters, scenes, actors and whispers. Chat and whispers are two streams
 * on the same relay path. A guild gets a stream only when it has a channel or a setting for
 * it. A stream that drops connects again with a backoff.
 */
@ApplicationScoped
public class SseSubscriptionManager {

    private static final Logger log = Logger.getLogger(SseSubscriptionManager.class);
    private static final int RECONNECT_DELAY_MS = 5000;
    private static final int MAX_RECONNECT_DELAY_MS = 60000;
    /**
     * After this many 404 answers in a row, the world counts as offline. A world can be
     * offline for days, thus the tries of an offline world write no log line above DEBUG.
     * The delay stays the same: a stream must come back soon after the GM starts the world.
     */
    static final int OFFLINE_AFTER_NOT_FOUND = 5;
    // The relay sends a keepalive every 15 s. A stream with no data for this long is dead.
    static final long IDLE_TIMEOUT_MS = 90_000;

    /** The words of the relay answer that refuses a stream to a key with a Foundry user. */
    private static final String BOUND_KEY_MARK = "bound to a Foundry user";
    private static final String UNBOUND_KEY_NEEDED = "A server admin must connect the relay again with "
        + "`/settings` → Connect to relay, with a key that has no Foundry user.";

    /** The bot skips a line or an event above this size. An event of Foundry is far below it. */
    static final int MAX_EVENT_BYTES = 1024 * 1024;
    /** How much of a refused answer the bot reads for the log. */
    static final int MAX_ERROR_BODY_BYTES = 512;

    @Inject FoundryServers servers = FoundryServers.UNRESTRICTED;
    @Inject Vertx vertx;
    @Inject ObjectMapper objectMapper;
    @Inject GuildConfigRepository guildConfigRepo;
    @Inject UserMappingRepository userMappingRepo;
    @Inject FoundryCoreClient coreClient;
    @Inject FoundryEncounterClient encounterClient;
    @Inject EncounterTrackerService encounterTracker;
    @Inject SceneChannelService sceneChannelService;
    @Inject ActorSheetService actorSheetService;
    @Inject KeyCipher keyCipher;
    @Inject DiscordBotService botService;
    @Inject ActiveActorService activeActors;
    @Inject LinkVerificationService links;

    private volatile long serverTimer = -1;
    private final AtomicBoolean refreshing = new AtomicBoolean();

    LongSupplier clock = System::currentTimeMillis;

    /** Adds a random part of up to a quarter to a reconnect delay. Tests replace it. */
    LongUnaryOperator jitter = delay -> delay + ThreadLocalRandom.current().nextLong(delay / 4 + 1);

    /** How many events of one guild and kind can wait for a worker thread. */
    private static final int LANE_SIZE = 50;

    /** Runs the lanes of {@link #inOrder} on the worker threads of Vert.x. Tests replace it. */
    Executor laneExecutor = task -> vertx.executeBlocking(() -> {
        task.run();
        return null;
    }, false);

    /** The guild, stream and channel of each missing channel that the log already names. */
    private final Set<String> missingChannels = ConcurrentHashMap.newKeySet();

    private static final int ACTOR_PLAYER_SECONDS = 30;
    private final FeedCache<Optional<UserMapping>> actorPlayers =
        new FeedCache<>(Duration.ofSeconds(ACTOR_PLAYER_SECONDS));

    /** How many scene activations the stream of each guild gave. The newest one has the largest number. */
    private final Map<String, Long> sceneActivations = new ConcurrentHashMap<>();

    private final KeyedQueues lanes = new KeyedQueues(LANE_SIZE, task -> laneExecutor.execute(task));

    private final Map<String, SseHandle> rollHandles     = new ConcurrentHashMap<>();
    private final Map<String, SseHandle> chatHandles     = new ConcurrentHashMap<>();
    private final Map<String, SseHandle> encounterHandles = new ConcurrentHashMap<>();
    private final Map<String, SseHandle> actorHandles    = new ConcurrentHashMap<>();
    private final Map<String, SseHandle> sceneHandles    = new ConcurrentHashMap<>();
    private final Map<String, SseHandle> whisperHandles  = new ConcurrentHashMap<>();

    /** How long the bot waits for Foundry to send a relayed message back. */
    static final long ECHO_WINDOW_MS = 10_000;

    /**
     * The messages that the bot sent from Discord to Foundry and that Foundry did not send
     * back yet: for each guild and content, the time at which each one stops to count. Two
     * equal messages are two entries, thus each one stops one message from Foundry.
     */
    private final Map<String, ArrayDeque<Long>> discordEchoSuppressed = new ConcurrentHashMap<>();

    public void suppressNextEcho(String guildId, String content) {
        String key = echoKey(guildId, content);
        long until = clock.getAsLong() + ECHO_WINDOW_MS;
        discordEchoSuppressed.compute(key, (k, pending) -> {
            ArrayDeque<Long> times = pending == null ? new ArrayDeque<>() : pending;
            times.add(until);
            return times;
        });
        // The relay sends nothing back when the send failed, thus the entry must not stay.
        vertx.setTimer(ECHO_WINDOW_MS, id -> discordEchoSuppressed.computeIfPresent(key, (k, pending) -> live(pending)));
    }

    /** True, one time for each entry, when the bot sent this content to Foundry a moment ago. */
    private boolean takeEcho(String key) {
        boolean[] found = {false};
        discordEchoSuppressed.computeIfPresent(key, (k, pending) -> {
            ArrayDeque<Long> times = live(pending);
            if (times == null) return null;
            times.poll();
            found[0] = true;
            return times.isEmpty() ? null : times;
        });
        return found[0];
    }

    /** Drops the entries whose time is over. Null when none is left. */
    private ArrayDeque<Long> live(ArrayDeque<Long> pending) {
        long now = clock.getAsLong();
        while (!pending.isEmpty() && pending.peek() <= now) pending.poll();
        return pending.isEmpty() ? null : pending;
    }

    public void subscribe(GuildConfig guild) {
        if (!servers.permits(guild)) return;
        if (guild.rollChannelId != null && !guild.rollChannelId.isBlank()) {
            openStream(guild, "/rolls/subscribe", "roll", rollHandles, this::handleRollEvent);
        }
        if (guild.chatChannelId != null && !guild.chatChannelId.isBlank()) {
            openStream(guild, "/chat/subscribe", "chat", chatHandles, this::handleChatEvent);
        }
        if (guild.encounterChannelId != null && !guild.encounterChannelId.isBlank()) {
            openStream(guild, "/encounters/subscribe", "encounter", encounterHandles, this::handleEncounterEvent);
        }
        if (guild.sceneChannelId != null && !guild.sceneChannelId.isBlank()) {
            openStream(guild, "/scene/subscribe", "scene", sceneHandles, this::handleSceneEvent);
        }
        // Live actor sheets + HP/death/concentration alerts (no actorUuid filter = all actors for this client)
        if ((guild.actorChannelId != null && !guild.actorChannelId.isBlank()) || alertChannelId(guild) != null) {
            openStream(guild, "/actor/subscribe", "actor", actorHandles, this::handleActorSheetEvent);
        }
        // Whisper DMs
        if (guild.whisperSync) {
            openStream(guild, "/chat/subscribe?whisperOnly=true", "whisper", whisperHandles, this::handleWhisperEvent);
        }
    }

    public void unsubscribe(String guildId) {
        closeHandle(rollHandles.remove(guildId));
        closeHandle(chatHandles.remove(guildId));
        closeHandle(encounterHandles.remove(guildId));
        closeHandle(actorHandles.remove(guildId));
        closeHandle(sceneHandles.remove(guildId));
        closeHandle(whisperHandles.remove(guildId));
        missingChannels.removeIf(key -> key.startsWith(guildId + "|"));
    }

    public void unsubscribeAll() {
        if (serverTimer >= 0) {
            vertx.cancelTimer(serverTimer);
            serverTimer = -1;
        }
        rollHandles.values().forEach(this::closeHandle);
        chatHandles.values().forEach(this::closeHandle);
        encounterHandles.values().forEach(this::closeHandle);
        actorHandles.values().forEach(this::closeHandle);
        sceneHandles.values().forEach(this::closeHandle);
        whisperHandles.values().forEach(this::closeHandle);
        rollHandles.clear();
        chatHandles.clear();
        encounterHandles.clear();
        actorHandles.clear();
        sceneHandles.clear();
        whisperHandles.clear();
    }

    @ActivateRequestContext
    public void resubscribeEnabled() {
        if (servers.restricted()) {
            if (serverTimer >= 0) return;
            serverTimer = vertx.setPeriodic(1, 60_000, id -> {
                if (!refreshing.compareAndSet(false, true)) return;
                vertx.executeBlocking(() -> {
                    refreshServers();
                    return null;
                }, false).onComplete(result -> {
                    refreshing.set(false);
                    if (result.failed()) log.warn("Could not refresh Foundry servers", result.cause());
                });
            });
            return;
        }
        List<GuildConfig> configs = guildConfigRepo.listAll();
        log.infof("Resubscribing: found %d guild(s)", configs.size());
        for (GuildConfig guild : configs) {
            log.debugf("Guild %s: sseEnabled=%s chatChannelId=%s rollChannelId=%s encounterChannelId=%s",
                guild.guildId, guild.sseEnabled, guild.chatChannelId, guild.rollChannelId, guild.encounterChannelId);
            if (!guild.sseEnabled) continue;
            if (!botIsIn(guild.guildId)) {
                log.infof("No streams for guild %s: the bot is not in that server", guild.guildId);
                continue;
            }
            subscribe(guild);
        }
    }

    /** Check the relay outside a transaction, including for servers with streaming off. */
    @ActivateRequestContext
    void refreshServers() {
        for (GuildConfig guild : guildConfigRepo.listAll()) {
            if (serverTimer < 0) return;
            if (!botIsIn(guild.guildId)) continue;
            try {
                guildConfigRepo.getEntityManager().detach(guild);
                refreshServer(guild);
            } catch (RuntimeException e) {
                servers.forget(guild.guildId);
                unsubscribe(guild.guildId);
                log.warnf("Could not check the Foundry server for %s: %s", guild.guildId, e.getMessage());
            }
        }
    }

    void refreshServer(GuildConfig guild) {
        coreClient.getClients(guild);
        String target = servers.currentClient(guild);
        String scope = guild.guildId;
        if (target == null) {
            unsubscribe(scope);
            return;
        }
        GuildConfig selected = guild;
        if (guild.foundryServer == null || !target.equals(guild.clientId)) {
            selected = guildConfigRepo.inTransaction(() -> {
                GuildConfig row = guildConfigRepo.findById(scope, LockModeType.PESSIMISTIC_WRITE);
                if (row == null || !row.samePairing(guild) || !Objects.equals(row.clientId, guild.clientId)
                        || !Objects.equals(row.foundryServer, guild.foundryServer)) return null;
                servers.select(row, target);
                guildConfigRepo.changed(scope);
                return row;
            });
            if (selected == null) return;
            unsubscribe(scope);
            links.endRequests(scope);
            links.dropUserLists(scope);
            links.bindPairingWorld(selected);
        }
        if (selected.sseEnabled && botService.getJda() != null && botIsIn(scope) && !hasStreams(scope)) {
            subscribe(selected);
        }
    }

    private boolean hasStreams(String scope) {
        return rollHandles.containsKey(scope) || chatHandles.containsKey(scope)
            || encounterHandles.containsKey(scope) || actorHandles.containsKey(scope)
            || sceneHandles.containsKey(scope) || whisperHandles.containsKey(scope);
    }

    /** Opens the streams of one guild again, for a server that the bot joins a second time. */
    @ActivateRequestContext
    public void resubscribeGuild(String guildId) {
        guildConfigRepo.findShared(guildId).filter(guild -> guild.sseEnabled).ifPresent(this::subscribe);
    }

    /**
     * False when Discord says that the bot is not a member of the server. The row of a server
     * stays after the bot leaves, and its key can still read the world. A server that Discord
     * cannot reach now is still a server of the bot.
     */
    private boolean botIsIn(String scope) {
        String guildId = WorldScope.guildId(scope);
        String category = WorldScope.categoryId(scope);
        if (category != null && !WorldScope.categories().contains(category)) return false;
        JDA jda = botService.getJda();
        if (jda == null) return true;
        try {
            var guild = jda.getGuildById(guildId);
            if (guild == null) return jda.isUnavailable(Long.parseUnsignedLong(guildId));
            return category == null || guild.getCategoryById(category) != null;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void openStream(GuildConfig guild, String path, String streamType,
                            Map<String, SseHandle> handles, SseEventHandler handler) {
        if (guild.clientId == null || guild.clientId.isBlank()) {
            log.warnf("Skipping %s stream for guild %s: clientId not configured", streamType, guild.guildId);
            return;
        }
        if (guild.relayUrl == null || !guild.relayUrl.contains("://")) {
            log.warnf("Skipping %s stream for guild %s: the relay URL %s has no scheme", streamType, guild.guildId, guild.relayUrl);
            return;
        }
        try {
            String baseUrl = guild.relayUrl.endsWith("/") ? guild.relayUrl.substring(0, guild.relayUrl.length() - 1) : guild.relayUrl;
            // The path can already contain a query string (for example whisperOnly=true)
            String separator = path.contains("?") ? "&" : "?";
            String fullPath = path + separator + "clientId=" + URLEncoder.encode(guild.clientId, StandardCharsets.UTF_8);
            URI uri = URI.create(baseUrl + fullPath);

            HttpClientOptions options = new HttpClientOptions()
                .setDefaultHost(uri.getHost())
                .setDefaultPort(uri.getPort() > 0 ? uri.getPort() : (uri.getScheme().equals("https") ? 443 : 80))
                .setSsl(uri.getScheme().equals("https"));

            HttpClient httpClient = vertx.createHttpClient(options);

            SseHandle handle = new SseHandle(guild.guildId, streamType, httpClient, handles);
            // Close the stream that this one replaces, thus a duplicate subscribe does not leak an HTTP client
            closeHandle(handles.put(guild.guildId, handle));

            String requestPath = uri.getRawPath() + (uri.getRawQuery() != null ? "?" + uri.getRawQuery() : "");
            connectSse(guild, requestPath, handle, handler, RECONNECT_DELAY_MS);
        } catch (Exception e) {
            log.errorf(e, "Failed to open SSE stream %s for guild %s", path, guild.guildId);
        }
    }

    private void connectSse(GuildConfig guild, String path, SseHandle handle,
                            SseEventHandler handler, int reconnectDelayMs) {
        if (handle.closed) return;
        if (!servers.permits(guild)) {
            handle.owner.remove(guild.guildId, handle);
            closeHandle(handle);
            return;
        }
        String apiKey;
        try {
            apiKey = guild.apiKey(keyCipher);
        } catch (IllegalStateException e) {
            log.errorf("No stream for guild %s: %s", guild.guildId, e.getMessage());
            return;
        }
        RequestOptions request = new RequestOptions()
            .setMethod(HttpMethod.GET)
            .setURI(path)
            .setFollowRedirects(false);
        handle.httpClient.request(request)
            .onSuccess(req -> {
                req.putHeader("x-api-key", apiKey)
                   .putHeader("Accept", "text/event-stream");
                req.send()
                    .onSuccess(response -> {
                        int status = response.statusCode();
                        if (status / 100 != 2) {
                            // 404 (world not connected) and 5xx can heal, thus they retry.
                            // 401 and 403 (a revoked key) cannot heal without a new pairing.
                            readHead(response, reason -> {
                                String cause = "HTTP " + status + (reason.isEmpty() ? "" : " " + reason);
                                if (status == 401 || status == 403) {
                                    stopForGood(handle, status == 403 && reason.contains(BOUND_KEY_MARK), cause);
                                    return;
                                }
                                // The relay answers 404 while the world is not connected.
                                handle.notFoundInARow = status == 404 ? handle.notFoundInARow + 1 : 0;
                                scheduleReconnect(guild, path, handle, handler, reconnectDelayMs,
                                    new IllegalStateException(cause));
                            });
                            return;
                        }
                        handle.notFoundInARow = 0;
                        log.infof("SSE %s connected for guild %s", handle.streamType, handle.guildId);
                        if (handle.owner == encounterHandles) encounterStreamOpened(guild);
                        long connectedAt = clock.getAsLong();
                        long[] lastData = {connectedAt};
                        AtomicBoolean ended = new AtomicBoolean();
                        // End, error and idle timeout can all fire for one stream. Only the first schedules a reconnect.
                        Consumer<Throwable> dropped = e -> {
                            if (ended.compareAndSet(false, true)) {
                                scheduleReconnect(guild, path, handle, handler,
                                    delayAfterStream(connectedAt, reconnectDelayMs), e);
                            }
                        };
                        // The relay of a guild is not always a relay that the operator trusts,
                        // and all guilds share the heap. Thus the parser keeps no large event.
                        FrameParser parser = new FrameParser(
                            (type, raw) -> dispatch(guild, handle, handler, type, raw),
                            what -> log.warnf("SSE %s for guild %s: the relay sent %s above %d KB. The bot skips "
                                + "that event", handle.streamType, handle.guildId, what, MAX_EVENT_BYTES / 1024));
                        response.handler(buf -> {
                            if (ended.get()) return;
                            lastData[0] = clock.getAsLong();
                            parser.feed(buf.getBytes());
                        });

                        response.endHandler(v -> dropped.accept(new IllegalStateException("stream ended")));
                        response.exceptionHandler(dropped::accept);
                        watchIdle(handle, response, lastData, ended, dropped);
                    })
                    .onFailure(e -> scheduleReconnect(guild, path, handle, handler, reconnectDelayMs, e));
            })
            .onFailure(e -> scheduleReconnect(guild, path, handle, handler, reconnectDelayMs, e));
    }

    /**
     * Reads the start of a refused answer for the log, and gives it to {@code then} one time.
     * The bot reads at most {@link #MAX_ERROR_BODY_BYTES} and drops the rest of the answer.
     */
    private static void readHead(HttpClientResponse response, Consumer<String> then) {
        Buffer head = Buffer.buffer();
        AtomicBoolean done = new AtomicBoolean();
        Runnable finish = () -> {
            if (done.compareAndSet(false, true)) then.accept(head.toString().strip());
        };
        response.handler(chunk -> {
            int room = MAX_ERROR_BODY_BYTES - head.length();
            if (room > 0) head.appendBuffer(chunk, 0, Math.min(room, chunk.length()));
            if (head.length() >= MAX_ERROR_BODY_BYTES && !done.get()) {
                finish.run();
                try { response.request().reset(); } catch (Exception ignored) {}
            }
        });
        response.endHandler(v -> finish.run());
        response.exceptionHandler(e -> finish.run());
    }

    /**
     * Ends a stream that the relay refused and that no retry can open. The handle leaves the
     * map, thus the HTTP client does not stay open until the next change of the settings.
     *
     * @param boundKey true when the relay refused the stream because the key is bound to a
     *                 Foundry user. A new approval of the scopes does not help for that.
     */
    private void stopForGood(SseHandle handle, boolean boundKey, String cause) {
        handle.owner.remove(handle.guildId, handle);
        closeHandle(handle);
        if (boundKey) {
            log.warnf("SSE %s for guild %s stopped: the relay key is bound to a Foundry user, and a bound key "
                + "cannot read this stream (%s). %s", handle.streamType, handle.guildId, cause, UNBOUND_KEY_NEEDED);
        } else {
            log.warnf("SSE %s for guild %s stopped: the relay refused the key (%s). %s",
                handle.streamType, handle.guildId, cause, Texts.REPAIR_RELAY);
        }
    }

    private void dispatch(GuildConfig guild, SseHandle handle, SseEventHandler handler,
                          String eventType, String rawEvent) {
        if (handle.closed || !servers.permits(guild)) return;
        // The relay can refuse a stream after the 200 answer, for example at its connection
        // limit. It then sends one error event and ends the stream.
        if ("error".equals(eventType)) {
            log.warnf("SSE %s for guild %s: the relay sent an error: %s", handle.streamType, handle.guildId,
                rawEvent.length() > 200 ? rawEvent.substring(0, 200) + "…" : rawEvent);
            return;
        }
        log.debugf("%s stream: dispatching event type=%s data=%s",
            handle.streamType, eventType, rawEvent.length() > 200 ? rawEvent.substring(0, 200) + "…" : rawEvent);
        try {
            handler.handle(guild, eventType, objectMapper.readTree(rawEvent));
        } catch (Exception e) {
            log.warnf("Failed to parse SSE event: %s", e.getMessage());
        }
    }

    private void watchIdle(SseHandle handle, HttpClientResponse response, long[] lastData,
                           AtomicBoolean ended, Consumer<Throwable> dropped) {
        long wait = Math.max(1, lastData[0] + IDLE_TIMEOUT_MS - clock.getAsLong());
        vertx.setTimer(wait, t -> {
            if (handle.closed || ended.get()) return;
            if (clock.getAsLong() - lastData[0] < IDLE_TIMEOUT_MS) {
                watchIdle(handle, response, lastData, ended, dropped);
                return;
            }
            dropped.accept(new IllegalStateException("no event or keepalive for " + IDLE_TIMEOUT_MS / 1000 + " s"));
            try { response.request().reset(); } catch (Exception ignored) {}
        });
    }

    /**
     * The delay before the next try, for a stream that connected and then dropped. A stream
     * that stayed connected for a long time starts again at the base delay. A stream that
     * drops at once, as with a relay that goes up and down, keeps the longer delay.
     */
    private int delayAfterStream(long connectedAt, int escalatedDelay) {
        return clock.getAsLong() - connectedAt > MAX_RECONNECT_DELAY_MS ? RECONNECT_DELAY_MS : escalatedDelay;
    }

    private void scheduleReconnect(GuildConfig guild, String path, SseHandle handle,
                                   SseEventHandler handler, int delay, Throwable e) {
        if (handle.closed || handle.reconnectScheduled) return;
        handle.reconnectScheduled = true;
        boolean offline = handle.notFoundInARow >= OFFLINE_AFTER_NOT_FOUND;
        // All streams of all guilds drop in the same moment when the relay restarts. The
        // random part spreads their next requests.
        long wait = jitter.applyAsLong(delay);
        if (!offline) {
            log.warnf("SSE %s for guild %s dropped (%s), reconnecting in %dms",
                handle.streamType, handle.guildId, e.getMessage(), wait);
        } else if (handle.notFoundInARow == OFFLINE_AFTER_NOT_FOUND) {
            log.warnf("SSE %s for guild %s: the world is not connected to the relay (%s). The bot tries again "
                + "each %d seconds and writes no more lines for this until the stream connects",
                handle.streamType, handle.guildId, e.getMessage(), MAX_RECONNECT_DELAY_MS / 1000);
        } else {
            log.debugf("SSE %s for guild %s: the world is still not connected, next try in %dms",
                handle.streamType, handle.guildId, wait);
        }
        int nextDelay = Math.min(delay * 2, MAX_RECONNECT_DELAY_MS);
        vertx.setTimer(wait, t -> {
            handle.reconnectScheduled = false;
            connectSse(guild, path, handle, handler, nextDelay);
        });
    }

    private void closeHandle(SseHandle handle) {
        if (handle != null) {
            handle.closed = true;
            try { handle.httpClient.close(); } catch (Exception ignored) {}
        }
    }

    /**
     * The channel that takes the posts of a stream, or null when the bot cannot use it.
     *
     * <p>The read takes each channel kind with messages: a text channel, an announcement
     * channel, a thread and the chat of a voice channel. A channel that Discord does not
     * know gives one WARN for each stream, because nothing in Discord shows the fault.
     */
    private GuildMessageChannel channel(GuildConfig guild, String streamType, String channelId) {
        GuildMessageChannel channel = WorldScope.channel(botService.getJda(), guild.guildId, channelId);
        // During an outage of Discord, JDA knows no channel of the server. The channel is
        // then not deleted, and an admin can do nothing.
        if (channel == null && discordCannotReach(guild.guildId)) return null;
        if (channel == null && missingChannels.add(guild.guildId + "|" + streamType + "|" + channelId)) {
            log.warnf("The %s stream of guild %s has no channel to post in: channel %s is deleted, "
                + "outside this world, or unable to receive messages. A server admin must choose a channel with `/settings`.",
                streamType, guild.guildId, channelId);
        }
        return channel;
    }

    private boolean discordCannotReach(String guildId) {
        try {
            return botService.getJda().isUnavailable(Long.parseUnsignedLong(WorldScope.guildId(guildId)));
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void handleRollEvent(GuildConfig guild, String eventType, JsonNode data) {
        if (!"roll".equals(eventType) || botService.getJda() == null) return;
        if (guild.rollChannelId == null) return;

        GuildMessageChannel channel = channel(guild, "roll", guild.rollChannelId);
        if (channel == null) return;

        try {
            // The relay wraps the SSE payload: {"data":{...actual roll fields...}}
            JsonNode roll = data.path("data");
            if (roll.isMissingNode()) roll = data;

            // A gm, blind or self roll stays out of Discord. A module before 4.0.0 sends no
            // rollMode, thus the bot cannot know who can see the roll and treats it as private.
            if (!roll.hasNonNull("rollMode")) {
                SseHandle handle = rollHandles.get(guild.guildId);
                if (handle == null || !handle.rollModeWarned) {
                    if (handle != null) handle.rollModeWarned = true;
                    log.warnf("Roll events for guild %s have no rollMode. The bot posts no rolls"
                        + " until the Foundry module is version 4.0.0 or later.", guild.guildId);
                }
                return;
            }
            if (!RollFormatter.isPublic(roll)) return;

            String rollerName = null;
            if (roll.has("user") && !roll.get("user").isNull()) {
                rollerName = EmbedFactory.text(roll.get("user"), "name", null);
            }
            String flavor = roll.path("flavor").asText(null);
            if (flavor == null || flavor.isBlank()) {
                flavor = roll.path("formula").asText("Roll");
            }

            channel.sendMessageEmbeds(RollFormatter.formatRoll(roll, flavor, rollerName)).queue();
        } catch (Exception e) {
            log.warnf("Failed to post roll event: %s", e.getMessage());
        }
    }

    private void handleChatEvent(GuildConfig guild, String eventType, JsonNode data) {
        if (botService.getJda() == null || guild.chatChannelId == null) return;
        if (!"chat-create".equals(eventType)) return;

        GuildMessageChannel channel = channel(guild, "chat", guild.chatChannelId);
        if (channel == null) return;

        try {
            // SSE data = full WS message: {"type":"chat-event","data":{"eventType":"create","data":{...msg...}}}
            JsonNode msg = data.path("data").path("data");

            // Skip whispers. The whisper stream handles them.
            JsonNode whisper = msg.path("whisper");
            if (whisper.isArray() && !whisper.isEmpty()) return;

            // Skip rolls when a roll channel exists. The roll stream posts them there with the
            // dice, and the chat text of a roll is only its total.
            boolean rollChannel = guild.rollChannelId != null && !guild.rollChannelId.isBlank();
            boolean roll = msg.path("isRoll").asBoolean(false)
                || (msg.path("rolls").isArray() && !msg.path("rolls").isEmpty());
            if (rollChannel && roll) return;

            String content = msg.path("content").asText("");
            if (content.isBlank()) return;

            // Skip messages that originated from Discord to avoid echoing them back
            if (takeEcho(echoKey(guild.guildId, content))) return;

            // speaker is an object {alias, actor, scene, token}
            String speaker = msg.path("speaker").path("alias").asText(null);
            if (speaker == null || speaker.isBlank()) {
                speaker = msg.path("author").path("name").asText(null);
            }

            // Foundry sends the body as HTML. Discord shows no HTML, thus the body needs a
            // conversion to markdown before it goes out.
            String body = FoundryHtml.toDescription(content);
            if (body.isBlank()) return;

            EmbedBuilder eb = new EmbedBuilder().setColor(EmbedFactory.COLOR_NORMAL).setDescription(body);
            // The builder throws for a longer name, and the message would then not go out.
            if (speaker != null && !speaker.isBlank()) {
                eb.setAuthor(speaker.length() > MessageEmbed.AUTHOR_MAX_LENGTH
                    ? speaker.substring(0, MessageEmbed.AUTHOR_MAX_LENGTH - 1) + "…" : speaker);
            }
            channel.sendMessageEmbeds(eb.build()).queue(
                null,
                err -> log.warnf("Failed to post a chat message: %s", err.getMessage())
            );
        } catch (Exception e) {
            log.warnf("Failed to post chat event: %s", e.getMessage());
        }
    }

    private void handleEncounterEvent(GuildConfig guild, String eventType, JsonNode data) {
        if (botService.getJda() == null || guild.encounterChannelId == null) return;
        if (channel(guild, "encounter", guild.encounterChannelId) == null) return;

        // Each case but combat-round reads the DB, thus it runs on a worker thread. The lane
        // keeps the order of the stream: an older turn must not write over a newer one.
        switch (eventType) {
            case "combat-start" -> {
                JsonNode encounter = data.has("encounter") ? data.get("encounter") : data;
                inOrder(guild, "encounter", false, () -> encounterTracker.onEncounterStart(guild, encounter));
            }
            case "combat-end" -> {
                int rounds = data.path("round").asInt(0);
                inOrder(guild, "encounter", false, () -> encounterTracker.onEncounterEnd(guild, rounds));
            }
            case "combat-turn" -> {
                // The turn index of an old module is not the row that the bot marks, thus the
                // line names the combatant.
                JsonNode active = EncounterEmbeds.activeCombatant(data);
                log.debugf("Encounter turn: guild=%s round=%d active=%s combatants=%d",
                    guild.guildId, data.path("round").asInt(0),
                    active == null ? "none" : active.path("id").asText("?"),
                    data.path("combatants").size());
                String uuid = turnActorUuid(data);
                // A later turn shows the full roster again, thus it replaces this one.
                inOrder(guild, "encounter", true, () ->
                    encounterTracker.updateEncounterEmbed(guild, data, turnPlayer(guild, uuid)));
            }
            default -> {} // combat-round: the turn embed shows the round already
        }
    }

    /**
     * Gives the encounter that runs now to the tracker. The start event of an encounter does
     * not come again, thus a stream that opens after the start must read the encounter.
     *
     * <p>The read goes into the lane before the first event of the new stream. A relay that
     * starts again opens the streams of all guilds, and the tracker posts nothing for an
     * encounter that it shows already.
     */
    private void encounterStreamOpened(GuildConfig guild) {
        if (botService.getJda() == null || guild.encounterChannelId == null) return;
        inOrder(guild, "encounter", false, () -> {
            JsonNode running;
            try {
                running = runningEncounter(FoundryRelayClient.unwrap(encounterClient.listEncounters(guild, null)));
            } catch (RelayException e) {
                log.warnf("Could not read the encounters of guild %s when its stream opened: %s",
                    guild.guildId, e.getMessage());
                return;
            }
            if (running != null) encounterTracker.onStreamOpen(guild, running);
        });
    }

    /**
     * The encounter of a list answer that Foundry shows and that has started, or null. An
     * encounter that waits for its start has round 0.
     */
    static JsonNode runningEncounter(JsonNode encounters) {
        for (JsonNode encounter : encounters) {
            if (encounter.path("current").asBoolean(false) && encounter.path("round").asInt(0) > 0) return encounter;
        }
        return null;
    }

    /**
     * The linked player of an actor, from a short copy.
     *
     * <p>For an actor that no member chose, the answer costs one relay read. An area effect
     * changes many actors in one moment, and most of them belong to no player. The copy keeps
     * that answer too, thus the events of one actor cost one read for each
     * {@link #ACTOR_PLAYER_SECONDS} seconds.
     *
     * <p>A relay read that fails gives no answer to keep. The event gets "no player", and the
     * next event of the actor reads again.
     */
    private Optional<UserMapping> playerOf(GuildConfig guild, String actorUuid) {
        try {
            return actorPlayers.get(guild.guildId + "|" + guild.clientId + "|" + actorUuid,
                () -> activeActors.readPlayerOf(guild, actorUuid));
        } catch (RelayException e) {
            log.debugf("Could not read actor %s for its owner: %s", actorUuid, e.getMessage());
            return Optional.empty();
        }
    }

    /** The Discord user who gets the ping of a turn, or null. */
    private String turnPlayer(GuildConfig guild, String actorUuid) {
        if (actorUuid == null) return null;
        try {
            return playerOf(guild, actorUuid).map(m -> m.discordUserId).orElse(null);
        } catch (Exception e) {
            log.warnf("Failed to look up Discord user for combatant %s: %s", actorUuid, e.getMessage());
            return null;
        }
    }

    /**
     * Runs the work of one event on a worker thread, after the earlier events of the same
     * guild and kind.
     *
     * <p>A full lane drops the oldest replaceable event that waits. The newest event of a
     * burst is the one that tells the state of the world, and the start and the end of an
     * encounter must not be lost. Only a lane that is full of events with no replacement
     * drops the new event.
     *
     * @param replaceable true when a later event of the same kind makes this event of no use
     */
    private void inOrder(GuildConfig guild, String kind, boolean replaceable, Runnable work) {
        boolean queued = lanes.offer(guild.guildId + ":" + kind, () -> {
            try {
                work.run();
            } catch (Exception e) {
                log.warnf("Failed to handle %s event for guild %s: %s", kind, guild.guildId, e.getMessage());
            }
        }, replaceable);
        if (!queued) {
            log.warnf("Dropped %s event for guild %s: %d events wait already", kind, guild.guildId, LANE_SIZE);
        }
    }

    /**
     * The actor whose player gets the ping of a turn, or null for no ping.
     *
     * <p>A ping on the turn of a hidden combatant tells the channel who owns it, thus that
     * turn gets none. The uuid field of a combatant is the uuid of the Combatant document.
     * The actor is in actorUuid.
     */
    static String turnActorUuid(JsonNode data) {
        JsonNode active = EncounterEmbeds.activeCombatant(data);
        if (active == null || EncounterEmbeds.isHidden(active)) return null;
        String actorUuid = active.path("actorUuid").asText("");
        return actorUuid.isBlank() ? null : actorUuid;
    }

    private void handleSceneEvent(GuildConfig guild, String eventType, JsonNode data) {
        if (botService.getJda() == null || guild.sceneChannelId == null) return;
        // The module names the event "scene-activate" and the relay adds "scene-" to each
        // event type, as it does for "scene-token-create".
        if (!"scene-scene-activate".equals(eventType) && !"scene-activate".equals(eventType)) return;

        if (channel(guild, "scene", guild.sceneChannelId) == null) return;

        String sceneName = EmbedFactory.text(data, "name", "Unknown scene");
        String sceneId   = EmbedFactory.text(data, "sceneId", "");
        // A render takes seconds. The lane lets one render of a guild run at a time, and a
        // render whose scene is not the newest one is of no use, thus it does not start.
        long activation = sceneActivations.merge(guild.guildId, 1L, Long::sum);
        inOrder(guild, "scene", true, () -> {
            if (sceneActivations.getOrDefault(guild.guildId, 0L) != activation) {
                log.debugf("Guild %s activated a newer scene. No post for %s", guild.guildId, sceneName);
                return;
            }
            sceneChannelService.onSceneActivated(guild, sceneId, sceneName);
        });
    }

    private void handleActorSheetEvent(GuildConfig guild, String eventType, JsonNode data) {
        String actorUuid = data.path("actorUuid").asText(null);
        if (actorUuid == null || actorUuid.isBlank()) return;
        if (guild.actorChannelId != null) {
            // Debounced, thus safe to call from the Vert.x event loop.
            actorSheetService.scheduleUpdate(guild, actorUuid);
        }

        // HP / death-save / concentration / condition alerts.
        // The relay frames are "actor-<eventType>" with data {actorUuid, eventType, changes|effect|effectName}.
        if (botService.getJda() == null || alertChannelId(guild) == null) return;
        boolean relevant = switch (eventType) {
            case "actor-update" -> change(data.path("changes"), "system.attributes.hp.value") != null
                                || change(data.path("changes"), "system.attributes.death.failure") != null;
            case "actor-effect-add", "actor-effect-remove" -> true;
            default -> false;
        };
        if (!relevant) return;

        // The actor read (HTTP) and the mapping read (DB) block, thus they run on a worker thread.
        vertx.executeBlocking(() -> {
            announceActorEvent(guild, eventType, actorUuid, data);
            return null;
        }, false).onFailure(e ->
            log.warnf("Failed to handle actor event '%s' for guild %s: %s", eventType, guild.guildId, e.getMessage()));
    }

    private static String alertChannelId(GuildConfig guild) {
        if (guild.encounterChannelId != null && !guild.encounterChannelId.isBlank()) return guild.encounterChannelId;
        if (guild.rollChannelId != null && !guild.rollChannelId.isBlank()) return guild.rollChannelId;
        return null;
    }

    private void announceActorEvent(GuildConfig guild, String eventType, String actorUuid, JsonNode data) {
        GuildMessageChannel channel = channel(guild, "actor", alertChannelId(guild));
        if (channel == null) return;

        // Alerts are for player characters only. NPC HP changes would flood the channel.
        UserMapping mapping = playerOf(guild, actorUuid).orElse(null);
        if (mapping == null) return;
        String linkedUserId = mapping.discordUserId;

        // The event carries only the diff. The name, max HP, and active effects come from the actor itself.
        JsonNode actor = coreClient.getEntity(guild, actorUuid, mapping.foundryUserId);
        if (actor.has("data")) actor = actor.get("data");
        String actorName = EmbedFactory.text(actor, "name", "Actor");
        String mention = " " + Pings.mention(linkedUserId);

        switch (eventType) {
            case "actor-effect-add" -> {
                String effectName = EmbedFactory.text(data.path("effect"), "name", "condition");
                Pings.onlyLinked(channel.sendMessage("**" + actorName + "** is now **" + effectName + "**" + mention),
                    linkedUserId).queue();
            }
            case "actor-effect-remove" -> {
                String effectName = EmbedFactory.text(data, "effectName", "condition");
                Pings.onlyLinked(channel.sendMessage("**" + actorName + "** is no longer **" + effectName + "**")).queue();
            }
            case "actor-update" -> {
                JsonNode changes = data.path("changes");
                JsonNode hpNode = change(changes, "system.attributes.hp.value");
                if (hpNode != null && hpNode.isNumber()) {
                    int newHp = hpNode.asInt();
                    int maxHp = actor.path("system").path("attributes").path("hp").path("max").asInt(0);
                    // The bar already ends with "value/max".
                    String hpLine = "**" + actorName + "** HP "
                        + (maxHp > 0 ? EmbedFactory.hpBar(newHp, maxHp) : "**" + newHp + "**") + mention;
                    if (guild.hpAlertPercent > 0 && maxHp > 0 && newHp * 100.0 / maxHp <= guild.hpAlertPercent) {
                        hpLine = hpLine + " *(low HP)*";
                    }
                    Pings.onlyLinked(channel.sendMessage(hpLine), linkedUserId).queue();

                    if (hasConcentration(actor)) {
                        Pings.onlyLinked(channel.sendMessage("**" + actorName
                            + "** HP changed while concentrating. A concentration save can be necessary." + mention),
                            linkedUserId).queue();
                    }
                }

                JsonNode failures = change(changes, "system.attributes.death.failure");
                if (failures != null && failures.asInt(0) > 0) {
                    Pings.onlyLinked(channel.sendMessage("**" + actorName + "** failed a death save ("
                        + failures.asInt() + "/3 failures)." + mention), linkedUserId).queue();
                }
            }
        }
    }

    /** Looks up a dotted path in a Foundry update diff, which may be nested or dot-flattened. */
    private static JsonNode change(JsonNode changes, String dottedPath) {
        if (changes.has(dottedPath)) return changes.get(dottedPath);
        JsonNode node = changes;
        for (String part : dottedPath.split("\\.")) {
            node = node.path(part);
            if (node.isMissingNode()) return null;
        }
        return node;
    }

    private void handleWhisperEvent(GuildConfig guild, String eventType, JsonNode data) {
        if (botService.getJda() == null) return;
        if (!"chat-create".equals(eventType)) return;

        try {
            // SSE data = full WS message: {"type":"chat-event","data":{"eventType":"create","data":{...msg...}}}
            JsonNode msg = data.path("data").path("data");

            JsonNode whisperTargets = msg.path("whisper");
            if (!whisperTargets.isArray() || whisperTargets.isEmpty()) return;

            Optional<WhisperDm.Dm> dm = WhisperDm.of(msg);
            if (dm.isEmpty()) return;
            final WhisperDm.Dm finalDm = dm.get();
            // The author wrote the whisper, so the author gets no copy, for example of a GM roll.
            final String authorId = msg.path("author").path("id").asText("");

            // The DB lookups and the blocking JDA REST call must run on a worker thread.
            vertx.executeBlocking(() -> {
                for (JsonNode target : whisperTargets) {
                    String targetId = target.isTextual() ? target.asText() : EmbedFactory.text(target, "id", null);
                    if (targetId == null || targetId.equals(authorId)) continue;
                    userMappingRepo.findVerifiedByFoundryUser(guild.guildId, guild.clientId, targetId)
                        .map(m -> m.discordUserId)
                        .ifPresent(discordUserId -> {
                            try {
                                User user = botService.getJda().retrieveUserById(discordUserId).complete();
                                if (user != null) {
                                    // A user can refuse DMs from members of the server. That is
                                    // the choice of the user, thus it is not a WARN.
                                    Consumer<Throwable> notSent = err -> log.logf(
                                        userRefusesDms(err) ? Logger.Level.DEBUG : Logger.Level.WARN,
                                        "No whisper DM to Discord user %s: %s", discordUserId, err.getMessage());
                                    user.openPrivateChannel().queue(channel -> {
                                        var send = channel.sendMessage(finalDm.text());
                                        if (finalDm.embed() != null) send = send.setEmbeds(finalDm.embed());
                                        Pings.onlyLinked(send).queue(null, notSent);
                                    }, notSent);
                                }
                            } catch (Exception ex) {
                                log.warnf("Could not DM whisper to Discord user %s: %s", discordUserId, ex.getMessage());
                            }
                        });
                }
                return null;
            }, false).onFailure(e ->
                log.warnf("Failed to handle whisper for guild %s: %s", guild.guildId, e.getMessage()));
        } catch (Exception e) {
            log.warnf("Failed to handle whisper event for guild %s: %s", guild.guildId, e.getMessage());
        }
    }

    /** True when Discord refused a DM because the user takes no DM from the bot. */
    static boolean userRefusesDms(Throwable failure) {
        return failure instanceof ErrorResponseException e
            && e.getErrorResponse() == ErrorResponse.CANNOT_SEND_TO_USER;
    }

    private static String echoKey(String guildId, String content) {
        return guildId + "\n" + FoundryHtml.echoKey(content);
    }

    private static boolean hasConcentration(JsonNode actor) {
        for (JsonNode effect : actor.path("effects")) {
            String name = EmbedFactory.text(effect, "name", "").toLowerCase();
            String label = EmbedFactory.text(effect, "label", "").toLowerCase();
            if (name.contains("concentrat") || label.contains("concentrat")) return true;
        }
        return false;
    }

    /**
     * Splits the bytes of a stream into events.
     *
     * <p>A network chunk can end in the middle of a UTF-8 character. Thus the parser keeps
     * the bytes of a line until the line is whole, and only then makes text of them.
     */
    static final class FrameParser {
        private final BiConsumer<String, String> sink;
        private final ByteArrayOutputStream partialLine = new ByteArrayOutputStream();
        private final StringBuilder data = new StringBuilder();
        private String eventType = "message";

        private final Consumer<String> tooLarge;
        /** True while the parser drops the bytes of an event that is too large. */
        private boolean skipping;
        private boolean skippedLineHasText;

        /**
         * @param sink     gets the type and the data of each whole event
         * @param tooLarge gets "a line" or "an event", one time for each event that the parser
         *                 skips because it is above {@link #MAX_EVENT_BYTES}
         */
        FrameParser(BiConsumer<String, String> sink, Consumer<String> tooLarge) {
            this.sink = sink;
            this.tooLarge = tooLarge;
        }

        void feed(byte[] chunk) {
            int start = 0;
            for (int i = 0; i < chunk.length; i++) {
                if (chunk[i] != '\n') continue;
                keep(chunk, start, i - start);
                start = i + 1;
                endLine();
            }
            keep(chunk, start, chunk.length - start);
        }

        private void keep(byte[] chunk, int from, int length) {
            if (!skipping && partialLine.size() + length > MAX_EVENT_BYTES) {
                skipEvent("a line");
            }
            if (!skipping) {
                partialLine.write(chunk, from, length);
                return;
            }
            // The parser keeps no byte of the event. It must only know which line is empty.
            for (int i = from; i < from + length && !skippedLineHasText; i++) {
                skippedLineHasText = chunk[i] != '\r';
            }
        }

        private void endLine() {
            if (skipping) {
                // An empty line ends the event, and the next event is read again.
                if (!skippedLineHasText) skipping = false;
                skippedLineHasText = false;
                return;
            }
            String line = partialLine.toString(StandardCharsets.UTF_8);
            partialLine.reset();
            line(line.stripTrailing());
        }

        /**
         * Starts to drop the event that the parser reads. The relay keeps no history, thus a
         * stream that drops for one large event would also lose the events after it.
         */
        private void skipEvent(String what) {
            skipping = true;
            skippedLineHasText = partialLine.size() > 0;
            partialLine.reset();
            data.setLength(0);
            eventType = "message";
            tooLarge.accept(what);
        }

        private void line(String line) {
            if (line.startsWith("event:")) {
                eventType = line.substring(6).trim();
            } else if (line.startsWith("data:")) {
                if (data.length() + line.length() > MAX_EVENT_BYTES) {
                    // This line is at its end, thus the next empty line ends the event.
                    skipEvent("an event");
                    return;
                }
                // The lines of one event join with a line break, as the format asks.
                if (data.length() > 0) data.append('\n');
                data.append(line.substring(5).trim());
            } else if (line.isEmpty()) {
                String type = eventType;
                String raw = data.toString();
                // The sink can throw an Error. The state is clear before the call, thus a
                // bad event does not stay in the buffer and break each later event.
                data.setLength(0);
                // An empty line ends an event also when the event has no data, thus its
                // type does not go to the next event.
                eventType = "message";
                if (!raw.isEmpty()) sink.accept(type, raw);
            }
        }
    }

    @FunctionalInterface
    interface SseEventHandler {
        void handle(GuildConfig guild, String eventType, JsonNode data);
    }

    static class SseHandle {
        final String guildId;
        final String streamType;
        final HttpClient httpClient;
        /** The map that holds this handle while its stream can still run. */
        final Map<String, SseHandle> owner;
        volatile boolean reconnectScheduled = false;
        /** How many times in a row the relay answered 404 to this stream. */
        volatile int notFoundInARow = 0;
        volatile boolean closed = false;
        volatile boolean rollModeWarned = false;

        SseHandle(String guildId, String streamType, HttpClient httpClient, Map<String, SseHandle> owner) {
            this.guildId = guildId;
            this.streamType = streamType;
            this.httpClient = httpClient;
            this.owner = owner;
        }
    }
}
