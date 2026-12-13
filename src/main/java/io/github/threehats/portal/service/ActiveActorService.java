package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.menu.feed.FeedCache;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.RelayException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The character that a Discord user acts as.
 *
 * <p>The bot finds it in this order:
 * <ol>
 *   <li>The stored choice of the user, from the character select. This costs one database
 *       read and no relay call.</li>
 *   <li>The character that Foundry assigned to the Foundry user.</li>
 *   <li>The first player character that the Foundry user owns, or else the first actor. A GM
 *       skips this step: a GM owns every actor of the world, so the first actor is a guess.</li>
 * </ol>
 *
 * <p>Steps 2 and 3 read the relay. Their answer stays in a store for {@link #TTL}. The
 * store key holds the world and the Foundry user, thus a world switch or a new link never
 * gives the old answer.
 */
@ApplicationScoped
public class ActiveActorService {

    private static final Logger log = Logger.getLogger(ActiveActorService.class);

    /** How long the answer from the world stays readable. */
    public static final Duration TTL = Duration.ofMinutes(5);

    @Inject UserMappingRepository userMappingRepo;
    @Inject LinkLookup links;
    @Inject FoundryCoreClient coreClient;

    private final FeedCache<String> fromWorld = new FeedCache<>(TTL);

    /**
     * The active character and the actors that the Foundry user owns.
     *
     * @param active the actor uuid, or null when the user has no character
     * @param owned  the owned actors, empty when the read failed
     */
    public record Roster(String active, List<JsonNode> owned) {}

    /**
     * The uuid of the active character, or null when the user has no valid link or no
     * character.
     *
     * @throws RelayException when the read of the assigned character failed and no other
     *         step found an actor, so that a caller can keep "Foundry is not reachable" apart
     *         from "no character"
     */
    public String uuid(GuildConfig guild, String discordUserId) {
        if (discordUserId == null) return null;
        Optional<String> foundryUserId = links.find(guild, discordUserId);
        if (foundryUserId.isEmpty()) return null;
        return resolve(guild, discordUserId, foundryUserId.get(), null);
    }

    /**
     * The active character and the owned actors, for the character select. The owned list
     * costs one relay read, and the resolution uses the same list.
     */
    public Roster roster(GuildConfig guild, String discordUserId) {
        Optional<String> foundryUserId = links.find(guild, discordUserId);
        if (foundryUserId.isEmpty()) return new Roster(null, List.of());
        List<JsonNode> owned = ownedActors(guild, foundryUserId.get());
        String active;
        try {
            active = resolve(guild, discordUserId, foundryUserId.get(), owned);
        } catch (RelayException e) {
            log.infof("Could not resolve the character of Discord user %s: %s", discordUserId, e.getMessage());
            active = null;
        }
        return new Roster(active, owned);
    }

    /**
     * The actors that the verified Foundry user of the Discord user owns. The relay
     * truncates this list, so it does not prove that an actor is absent from the world.
     */
    public List<JsonNode> owned(GuildConfig guild, String discordUserId) {
        return links.find(guild, discordUserId)
            .map(foundryUserId -> ownedActors(guild, foundryUserId))
            .orElse(List.of());
    }

    /**
     * The linked player of a character, for the alerts and the sheet posts.
     *
     * <p>First the member who chose this actor as the active character. Else a member whose
     * Foundry user (not a GM) has the Owner level on the actor. A member who never chose a
     * character still gets the alerts of the character that the member owns.
     *
     * @return the link, or empty when the actor belongs to no linked player. Also empty when
     *         the relay cannot give the actor.
     */
    public Optional<UserMapping> playerOf(GuildConfig guild, String actorUuid) {
        try {
            return readPlayerOf(guild, actorUuid);
        } catch (RelayException e) {
            log.debugf("Could not read actor %s for its owner: %s", actorUuid, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * The same answer as {@link #playerOf}, for a caller that keeps the answer for some time.
     *
     * @throws RelayException when the relay cannot give the actor. The player is then not
     *                        known, and a stored "no player" would hide the alerts of a player.
     */
    public Optional<UserMapping> readPlayerOf(GuildConfig guild, String actorUuid) {
        Optional<UserMapping> chosen = userMappingRepo.findByActiveActorUuid(guild.guildId, guild.clientId, actorUuid);
        if (chosen.isPresent()) return chosen;
        List<UserMapping> links = userMappingRepo.findVerifiedInWorld(guild.guildId, guild.clientId);
        if (links.isEmpty()) return Optional.empty();
        JsonNode actor = coreClient.getEntity(guild, actorUuid, null);
        if (actor.has("data")) actor = actor.get("data");
        if (!"character".equals(actor.path("type").asText(""))) return Optional.empty();
        JsonNode ownership = actor.path("ownership");
        for (UserMapping link : links) {
            boolean player = link.foundryRole == null || link.foundryRole < CallerLink.ASSISTANT_GM;
            if (player && ownership.path(link.foundryUserId).asInt(0) >= OWNER) return Optional.of(link);
        }
        return Optional.empty();
    }

    /** The Foundry ownership level "Owner". */
    private static final int OWNER = 3;

    /** Stores the choice of the user. Without a verified link, nothing changes. */
    public void choose(GuildConfig guild, String discordUserId, String actorUuid) {
        userMappingRepo.setActiveActor(guild.guildId, guild.clientId, discordUserId, actorUuid);
    }

    /**
     * Forgets an actor that the relay reports is not in the world: the stored choice when
     * it names that actor, and the answer from the world.
     */
    public void forget(GuildConfig guild, String discordUserId, String actorUuid) {
        Optional<String> foundryUserId = links.find(guild, discordUserId);
        if (foundryUserId.isEmpty()) return;
        Optional<String> stored = userMappingRepo.findActiveActorUuid(guild.guildId, guild.clientId, discordUserId);
        if (stored.isPresent() && stored.get().equals(actorUuid)) {
            log.infof("The active actor %s of Discord user %s is not in the world. Cleared it.",
                actorUuid, discordUserId);
            userMappingRepo.clearActiveActor(guild.guildId, guild.clientId, discordUserId);
        }
        fromWorld.remove(key(guild, discordUserId, foundryUserId.get()));
    }

    /**
     * Keeps the player characters only, or all the actors if the list has none.
     * A GM owns every NPC of the world, and those must not hide the characters.
     */
    public static List<JsonNode> preferPlayerCharacters(List<JsonNode> actors) {
        List<JsonNode> characters = new ArrayList<>();
        for (JsonNode a : actors) {
            if ("character".equals(a.path("subType").asText(""))) characters.add(a);
        }
        return characters.isEmpty() ? actors : characters;
    }

    /** {@code owned} is null when the caller has not read the list. */
    private String resolve(GuildConfig guild, String discordUserId, String foundryUserId, List<JsonNode> owned) {
        Optional<String> stored = userMappingRepo.findActiveActorUuid(guild.guildId, guild.clientId, discordUserId);
        if (stored.isPresent()) return stored.get();
        return fromWorld.get(key(guild, discordUserId, foundryUserId),
            () -> readWorld(guild, foundryUserId, owned));
    }

    private String readWorld(GuildConfig guild, String foundryUserId, List<JsonNode> owned) {
        RelayException usersFailure = null;
        try {
            for (JsonNode user : coreClient.getUsers(guild)) {
                if (foundryUserId.equals(user.path("id").asText(user.path("_id").asText("")))) {
                    String assigned = assignedCharacterUuid(user.path("character"));
                    if (assigned != null) return assigned;
                    if (user.path("role").asInt(0) >= CallerLink.ASSISTANT_GM) return null;
                    break;
                }
            }
        } catch (RelayException e) {
            log.warnf("Could not read assigned character for %s: %s", foundryUserId, e.getMessage());
            // The read of the owned actors would wait for the same timeout, and the caller
            // already knows the result.
            if (e.isNoAnswer() && !e.isAnswerTooLarge() && !e.isUnreadableAnswer()) throw e;
            usersFailure = e;
        }

        List<JsonNode> actors = owned != null ? owned : ownedActors(guild, foundryUserId);
        for (JsonNode actor : preferPlayerCharacters(actors)) {
            String uuid = actor.path("uuid").asText(null);
            if (uuid != null && !uuid.isBlank() && !"null".equals(uuid)) return uuid;
        }

        if (usersFailure != null) throw usersFailure;
        return null;
    }

    /** A failed read gives an empty list. */
    private List<JsonNode> ownedActors(GuildConfig guild, String foundryUserId) {
        List<JsonNode> owned = new ArrayList<>();
        try {
            JsonNode results = coreClient.getOwnedActors(guild, foundryUserId).path("results");
            if (results.isArray()) {
                for (JsonNode r : results) owned.add(r);
            }
        } catch (Exception e) {
            log.warnf("Could not list actors owned by %s: %s", foundryUserId, e.getMessage());
        }
        return owned;
    }

    /**
     * Reads the UUID of the character of a Foundry user. The relay sends either the
     * UUID or the full actor document. That document has an _id but no uuid.
     * Returns null if the user has no assigned character.
     *
     * @param character the {@code character} field of one row of {@code GET /users}
     */
    public static String assignedCharacterUuid(JsonNode character) {
        if (character == null || character.isMissingNode() || character.isNull()) return null;
        if (character.isTextual()) {
            String uuid = character.asText();
            return (uuid.isBlank() || "null".equals(uuid)) ? null : uuid;
        }
        String uuid = character.path("uuid").asText("");
        if (!uuid.isBlank()) return uuid;
        String id = character.path("_id").asText("");
        return id.isBlank() ? null : "Actor." + id;
    }

    private static String key(GuildConfig guild, String discordUserId, String foundryUserId) {
        return guild.guildId + "|" + guild.clientId + "|" + foundryUserId + "|" + discordUserId;
    }
}
