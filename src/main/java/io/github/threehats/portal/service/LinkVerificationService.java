package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.persistence.UserMappingRepository.Stored;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.quarkus.runtime.ShutdownEvent;
import io.vertx.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Links a Discord user to a Foundry user with a code that the user types in Foundry.
 *
 * <p>The bot shows the code only to the Discord user, and sends a free-text prompt to the
 * Foundry user. The link is stored only when the answer is the code and the Foundry server
 * says that the target user wrote it. A GM can answer a prompt for its target, thus the
 * author check is the proof, not the code alone.
 *
 * <p>One link needs no code: the Discord member who paired the relay may link once to a
 * Foundry user with role 3 or 4, while the interaction of the pairing lives and the world has
 * no link to such a user. The relay owner approved a key with GM authority for this member,
 * and the key request says so. Every other link needs the code or a GM.
 *
 * <p>The relay calls of this class send no {@code userId}. A pairing key is not bound to a
 * Foundry user, thus these calls have GM authority, and the module does not hide the answer.
 */
@ApplicationScoped
public class LinkVerificationService {

    private static final Logger log = Logger.getLogger(LinkVerificationService.class);

    /** No 0/O, 1/I/L: a user copies the code by eye. */
    static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    static final int CODE_LENGTH = 6;

    public static final int PROMPT_TIMEOUT_SECONDS = 600;

    /** The module marks the prompt expired. This margin covers a GM browser that went away. */
    private static final Duration DEADLINE_MARGIN = Duration.ofSeconds(30);

    static final int MAX_STARTS = 3;
    static final Duration START_WINDOW = Duration.ofMinutes(10);

    private static final Duration USER_LIST_TTL = Duration.ofSeconds(60);
    private static final long POLL_INTERVAL_MS = 5000;

    @Inject FoundryCoreClient core;
    @Inject UserMappingRepository links;
    @Inject Vertx vertx;

    private Clock clock = Clock.systemUTC();
    private final SecureRandom random = new SecureRandom();

    /**
     * The open request of each Discord user and of each target Foundry user. The value is the
     * prompt id of the request, or the slot name of a request whose prompt is not sent yet. A
     * request frees only the entries that hold its own value: a check of a request that ended
     * can run late, when the same member already has a new request.
     */
    private final Map<String, String> openDiscordUsers = new HashMap<>();
    private final Map<String, String> openTargets = new HashMap<>();
    private long slotCount;
    private final Map<String, Deque<Instant>> starts = new HashMap<>();
    private final Map<String, CachedUsers> userLists = new ConcurrentHashMap<>();
    private final Map<String, Watch> watches = new ConcurrentHashMap<>();

    public LinkVerificationService() {
    }

    /** Builds a service around fakes, for a test that needs no container. */
    LinkVerificationService(FoundryCoreClient core, UserMappingRepository links, Clock clock) {
        this.core = core;
        this.links = links;
        this.clock = clock;
    }

    /** A Foundry user as the link flow shows it. */
    public record FoundryUser(String id, String name, int role) {}

    /** A link request that waits for the answer in Foundry. */
    public record PendingLink(GuildConfig guild, String discordUserId, String foundryUserId,
                              String foundryUserName, String code, String promptId,
                              Instant deadline) {

        /** The code is a secret: it never goes into a log line or an exception text. */
        @Override
        public String toString() {
            return "PendingLink[guild=" + guild.guildId + ", discordUser=" + discordUserId
                + ", foundryUser=" + foundryUserId + ", prompt=" + promptId + "]";
        }
    }

    /** The answer to a start: a pending link, or the reason for a refusal. */
    public record Start(PendingLink pending, String refusal) {
        static Start refused(String reason) {
            return new Start(null, reason);
        }

        public boolean started() {
            return pending != null;
        }
    }

    public enum Result {
        PENDING, LINKED, WRONG_CODE, OTHER_RESPONDER, EXPIRED, OLD_MODULE, USER_GONE, FAILED,
        NOT_A_PLAYER, NOT_A_GM, HELD, PAIRING_CLOSED, GUILD_CHANGED
    }

    /** The state of a link request after one check. */
    public record Outcome(Result result, String message) {
        public boolean done() {
            return result != Result.PENDING;
        }
    }

    private record CachedUsers(List<FoundryUser> users, Instant fetchedAt) {}

    /** A request that {@link #watch} checks: its timer, and the receiver of its outcome. */
    private record Watch(PendingLink pending, long timerId, Consumer<Outcome> done) {}

    /**
     * The member who paired the relay may link once with no code, in this world, until then.
     * A null world is a pairing with no world online: the first world that the guild chooses
     * binds the grant.
     */
    private record PairingGrant(String clientId, String discordUserId, Instant until) {}

    private final Map<String, PairingGrant> pairings = new ConcurrentHashMap<>();

    /** The name and the current role of a Foundry user, or the reason that the read failed. */
    private record UserRead(String name, int role, Outcome refusal) {}

    /**
     * Sends the prompt for a new link request.
     *
     * <p>A Discord user can have one open request, a Foundry user can be the target of one
     * open request, and a Discord user can start {@value #MAX_STARTS} requests in 10 minutes.
     * Without these limits, any member could send prompts to any Foundry user.
     */
    public Start start(GuildConfig guild, String discordUserId, String discordName, String discordUsername,
                       FoundryUser target) {
        String targetKey = targetKey(guild, target.id());
        String slot;
        Instant startedAt;
        synchronized (this) {
            if (openDiscordUsers.containsKey(discordUserId)) {
                return Start.refused("You already have an open link request. Type its code in "
                    + "Foundry, or wait until it expires.");
            }
            if (openTargets.containsKey(targetKey)) {
                return Start.refused("Another link request for this Foundry user is open. "
                    + "Try again in a few minutes.");
            }
            Instant now = clock.instant();
            Instant cutoff = now.minus(START_WINDOW);
            starts.values().removeIf(times -> times.isEmpty() || !times.peekLast().isAfter(cutoff));
            Deque<Instant> recent = starts.computeIfAbsent(discordUserId, k -> new ArrayDeque<>());
            while (!recent.isEmpty() && !recent.peekFirst().isAfter(cutoff)) {
                recent.removeFirst();
            }
            if (recent.size() >= MAX_STARTS) {
                return Start.refused("You started " + MAX_STARTS + " link requests in the last "
                    + START_WINDOW.toMinutes() + " minutes. Try again later.");
            }
            recent.addLast(now);
            startedAt = now;
            // A prompt id of the relay never starts with a space, thus it is never a slot name.
            slot = " slot " + ++slotCount;
            openDiscordUsers.put(discordUserId, slot);
            openTargets.put(targetKey, slot);
        }

        String code = newCode();
        String question = "Discord user " + discordName + " (@" + discordUsername + ") wants to link to this Foundry user. "
            + "Type the code from Discord only if you started this.";
        String promptId;
        try {
            JsonNode created = FoundryRelayClient.unwrap(core.createPrompt(
                guild, List.of(target.id()), question, PROMPT_TIMEOUT_SECONDS, "gm-only"));
            promptId = created.path("id").asText("");
        } catch (RelayException e) {
            cancelStart(discordUserId, targetKey, slot, startedAt);
            log.warnf("Link prompt failed for guild %s: %s", guild.guildId, e.getMessage());
            return Start.refused(Texts.FOUNDRY_UNREACHABLE);
        }
        if (promptId.isBlank()) {
            cancelStart(discordUserId, targetKey, slot, startedAt);
            return Start.refused("Foundry did not accept the prompt. Try again.");
        }
        synchronized (this) {
            openDiscordUsers.replace(discordUserId, slot, promptId);
            openTargets.replace(targetKey, slot, promptId);
        }

        PendingLink pending = new PendingLink(guild, discordUserId, target.id(), target.name(), code,
            promptId, clock.instant().plusSeconds(PROMPT_TIMEOUT_SECONDS).plus(DEADLINE_MARGIN));
        log.infof("Link prompt %s sent for guild %s to Foundry user %s", promptId, guild.guildId, target.id());
        return new Start(pending, null);
    }

    /**
     * Reads the prompt status once. A final outcome closes the request, and only
     * {@link Result#LINKED} stores a link.
     */
    public Outcome check(PendingLink pending) {
        Outcome outcome = evaluate(pending);
        if (outcome.done()) {
            release(pending.discordUserId(), targetKey(pending.guild(), pending.foundryUserId()), pending.promptId());
            log.infof("Link prompt %s for guild %s ended: %s",
                pending.promptId(), pending.guild().guildId, outcome.result());
        }
        return outcome;
    }

    private Outcome evaluate(PendingLink pending) {
        boolean late = clock.instant().isAfter(pending.deadline());
        JsonNode status;
        try {
            status = core.getPromptStatus(pending.guild(), pending.promptId());
        } catch (RelayException e) {
            if (late) return expired();
            // The relay refuses the key of the request: a pairing replaced the key, or the key
            // is gone. A request that no watch held at the pairing ends here.
            if (e.getHttpStatus() == 401 || e.getHttpStatus() == 403) return guildChanged();
            log.debugf("Link prompt %s status read failed: %s", pending.promptId(), e.getMessage());
            return new Outcome(Result.PENDING, null);
        }

        JsonNode answer = null;
        for (JsonNode response : status.path("responses")) {
            if (pending.foundryUserId().equals(response.path("targetId").asText())) {
                answer = response;
                break;
            }
        }
        if (answer == null || !answer.path("responded").asBoolean(false)) {
            if (late || "expired".equals(status.path("status").asText())) return expired();
            return new Outcome(Result.PENDING, null);
        }

        if (!answer.has("respondedById")) {
            return new Outcome(Result.OLD_MODULE, "The Foundry module in this world cannot "
                + "prove who answered. A GM must update the Foundry REST API module to 4.0.0 or "
                + "later. The bot did not store a link.");
        }
        if (!pending.foundryUserId().equals(answer.path("respondedById").asText(null))) {
            return new Outcome(Result.OTHER_RESPONDER, "Another Foundry user answered the "
                + "prompt. The bot did not store a link. Run `/link` again, log in to Foundry as "
                + pending.foundryUserName() + ", and type the new code there.");
        }
        String typed = answer.path("value").asText("").trim();
        if (!typed.equalsIgnoreCase(pending.code())) {
            return new Outcome(Result.WRONG_CODE, "The code typed in Foundry is not correct. "
                + "The bot did not store a link. Run `/link` again to get a new code.");
        }

        JsonNode user;
        try {
            user = core.getUser(pending.guild(), pending.foundryUserId());
        } catch (RelayException e) {
            if (FoundryRoleCache.userNotFound(e)) {
                return userGone();
            }
            log.warnf("Link prompt %s: role read failed: %s", pending.promptId(), e.getMessage());
            return new Outcome(Result.FAILED, "The code is correct, but the bot could not read "
                + "the Foundry user. The bot did not store a link. Run `/link` again.");
        }
        if (user == null || !user.hasNonNull("role")) return userGone();
        String name = user.path("name").asText(pending.foundryUserName());
        // The relay of the request gave the proof. The guild can have a new pairing since the start.
        boolean saved = links.saveCodeLinkOfPairing(pending.guild(), pending.discordUserId(),
            pending.foundryUserId(), name, user.path("role").asInt());
        if (!saved) return guildChanged();
        return new Outcome(Result.LINKED, "Your Discord account now has a link to the Foundry user "
            + name + ".");
    }

    /** True for Player (1) and Trusted Player (2), the roles that a GM can link. */
    public static boolean isPlayerRole(int role) {
        return role == 1 || role == 2;
    }

    /**
     * Stores a link that a GM makes for a Discord member, with no code. The link is stored only
     * if the guild still has the pairing and the world of {@code guild}.
     *
     * <p>The bot reads the role again, because the list that the GM chose from can be old. A
     * link to a user with role 0, 3 or 4 is refused: a link to a Foundry GM always needs the
     * code.
     */
    public Outcome gmLink(GuildConfig guild, String discordUserId, String foundryUserId, String linkedBy) {
        UserRead user = readUser(guild, foundryUserId, "GM link");
        if (user.refusal() != null) return user.refusal();
        if (!isPlayerRole(user.role())) {
            return new Outcome(Result.NOT_A_PLAYER, user.name() + " does not have the Player or Trusted "
                + "Player role in Foundry. A GM can link only these roles. For other roles, the "
                + "member must run `/link` and type the code in Foundry.");
        }
        // The relay of the read gave the role. The guild can have a new pairing since the read.
        Stored stored = links.saveGmLinkOfPairing(guild, discordUserId, foundryUserId, user.name(), user.role(),
            linkedBy);
        if (stored == Stored.GUILD_CHANGED) return guildChanged("Link the member again.");
        if (stored == Stored.HELD) return held(user.name());
        log.infof("GM link in guild %s to Foundry user %s", guild.guildId, foundryUserId);
        return new Outcome(Result.LINKED, "The member now has a link to the Foundry user " + user.name() + ".");
    }

    /**
     * Lets the member who paired the relay link once with no code, until {@code until}, in
     * the world of the guild. With no world, see {@link #bindPairingWorld}. A new pairing
     * replaces the grant of the guild.
     */
    public void allowPairingLink(GuildConfig guild, String discordUserId, Instant until) {
        pairings.put(guild.guildId, new PairingGrant(guild.clientId, discordUserId, until));
    }

    /**
     * Binds a grant with no world to the world that the guild uses now. A grant with a world
     * keeps it, thus a second world choice does not open the pairing link in that world.
     */
    public void bindPairingWorld(GuildConfig guild) {
        if (guild.clientId == null) return;
        pairings.computeIfPresent(guild.guildId, (id, grant) -> grant.clientId() != null ? grant
            : new PairingGrant(guild.clientId, grant.discordUserId(), grant.until()));
    }

    /**
     * True when this member may link with no code now: the grant of the pairing is for this
     * member and this world, its time did not end, and the world has no link to a Foundry
     * user with role 3 or 4.
     */
    public boolean pairingLinkOpen(GuildConfig guild, String discordUserId) {
        PairingGrant grant = pairings.get(guild.guildId);
        if (grant == null || !clock.instant().isBefore(grant.until())) return false;
        return grant.discordUserId().equals(discordUserId)
            && grant.clientId() != null && grant.clientId().equals(guild.clientId)
            && links.findVerifiedInWorld(guild.guildId, guild.clientId).stream()
                .noneMatch(link -> link.foundryRole != null && link.foundryRole >= CallerLink.ASSISTANT_GM);
    }

    /**
     * Stores the pairing link: the member who paired the relay, to a Foundry user with role 3
     * or 4, with no code. The bot reads the role again before it saves. The link is stored only
     * if the guild still has the pairing and the world of {@code guild}. A stored link ends the
     * grant.
     *
     * <p>The lock is the grant, not this service: the method waits for the relay of its guild,
     * and that wait must not hold a link start of a different guild. Two calls for one grant
     * run one after the other, thus one grant stores one link.
     */
    public Outcome pairingLink(GuildConfig guild, String discordUserId, String foundryUserId) {
        PairingGrant grant = pairings.get(guild.guildId);
        if (grant == null) return pairingClosed();
        synchronized (grant) {
            if (pairings.get(guild.guildId) != grant || !pairingLinkOpen(guild, discordUserId)) {
                return pairingClosed();
            }
            UserRead user = readUser(guild, foundryUserId, "Pairing link");
            if (user.refusal() != null) return user.refusal();
            if (user.role() < CallerLink.ASSISTANT_GM) {
                return new Outcome(Result.NOT_A_GM, user.name() + " does not have the Assistant GM or "
                    + "Game Master role in Foundry. For this user, run `/link` and type the code in "
                    + "Foundry. The bot did not store a link.");
            }
            // The relay of the read gave the role. The guild can have a new pairing since the read.
            Stored stored = links.savePairingLinkOfPairing(guild, discordUserId, foundryUserId, user.name(),
                user.role());
            if (stored == Stored.GUILD_CHANGED) return guildChanged();
            if (stored == Stored.HELD) return held(user.name());
            pairings.remove(guild.guildId, grant);
            log.infof("Pairing link in guild %s to Foundry user %s", guild.guildId, foundryUserId);
            return new Outcome(Result.LINKED, "Your Discord account now has a link to the Foundry user "
                + user.name() + ".");
        }
    }

    private static Outcome pairingClosed() {
        return new Outcome(Result.PAIRING_CLOSED, "A link with no code is not available now. "
            + "Run `/link` and type the code in Foundry. The bot did not store a link.");
    }

    private UserRead readUser(GuildConfig guild, String foundryUserId, String what) {
        JsonNode user;
        try {
            user = core.getUser(guild, foundryUserId);
        } catch (RelayException e) {
            if (FoundryRoleCache.userNotFound(e)) return new UserRead(null, 0, userGone());
            log.warnf("%s in guild %s: role read failed: %s", what, guild.guildId, e.getMessage());
            return new UserRead(null, 0, new Outcome(Result.FAILED, Texts.FOUNDRY_UNREACHABLE
                + " The bot did not store a link."));
        }
        if (user == null || !user.hasNonNull("role")) return new UserRead(null, 0, userGone());
        return new UserRead(user.path("name").asText(foundryUserId), user.path("role").asInt(), null);
    }

    private static Outcome held(String name) {
        return new Outcome(Result.HELD, "Another Discord member has a link to " + name
            + ". Remove that link first.");
    }

    private static Outcome expired() {
        return new Outcome(Result.EXPIRED, "Nobody typed the code in Foundry in time. The bot "
            + "did not store a link. Run `/link` again to get a new code.");
    }

    private static Outcome guildChanged() {
        return guildChanged("Run `/link` again.");
    }

    /** @param nextStep the sentence that tells the reader how to make the link again */
    private static Outcome guildChanged(String nextStep) {
        return new Outcome(Result.GUILD_CHANGED, "The relay connection or the world of this server "
            + "changed after you started. The bot did not store a link. " + nextStep);
    }

    private static Outcome userGone() {
        return new Outcome(Result.USER_GONE, "The Foundry user is not in the world any more. "
            + "The bot did not store a link.");
    }

    /**
     * Checks the request every 5 seconds until it ends, then gives the outcome to
     * {@code done}. The relay call runs on a worker thread, not on the event loop.
     */
    public void watch(PendingLink pending, Consumer<Outcome> done) {
        String key = pending.promptId();
        long timerId = vertx.setPeriodic(POLL_INTERVAL_MS, id -> vertx
            .executeBlocking(() -> check(pending))
            .onSuccess(outcome -> {
                if (outcome.done() && watches.remove(key) != null) {
                    vertx.cancelTimer(id);
                    done.accept(outcome);
                }
            })
            .onFailure(e -> {
                log.errorf(e, "Link prompt %s check failed", key);
                if (watches.remove(key) != null) {
                    vertx.cancelTimer(id);
                    release(pending.discordUserId(), targetKey(pending.guild(), pending.foundryUserId()),
                        pending.promptId());
                    done.accept(new Outcome(Result.FAILED, "The link check failed. The bot did not "
                        + "store a link. Run `/link` again."));
                }
            }));
        watches.put(key, new Watch(pending, timerId, done));
    }

    /**
     * Ends each request of the guild that {@link #watch} checks, with no link. Use this when
     * the guild pairs with a relay: the previous relay must not prove a link after the pairing.
     */
    public void endRequests(String guildId) {
        for (Watch watch : List.copyOf(watches.values())) {
            PendingLink pending = watch.pending();
            if (!guildId.equals(pending.guild().guildId) || !watches.remove(pending.promptId(), watch)) {
                continue;
            }
            vertx.cancelTimer(watch.timerId());
            release(pending.discordUserId(), targetKey(pending.guild(), pending.foundryUserId()), pending.promptId());
            log.infof("Link prompt %s for guild %s ended: the guild paired again", pending.promptId(), guildId);
            try {
                watch.done().accept(guildChanged());
            } catch (RuntimeException e) {
                log.warnf("Link prompt %s: could not report the end: %s", pending.promptId(), e.getMessage());
            }
        }
    }

    /** The number of Discord users with a start in the window. */
    synchronized int trackedStarters() {
        return starts.size();
    }

    void onShutdown(@Observes ShutdownEvent ev) {
        watches.values().forEach(watch -> vertx.cancelTimer(watch.timerId()));
        watches.clear();
    }

    /**
     * The Foundry users of the world, at most 60 seconds old.
     * This calls the relay when the copy is missing or old.
     */
    public List<FoundryUser> users(GuildConfig guild) {
        String key = guild.guildId + ":" + guild.clientId;
        CachedUsers cached = userLists.get(key);
        if (cached != null && cached.fetchedAt().plus(USER_LIST_TTL).isAfter(clock.instant())) {
            return cached.users();
        }
        List<FoundryUser> users = new ArrayList<>();
        for (JsonNode node : core.getUsers(guild)) {
            String id = node.path("id").asText(node.path("_id").asText(""));
            if (id.isBlank()) continue;
            users.add(new FoundryUser(id, node.path("name").asText(id), node.path("role").asInt(0)));
        }
        userLists.put(key, new CachedUsers(List.copyOf(users), clock.instant()));
        return users;
    }

    /** Forgets each user list of the guild. Use this when the guild pairs with a relay. */
    public void dropUserLists(String guildId) {
        userLists.keySet().removeIf(key -> key.startsWith(guildId + ":"));
    }

    /** The user with this {@code _id}, or else the one user with this name. */
    public Optional<FoundryUser> findUser(GuildConfig guild, String idOrName) {
        if (idOrName == null || idOrName.isBlank()) return Optional.empty();
        String wanted = idOrName.trim();
        List<FoundryUser> all = users(guild);
        for (FoundryUser user : all) {
            if (user.id().equals(wanted)) return Optional.of(user);
        }
        List<FoundryUser> named = all.stream().filter(u -> u.name().equalsIgnoreCase(wanted)).toList();
        return named.size() == 1 ? Optional.of(named.get(0)) : Optional.empty();
    }

    /** Frees the two entries of a request, when they still hold the value of that request. */
    private synchronized void release(String discordUserId, String targetKey, String owner) {
        openDiscordUsers.remove(discordUserId, owner);
        openTargets.remove(targetKey, owner);
    }

    /**
     * Ends a request whose prompt did not reach Foundry. Nobody got a prompt, thus the start
     * does not count for the limit of {@value #MAX_STARTS} starts.
     */
    private synchronized void cancelStart(String discordUserId, String targetKey, String slot, Instant startedAt) {
        release(discordUserId, targetKey, slot);
        Deque<Instant> recent = starts.get(discordUserId);
        if (recent != null) {
            recent.removeLastOccurrence(startedAt);
        }
    }

    private static String targetKey(GuildConfig guild, String foundryUserId) {
        return guild.guildId + ":" + guild.clientId + ":" + foundryUserId;
    }

    private String newCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }
}
