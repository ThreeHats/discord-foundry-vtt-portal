package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.Emojis;
import io.github.threehats.portal.format.EncounterEmbeds;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Markdown;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.service.ActiveActorService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Builds the party roster that {@link PartyHub} shows.
 *
 * <p>The party is the player character of every Foundry user of the world, online or
 * offline. The list therefore starts at {@code GET /users}, which names every user and the
 * character that Foundry assigned to them. A user with no assigned character falls back to
 * the character that the Discord link of that user holds.
 *
 * <p>The list does not start at the Discord link table. From there, a Foundry user with no
 * Discord link would not show, two Discord accounts linked to the same Foundry user would
 * show twice, and a GM with no assigned character would show any NPC of the world.
 */
@ApplicationScoped
public class PartyCommands {

    private static final Logger log = Logger.getLogger(PartyCommands.class);

    /** The roster never grows past this. */
    static final int MAX_MEMBERS = 20;

    /**
     * The length of the rows of one roster together. A Discord panel holds 4000 characters
     * of text, and the names and the conditions come from the world with no limit. The rest
     * of the panel has room beside this text.
     */
    static final int MAX_ROSTER_TEXT = 3000;

    /**
     * The length of a character name and of a user name in a row. With these two limits, the
     * first line and the meter of a row fit in the row of a full roster.
     */
    static final int MAX_NAME = 60;
    static final int MAX_USER_NAME = 40;

    /** The length of the name of one condition that has no icon. */
    private static final int MAX_CONDITION_NAME = 30;

    /** The room that the count of the conditions that do not show can use. */
    private static final int COUNT_ROOM = 5;

    /** Sheet reads that run at the same time, for every roster together. */
    private static final int READ_THREADS = 8;

    /**
     * Sheet reads of one guild that run at the same time. The number is half of the pool,
     * thus a guild whose relay does not answer cannot hold each thread.
     *
     * <p>The reads of one roster end at one deadline of 4 seconds. A party of 20 with a sheet read of 1
     * second thus shows 12 rows of 20, and the other rows say that the world did not answer.
     * A party of 8 gets each row while a sheet read needs less than about 1.8 seconds.
     */
    static final int GUILD_READS = 4;

    /**
     * The shortest time that a relay read can have. With less time before the deadline, the
     * read does not start. A limit of zero means no limit to the HTTP client.
     */
    private static final long MIN_READ_MS = 50;

    /** The reads in flight for each guild id. One entry for each guild that opened a roster. */
    private final Map<String, Semaphore> guildReads = new ConcurrentHashMap<>();

    @Inject FoundryCoreClient coreClient;
    @Inject FoundryDnd5eClient dnd5eClient;
    @Inject UserMappingRepository userMappingRepo;

    /** The pool that reads the sheets of a roster. */
    Executor readers;
    private ExecutorService ownReaders;

    @PostConstruct
    void start() {
        AtomicInteger count = new AtomicInteger();
        ownReaders = Executors.newFixedThreadPool(READ_THREADS, runnable -> {
            Thread thread = new Thread(runnable, "party-row-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        readers = ownReaders;
    }

    @PreDestroy
    void stop() {
        if (ownReaders != null) {
            ownReaders.shutdownNow();
        }
    }

    /**
     * One party member.
     *
     * @param userId    the Foundry user id, which is the claim the bot reads the sheet with
     * @param userName  the Foundry user name, which the roster shows
     * @param actorUuid the character of that user
     */
    public record PartyMember(String userId, String userName, String actorUuid) {}

    /**
     * One row of the roster.
     *
     * @param member the member
     * @param name   the name of the character, or null when the bot could not read it
     * @param text   the row as Discord markdown
     */
    public record Row(PartyMember member, String name, String text) {}

    /** The text when the world holds no party member. */
    static final String NO_MEMBERS = "No Foundry user of this world has a character. Assign one in Foundry, "
            + "or ask the players to run `/link`.";

    // ------------------------------------------------------------------ roster

    /** The roster as Discord markdown: two lines per member. */
    static String text(List<Row> rows) {
        if (rows.isEmpty()) return NO_MEMBERS;
        StringBuilder sb = new StringBuilder();
        rows.forEach(row -> sb.append(row.text()).append('\n'));
        return sb.toString().stripTrailing();
    }

    /**
     * One row per member, in the order of the party.
     *
     * <p>Every row carries the name, the hit points and the conditions.
     */
    public List<Row> roster(GuildConfig guild) {
        // The caller is a thread of the event pool that each guild shares. One deadline
        // therefore limits the user list read and each sheet read together. The caller
        // acknowledged the interaction before this call, thus the deadline is only the time
        // that a user accepts to wait for the panel.
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(rosterTimeoutMs);
        List<PartyMember> members = members(guild, deadline);
        // One sheet read per member, and every read waits on the relay. In series a party
        // of twenty spends twenty round trips before the panel draws. The reads therefore
        // run together on the reader pool, and the rows keep the order of the party.
        Semaphore inFlight = guildReads.computeIfAbsent(guild.guildId, id -> new Semaphore(GUILD_READS));
        // A small party has more room for each row than a full one.
        int rowText = MAX_ROSTER_TEXT / Math.max(1, members.size());
        List<Read> reads = new ArrayList<>(members.size());
        for (PartyMember member : members) {
            reads.add(startRead(guild, member, rowText, inFlight, deadline));
        }
        List<Row> out = new ArrayList<>(members.size());
        for (int i = 0; i < members.size(); i++) {
            out.add(rowBy(reads.get(i), members.get(i), inFlight, deadline));
        }
        return out;
    }

    /**
     * One sheet read that holds a place of its guild.
     *
     * @param row   the result of the read
     * @param taken true when the pool thread started the read, or when the roster stopped the
     *              wait for it. The side that sets the mark releases the place. A read that
     *              the roster took never runs, thus it cannot release its place itself.
     */
    private record Read(CompletableFuture<Row> row, AtomicBoolean taken) {}

    /**
     * Starts the read of one row when the guild has a free place.
     *
     * <p>This thread waits for the place, not a thread of the pool. A read that waits in the
     * pool would hold a thread that a different guild needs.
     *
     * @return the read, or null when no place came free before the deadline
     */
    private Read startRead(GuildConfig guild, PartyMember member, int rowText, Semaphore inFlight,
                           long deadline) {
        try {
            if (!inFlight.tryAcquire(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                return null;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        AtomicBoolean taken = new AtomicBoolean();
        try {
            return new Read(CompletableFuture.supplyAsync(() -> {
                if (!taken.compareAndSet(false, true)) {
                    return null;
                }
                try {
                    return row(guild, member, rowText, deadline);
                } finally {
                    inFlight.release();
                }
            }, readers), taken);
        } catch (RejectedExecutionException e) {
            inFlight.release();
            return null;
        }
    }

    /** The row of a read, or the slow row when the read did not end before the deadline. */
    private static Row rowBy(Read read, PartyMember member, Semaphore inFlight, long deadline) {
        if (read == null) return slowRow(member);
        try {
            return read.row().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // The row is late or has a fault. The member gets the slow row.
        }
        // A read that still waits for a pool thread gives its place back here.
        if (read.taken().compareAndSet(false, true)) {
            inFlight.release();
        }
        return slowRow(member);
    }

    /**
     * How long the user list read and the sheet reads of one roster can take together. A
     * later row says that it is late.
     */
    long rosterTimeoutMs = 4000;

    /** The time that a relay read can take before the deadline, or null when it is too short. */
    private static Duration timeLeft(long deadline) {
        long ms = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        return ms < MIN_READ_MS ? null : Duration.ofMillis(ms);
    }

    /** The row of a member whose sheet did not arrive in time. */
    private static Row slowRow(PartyMember member) {
        return new Row(member, null, firstLine("?", member) + "The world did not answer in time.");
    }

    /**
     * One member as two lines: the character and the user, then the meter and the conditions.
     *
     * <p>The sheet read carries the id of the owning user as the claim, so the bot never
     * reads a character with more authority than the owner of that character holds.
     *
     * <p>The read ends at the deadline of its roster. The read timeout of the relay client is
     * much longer, and a read that waits for it holds a thread of the pool that each guild
     * shares.
     *
     * @param rowText the most characters that the row can have. The method cuts a row only
     *                between two parts. A cut inside the tag of an icon or inside a marker
     *                shows as raw text in Discord.
     */
    private Row row(GuildConfig guild, PartyMember member, int rowText, long deadline) {
        Duration limit = timeLeft(deadline);
        if (limit == null) {
            return slowRow(member);
        }
        JsonNode actor;
        try {
            actor = dnd5eClient.getActorDetails(guild, member.actorUuid(), member.userId(), limit);
        } catch (RuntimeException e) {
            log.debugf("Could not read %s for party member %s: %s",
                    member.actorUuid(), member.userName(), e.getMessage());
            return new Row(member, null, firstLine("?", member) + "The bot could not read this character.");
        }
        JsonNode data = actor.path("data");
        JsonNode stats = data.path("stats");
        String name = EmbedFactory.text(stats, "name", member.userName());
        JsonNode hp = stats.path("hp");
        int current = EmbedFactory.asInt(hp, "value", 0);
        int max = EmbedFactory.asInt(hp, "max", 0);

        StringBuilder sb = new StringBuilder(firstLine(Markdown.escape(name, MAX_NAME), member));
        String bar = EmbedFactory.hpBar(current, max);
        sb.append(bar.isEmpty() ? "No hit points" : bar);
        String conditions = conditions(data.path("conditions"), rowText - sb.length() - 2);
        if (!conditions.isEmpty()) {
            sb.append("  ").append(conditions);
        }
        return new Row(member, name, sb.toString());
    }

    /**
     * The first line of a row: the character in bold, then the user. A player gives both
     * names, thus the caller gives the character name with the Markdown escape.
     */
    private static String firstLine(String name, PartyMember member) {
        return "**" + name + "** *(" + Markdown.escape(member.userName(), MAX_USER_NAME) + ")*\n";
    }

    /**
     * The conditions of a member in {@code room} characters at most.
     *
     * <p>The text is that of {@link EncounterEmbeds#conditionLabels}: the icons, then the
     * names of the conditions that have no icon. An icon or a name goes in whole or not at
     * all. A count such as {@code +3} tells how many conditions do not show.
     */
    static String conditions(JsonNode conditions, int room) {
        if (!conditions.isArray()) return "";
        List<String> icons = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (JsonNode cond : conditions) {
            String label = EmbedFactory.text(cond, "name", EmbedFactory.text(cond, "id", ""));
            if (label.isBlank()) continue;
            String icon = Emojis.condition(EncounterEmbeds.conditionKey(cond));
            if (icon.isEmpty()) {
                names.add(Markdown.escape(label.strip(), MAX_CONDITION_NAME));
            } else {
                icons.add(icon);
            }
        }
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (String icon : icons) {
            if (out.length() + icon.length() + COUNT_ROOM > room) break;
            out.append(icon);
            shown++;
        }
        if (shown == icons.size() && !names.isEmpty()) {
            String open = out.isEmpty() ? "*[" : " *[";
            String close = "]*";
            StringBuilder list = new StringBuilder();
            for (String name : names) {
                String next = (list.isEmpty() ? "" : ", ") + name;
                int length = out.length() + open.length() + list.length() + next.length() + close.length();
                if (length + COUNT_ROOM > room) break;
                list.append(next);
                shown++;
            }
            if (!list.isEmpty()) out.append(open).append(list).append(close);
        }
        int hidden = icons.size() + names.size() - shown;
        if (hidden > 0) {
            out.append(out.isEmpty() ? "+" : " +").append(hidden);
        }
        return out.length() <= room ? out.toString() : "";
    }

    /**
     * The player character of every Foundry user, with no repeats.
     *
     * <p>Foundry's own assignment wins, because that is what "the character of this user"
     * means to everyone at the table. A user with none falls back to the character that the
     * Discord link of that user holds, which is the one {@code /sheet} acts on.
     *
     * <p>Two users can share one character, and one user can hold two Discord accounts. The
     * uuid set drops the repeat either way.
     *
     * @param deadline the {@link System#nanoTime} at which the user list read must end
     */
    private List<PartyMember> members(GuildConfig guild, long deadline) {
        Map<String, String> linked = linkedActors(guild);
        List<PartyMember> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Duration limit = timeLeft(deadline);
        List<JsonNode> users = limit == null ? List.of() : coreClient.usersOrEmpty(guild, limit);
        for (JsonNode user : users) {
            String name = EmbedFactory.text(user, "name", "").trim();
            if (name.isEmpty() || runsTheWorld(user)) {
                continue;
            }
            String id = EmbedFactory.text(user, "id", EmbedFactory.text(user, "_id", ""));
            if (id.isEmpty()) {
                continue;
            }
            String uuid = ActiveActorService.assignedCharacterUuid(user.path("character"));
            if (uuid == null) {
                uuid = linked.get(id);
            }
            if (uuid == null || uuid.isBlank()) {
                continue;
            }
            if (!seen.add(uuid)) {
                continue;
            }
            out.add(new PartyMember(id, name, uuid));
            if (out.size() >= MAX_MEMBERS) {
                break;
            }
        }
        return out;
    }

    /**
     * True when the user runs the world rather than plays in it.
     *
     * <p>A Gamemaster user often carries an assigned actor that is a creature they drive,
     * and that creature is not a party member. The test reads the Foundry role rather than
     * {@code isGM}, because Foundry counts an Assistant Gamemaster as a GM and an assistant
     * usually does play a character.
     *
     * @param user one row of {@code GET /users}
     */
    private static boolean runsTheWorld(JsonNode user) {
        JsonNode role = user.path("role");
        if (role.isNumber()) {
            return role.asInt() >= 4;
        }
        return user.path("isGM").asBoolean(false);
    }

    /** The chosen character of every linked Discord account, keyed by Foundry user id. */
    private Map<String, String> linkedActors(GuildConfig guild) {
        Map<String, String> out = new HashMap<>();
        for (UserMapping mapping : userMappingRepo.findVerifiedInWorld(guild.guildId, guild.clientId)) {
            if (mapping.foundryUserId == null || mapping.activeActorUuid == null
                    || mapping.activeActorUuid.isBlank()) {
                continue;
            }
            out.putIfAbsent(mapping.foundryUserId, mapping.activeActorUuid);
        }
        return out;
    }
}
