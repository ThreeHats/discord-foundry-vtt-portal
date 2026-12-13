package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The guilds whose relay key has a user binding.
 *
 * <p>For a key with a user binding, the relay replaces the {@code userId} of each call with the
 * bound Foundry user. A call of a player then runs with the authority of that user, and the bot
 * cannot lower it. The relay client thus sends no call to the world of such a guild.
 *
 * <p>Each {@code GET /key} read of the scope refresh records its result here. The relay owner
 * can add a binding at any time, thus {@link #refuses} starts a new read of the key when the
 * last read of the guild is old. The set is in memory only: the read at start-up fills it again.
 */
@ApplicationScoped
public class BoundKeys {

    private static final Logger log = Logger.getLogger(BoundKeys.class);

    /**
     * A key with no binding is read again after this time. A binding that the relay owner
     * adds thus acts for a caller for this time at most.
     */
    static final Duration RECHECK = Duration.ofMinutes(5);

    /**
     * A key with a binding, and a key that no read gave an answer for, is read again after
     * this time. The refusal thus stops soon after the binding is gone, and a guild with much
     * traffic does not cause one key read for each call.
     */
    static final Duration RETRY = Duration.ofSeconds(10);

    /**
     * A key read of {@link #refuses} ends after this time, from the connect to the last byte
     * of the answer. A relay that accepts the connection and sends nothing thus holds a read
     * thread for this time and not for the read timeout of the normal client.
     */
    static final Duration READ_LIMIT = Duration.ofSeconds(5);

    /** The threads that make the key reads of {@link #refuses}, for all guilds together. */
    private static final int READ_THREADS = 4;

    private final Set<String> bound = ConcurrentHashMap.newKeySet();

    /** The guilds whose key read waits for a thread or runs. */
    private final Set<String> reading = ConcurrentHashMap.newKeySet();

    /** For each guild, the time of the next key read. A guild with no entry was never read. */
    private final Map<String, Instant> nextRead = new ConcurrentHashMap<>();

    private Clock clock = Clock.systemUTC();

    @Inject
    FoundryCoreClient core;

    /** Runs the key reads of {@link #refuses}. With no value, the method starts no read. */
    private Executor readers;

    private ThreadPoolExecutor ownReaders;

    public BoundKeys() {
    }

    /**
     * Builds the set around a client, for a test that needs no container. A key read of
     * {@link #refuses} runs on the thread of the caller, after the method took its answer.
     */
    public BoundKeys(FoundryCoreClient core) {
        this(core, Clock.systemUTC());
    }

    /** Builds the set around a client and a clock, for a test of the time between two reads. */
    public BoundKeys(FoundryCoreClient core, Clock clock) {
        this(core, clock, Runnable::run);
    }

    /** Builds the set around a client, a clock and the executor of the key reads, for a test. */
    public BoundKeys(FoundryCoreClient core, Clock clock, Executor readers) {
        this.core = core;
        this.clock = clock;
        this.readers = readers;
    }

    @PostConstruct
    void start() {
        ownReaders = new ThreadPoolExecutor(READ_THREADS, READ_THREADS, 30, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), task -> {
                Thread thread = new Thread(task, "bound-key-read");
                thread.setDaemon(true);
                return thread;
            });
        ownReaders.allowCoreThreadTimeOut(true);
        readers = ownReaders;
    }

    @PreDestroy
    void stop() {
        if (ownReaders != null) ownReaders.shutdownNow();
    }

    /** True when an answer of {@code GET /key} names a Foundry user that the key is bound to. */
    public static boolean hasBinding(JsonNode keyInfo) {
        if (keyInfo == null) return false;
        JsonNode binding = keyInfo.path("userBinding");
        return !binding.isMissingNode() && !binding.isNull();
    }

    /** Records what one {@code GET /key} answer says about the key of the guild. */
    public void record(String guildId, JsonNode keyInfo) {
        if (guildId == null) return;
        nextRead.put(guildId, clock.instant().plus(hasBinding(keyInfo) ? RETRY : RECHECK));
        if (hasBinding(keyInfo)) {
            if (bound.add(guildId)) {
                log.warnf("The relay key of guild %s is bound to a Foundry user. "
                    + "The bot refuses the actions of this guild until the binding is removed.", guildId);
            }
        } else if (bound.remove(guildId)) {
            log.infof("The relay key of guild %s has no user binding any more", guildId);
        }
    }

    /**
     * Drops what the reads said about the key of the guild. It is for a guild that got a
     * new key: the record belongs to the earlier key, and the new key has no binding yet.
     * The next call of the guild starts a read of the new key.
     */
    public void forget(String guildId) {
        if (guildId == null) return;
        nextRead.remove(guildId);
        if (bound.remove(guildId)) {
            log.infof("Guild %s has a new relay key. The bot reads its user binding again.", guildId);
        }
    }

    /**
     * True when the last read of the key of the guild showed a user binding.
     *
     * <p>The method never waits for the relay: each call to a world asks it on the thread of
     * the caller, and many callers have a time limit that a key read would pass. It answers
     * from the last read. When that read is older than {@link #RECHECK}, or older than
     * {@link #RETRY} for a key with a binding and for a key that no read gave an answer for,
     * the method starts a new read on a thread of its own. A guild has one read at a time,
     * and the read ends after {@link #READ_LIMIT}.
     *
     * <p>A guild that no read gave an answer for is not refused. A failed read changes
     * nothing: a key with a binding stays refused, and a key with no known binding is not
     * refused. A relay that is down thus does not stop a correct guild.
     */
    public boolean refuses(GuildConfig guild) {
        if (guild == null || guild.guildId == null) return false;
        String guildId = guild.guildId;
        boolean refused = bound.contains(guildId);
        if (core != null && readers != null && readIsDue(guildId)) startRead(guild);
        return refused;
    }

    /** Starts one key read of the guild, unless a read of that guild waits or runs. */
    private void startRead(GuildConfig guild) {
        String guildId = guild.guildId;
        if (!reading.add(guildId)) return;
        try {
            readers.execute(() -> {
                try {
                    record(guildId, core.getKeyInfo(guild, READ_LIMIT));
                } catch (RuntimeException e) {
                    log.debugf("Could not read the key of guild %s again: %s", guildId, e.getMessage());
                } finally {
                    reading.remove(guildId);
                }
            });
        } catch (RuntimeException e) {
            // The executor refuses a read while the bot stops.
            reading.remove(guildId);
        }
    }

    /** True for one caller when the time of the next key read of the guild came. */
    private boolean readIsDue(String guildId) {
        Instant now = clock.instant();
        boolean[] due = {false};
        nextRead.compute(guildId, (id, next) -> {
            if (next != null && next.isAfter(now)) return next;
            due[0] = true;
            return now.plus(RETRY);
        });
        return due[0];
    }
}
