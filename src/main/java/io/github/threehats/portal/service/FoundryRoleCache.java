package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigChanged;
import io.github.threehats.portal.persistence.LinkMethod;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.RelayException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.TransactionPhase;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The current Foundry role of each linked Foundry user.
 *
 * <p>The bot reads a role with {@code GET /user?id=} at most once in 5 minutes for each user.
 * The call has no {@code userId}, thus it has GM authority. A user that the module says it
 * does not have reads as gone, and its link gives no access.
 *
 * <p>When the read fails or is slow, the answer for a code link is the last role the bot
 * knows: the copy that is older than 5 minutes, or the role that the link stored. A world
 * that is offline is such a failure. Each read that gives a different role stores it in the
 * link, thus the stored role is the role of the last good read. A last known role of 3 or 4
 * counts for 1 hour after its read. After that the role is unknown, because the GM can have
 * a lower role now, and the link gives the player level until a read succeeds. The bot does
 * not store the time of a read, thus the stored role of a link is as old as the link.
 *
 * <p>A GM link gets no last known role. Its role is unknown, and the link gives no access
 * until a read succeeds. Its Foundry user can have role 3 or 4 now, and the module gives GM
 * authority to each call that sends the {@code userId} of such a user.
 */
@ApplicationScoped
public class FoundryRoleCache {

    private static final Logger log = Logger.getLogger(FoundryRoleCache.class);

    static final Duration TTL = Duration.ofMinutes(5);

    /** A Discord interaction has 3 seconds. All callers of one read wait this long in total. */
    static final long WAIT_MS = 1500;

    /** After a failed read, the bot starts no new read for this long. */
    static final Duration RETRY_AFTER = Duration.ofSeconds(30);

    /** A last known role of 3 or 4 gives the GM level for this long after its read. */
    static final Duration STALE_GM = Duration.ofHours(1);

    /** The module text for a user id that the world does not have. */
    private static final String USER_NOT_FOUND = "user not found";

    private static final int READ_THREADS = 4;

    /**
     * The longest time of one role read. All guilds share the read threads, thus a relay that
     * does not answer must not hold a thread for the read timeout of the relay client.
     */
    static final Duration READ_LIMIT = Duration.ofSeconds(5);

    @Inject FoundryCoreClient core;
    @Inject UserMappingRepository links;

    private Clock clock = Clock.systemUTC();
    private ExecutorService ownExecutor;
    private Executor executor;

    /** The last read for each user. A null role means that the user is gone. */
    private final Map<String, Entry> roles = new ConcurrentHashMap<>();
    private final Map<String, Read> reads = new ConcurrentHashMap<>();
    private final Map<String, Instant> failures = new ConcurrentHashMap<>();

    private record Entry(Integer role, Instant readAt) {}

    /**
     * The answer of a role lookup.
     *
     * @param role  the Foundry role, or null when the user is gone or the role is unknown
     * @param known false when the bot has no role that it can use for the link now
     */
    public record Lookup(Integer role, boolean known) {

        /** The world does not have the user any more. */
        public static final Lookup GONE = new Lookup(null, true);

        /** A link whose role the bot could not read in time, and that has no last known role to use. */
        public static final Lookup UNKNOWN = new Lookup(null, false);

        /** A role, or {@link #GONE} for null. */
        public static Lookup of(Integer role) {
            return role == null ? GONE : new Lookup(role, true);
        }
    }

    private record Read(CompletableFuture<Entry> result, Instant deadline) {}

    public FoundryRoleCache() {
    }

    /** Builds a cache around a client, for a test that needs no container. */
    FoundryRoleCache(FoundryCoreClient core, Clock clock, Executor executor) {
        this.core = core;
        this.clock = clock;
        this.executor = executor;
    }

    /** As above, with the store of the links. */
    FoundryRoleCache(FoundryCoreClient core, UserMappingRepository links, Clock clock, Executor executor) {
        this(core, clock, executor);
        this.links = links;
    }

    @PostConstruct
    void start() {
        AtomicInteger count = new AtomicInteger();
        ownExecutor = Executors.newFixedThreadPool(READ_THREADS, runnable -> {
            Thread thread = new Thread(runnable, "foundry-role-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        executor = ownExecutor;
    }

    @PreDestroy
    void stop() {
        if (ownExecutor != null) {
            ownExecutor.shutdownNow();
        }
    }

    /**
     * The role of the linked user. A copy older than 5 minutes waits for a new read, at most
     * 1.5 seconds from the start of that read.
     *
     * @return the role, {@link Lookup#GONE} when the world does not have the user any more, or
     *         {@link Lookup#UNKNOWN} when the read gave no new role and the link has no last
     *         known role that counts
     */
    public Lookup role(GuildConfig guild, UserMapping link) {
        String key = key(guild, link.foundryUserId);
        Entry entry = roles.get(key);
        if (fresh(entry)) {
            return Lookup.of(entry.role());
        }
        if (failedRecently(key)) {
            return lastKnown(entry, link);
        }
        Read read = refresh(guild, link, key);
        long waitMs = Math.max(0, Duration.between(clock.instant(), read.deadline()).toMillis());
        try {
            return Lookup.of(read.result().get(waitMs, TimeUnit.MILLISECONDS).role());
        } catch (Exception e) {
            return lastKnown(entry, link);
        }
    }

    /**
     * The role of the linked user, with no wait. A copy older than 5 minutes starts a new
     * read for the next call.
     *
     * @return the role, {@link Lookup#GONE} when the world does not have the user any more, or
     *         {@link Lookup#UNKNOWN} when the read gave no new role and the link has no last
     *         known role that counts
     */
    public Lookup cachedRole(GuildConfig guild, UserMapping link) {
        String key = key(guild, link.foundryUserId);
        Entry entry = roles.get(key);
        if (fresh(entry)) {
            return Lookup.of(entry.role());
        }
        if (!failedRecently(key)) {
            refresh(guild, link, key);
        }
        return lastKnown(entry, link);
    }

    /**
     * A pairing of a guild forgets the roles of that guild. This runs after the transaction of
     * the change ends: a read that starts before the commit can ask the previous relay, and its
     * answer must not stay.
     *
     * <p>A change that keeps the relay, such as a new channel, keeps the roles. It does not
     * change a Foundry role, and without its copy a GM has only the stored role, which counts
     * for 1 hour after the link.
     */
    void onGuildChanged(@Observes(during = TransactionPhase.AFTER_COMPLETION) GuildConfigChanged change) {
        if (change.relayChanged()) {
            dropGuild(change.guildId());
        }
    }

    /** Forgets the role of one Foundry user of the world of the guild. Use this when its link goes. */
    public void dropUser(GuildConfig guild, String foundryUserId) {
        String key = key(guild, foundryUserId);
        reads.remove(key);
        roles.remove(key);
        failures.remove(key);
    }

    /** Forgets each role of the guild. */
    public void dropGuild(String guildId) {
        String prefix = guildId + "|";
        reads.keySet().removeIf(key -> key.startsWith(prefix));
        roles.keySet().removeIf(key -> key.startsWith(prefix));
        failures.keySet().removeIf(key -> key.startsWith(prefix));
    }

    private boolean fresh(Entry entry) {
        return entry != null && entry.readAt().plus(TTL).isAfter(clock.instant());
    }

    private boolean failedRecently(String key) {
        Instant failedAt = failures.get(key);
        return failedAt != null && failedAt.plus(RETRY_AFTER).isAfter(clock.instant());
    }

    private Lookup lastKnown(Entry entry, UserMapping link) {
        if (link.method == LinkMethod.GM) {
            return Lookup.UNKNOWN;
        }
        Integer role;
        Instant readAt;
        if (entry != null) {
            role = entry.role();
            readAt = entry.readAt();
        } else {
            role = link.foundryRole == null ? 0 : (int) link.foundryRole;
            readAt = link.verifiedAt == null ? null : link.verifiedAt.toInstant(ZoneOffset.UTC);
        }
        boolean gm = role != null && role >= CallerLink.ASSISTANT_GM;
        if (gm && (readAt == null || !readAt.plus(STALE_GM).isAfter(clock.instant()))) {
            return Lookup.UNKNOWN;
        }
        return Lookup.of(role);
    }

    /** Starts one read for the user of the link, or joins the read that runs. */
    private Read refresh(GuildConfig guild, UserMapping link, String key) {
        String foundryUserId = link.foundryUserId;
        Short storedRole = link.foundryRole;
        Read running = reads.get(key);
        if (running != null) {
            return running;
        }
        Read read = new Read(new CompletableFuture<>(), clock.instant().plusMillis(WAIT_MS));
        running = reads.putIfAbsent(key, read);
        if (running != null) {
            return running;
        }
        try {
            executor.execute(() -> run(guild, foundryUserId, storedRole, key, read));
        } catch (RejectedExecutionException e) {
            reads.remove(key, read);
            read.result().completeExceptionally(e);
        }
        return read;
    }

    private void run(GuildConfig guild, String foundryUserId, Short storedRole, String key, Read read) {
        try {
            Entry entry = read(guild, foundryUserId);
            // dropGuild removes the read, and then the answer can be of the previous relay.
            if (reads.get(key) == read) {
                roles.put(key, entry);
                failures.remove(key);
                store(guild, foundryUserId, storedRole, entry.role());
            }
            read.result().complete(entry);
        } catch (RuntimeException e) {
            // A failure of the previous relay must not stop the reads on the relay of the guild.
            if (reads.get(key) == read) {
                failures.put(key, clock.instant());
            }
            read.result().completeExceptionally(e);
        } finally {
            reads.remove(key, read);
        }
    }

    /**
     * Stores a role that is different from the role in the link. A user that is gone keeps the
     * stored role: a fresh read answers for such a user, and the stored role has an age limit.
     */
    private void store(GuildConfig guild, String foundryUserId, Short storedRole, Integer role) {
        if (links == null || role == null || (storedRole != null && storedRole.intValue() == role)) {
            return;
        }
        try {
            links.saveFoundryRole(guild.guildId, guild.clientId, foundryUserId, role);
        } catch (RuntimeException e) {
            log.warnf("Could not store the Foundry role of a linked user in guild %s: %s",
                guild.guildId, e.getMessage());
        }
    }

    private Entry read(GuildConfig guild, String foundryUserId) {
        JsonNode user;
        try {
            user = core.getUser(guild, foundryUserId, READ_LIMIT);
        } catch (RelayException e) {
            if (userNotFound(e)) {
                return new Entry(null, clock.instant());
            }
            log.debugf("Role read for a linked user in guild %s failed (HTTP %d): %s",
                guild.guildId, e.getHttpStatus(), e.getMessage());
            throw e;
        }
        if (user == null || !user.hasNonNull("role")) {
            return new Entry(null, clock.instant());
        }
        return new Entry(user.path("role").asInt(), clock.instant());
    }

    /**
     * True when the module says that the world does not have the user. The HTTP status is no
     * proof: the relay answers 404 also for a world that is not connected.
     */
    public static boolean userNotFound(RelayException e) {
        return String.valueOf(e.getMessage()).trim().toLowerCase(Locale.ROOT).startsWith(USER_NOT_FOUND);
    }

    private static String key(GuildConfig guild, String foundryUserId) {
        return guild.guildId + "|" + guild.clientId + "|" + foundryUserId;
    }
}
