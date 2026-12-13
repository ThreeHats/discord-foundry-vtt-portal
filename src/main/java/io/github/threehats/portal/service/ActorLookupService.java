package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.relay.RelayException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.Optional;

/**
 * Finds the active character of a Discord user and tells if that user owns an actor. A stale
 * character is forgotten and resolved again.
 */
@ApplicationScoped
public class ActorLookupService {

    /** The relay reports a deleted or moved actor with this message. */
    private static final String MISSING_ACTOR = "Actor not found";

    @Inject UserMappingRepository userMappingRepo;
    @Inject LinkLookup links;
    @Inject ActiveActorService activeActors;
    @Inject FoundryDnd5eClient dnd5eClient;

    /**
     * True when the verified Foundry user of the Discord user owns the actor. A user with no
     * valid link owns nothing.
     */
    public boolean owns(GuildConfig guild, String discordUserId, String actorUuid) {
        if (actorUuid == null) return false;
        for (JsonNode actor : activeActors.owned(guild, discordUserId)) {
            if (actorUuid.equals(actor.path("uuid").asText(null))) return true;
        }
        return false;
    }

    /** The answer to a linked member whose Foundry user has no character. */
    public MessageEmbed noCharacter(GuildConfig guild, String discordUserId) {
        String name = userMappingRepo.findVerified(guild.guildId, guild.clientId, discordUserId)
            .map(m -> m.foundryUserName).orElse(null);
        return EmbedFactory.noCharacter(name);
    }

    /**
     * The dnd5e details of the active character of a Discord user, or null when the user has
     * no character.
     *
     * <p>A world change or an actor deletion makes the active character stale. Then every
     * command of that user fails. Thus, if the relay reports that the actor is not in the
     * world, the bot forgets it and resolves again.
     */
    public JsonNode getActorDetails(GuildConfig guild, String discordUserId) {
        Optional<String> foundryUserId = links.find(guild, discordUserId);
        if (foundryUserId.isEmpty()) return null;
        String uuid = activeActors.uuid(guild, discordUserId);
        if (uuid == null) return null;
        try {
            return dnd5eClient.getActorDetails(guild, uuid, foundryUserId.get());
        } catch (RelayException e) {
            if (!isMissingActor(e)) throw e;
            activeActors.forget(guild, discordUserId, uuid);
            String retry = activeActors.uuid(guild, discordUserId);
            if (retry == null || retry.equals(uuid)) throw e;
            return dnd5eClient.getActorDetails(guild, retry, foundryUserId.get());
        }
    }

    /**
     * The dnd5e details of one actor, read as the Foundry user of the Discord user, or null
     * when the user has no valid link.
     *
     * <p>The uuid comes from a component id, thus it is not proof of ownership. The read
     * carries the user id, and the Foundry module makes the permission check.
     */
    public JsonNode getActorDetails(GuildConfig guild, String discordUserId, String actorUuid) {
        Optional<String> foundryUserId = links.find(guild, discordUserId);
        if (foundryUserId.isEmpty()) return null;
        return dnd5eClient.getActorDetails(guild, actorUuid, foundryUserId.get());
    }

    public static boolean isMissingActor(RelayException e) {
        return e.getMessage() != null && e.getMessage().startsWith(MISSING_ACTOR);
    }
}
