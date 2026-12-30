package io.github.threehats.portal.persistence;

import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@ApplicationScoped
public class UserMappingRepository implements PanacheRepository<UserMapping> {

    private static final String VERIFIED = " and verifiedAt is not null and foundryUserId is not null";

    /** The stored active actor of a verified link in one world. */
    @Transactional
    public Optional<String> findActiveActorUuid(String guildId, String clientId, String discordUserId) {
        return findVerified(guildId, clientId, discordUserId)
            .map(m -> m.activeActorUuid)
            .filter(u -> u != null && !u.isBlank());
    }

    /** Stores the active actor of a verified link in one world. Without a link, nothing changes. */
    @Transactional
    public void setActiveActor(String guildId, String clientId, String discordUserId, String actorUuid) {
        findVerified(guildId, clientId, discordUserId)
            .ifPresent(m -> m.activeActorUuid = actorUuid);
    }

    /** Forgets the stored active actor. Use this when the actor is gone from the world. */
    @Transactional
    public void clearActiveActor(String guildId, String clientId, String discordUserId) {
        list("guildId = ?1 and clientId = ?2 and discordUserId = ?3", guildId, clientId, discordUserId)
            .forEach(m -> m.activeActorUuid = null);
    }

    /** Every verified link of one world. */
    @Transactional
    public List<UserMapping> findVerifiedInWorld(String guildId, String clientId) {
        return list("guildId = ?1 and clientId = ?2" + VERIFIED, guildId, clientId);
    }

    /** The verified link of a Discord user in one world. A row of another world is no link. */
    @Transactional
    public Optional<UserMapping> findVerified(String guildId, String clientId, String discordUserId) {
        return find("guildId = ?1 and clientId = ?2 and discordUserId = ?3" + VERIFIED,
                guildId, clientId, discordUserId).firstResultOptional();
    }

    /** The verified link to a Foundry user {@code _id} in one world. */
    @Transactional
    public Optional<UserMapping> findVerifiedByFoundryUser(String guildId, String clientId, String foundryUserId) {
        return find("guildId = ?1 and clientId = ?2 and foundryUserId = ?3" + VERIFIED,
                guildId, clientId, foundryUserId).firstResultOptional();
    }

    /**
     * Stores a link that the Discord user proved with the code. The proof wins: a link of
     * another Discord user to the same Foundry user in this world is removed.
     */
    @Transactional
    public UserMapping saveCodeLink(String guildId, String clientId, String discordUserId,
                                    String foundryUserId, String foundryUserName, Integer foundryRole) {
        delete("guildId = ?1 and clientId = ?2 and foundryUserId = ?3 and discordUserId <> ?4",
                guildId, clientId, foundryUserId, discordUserId);
        return save(guildId, clientId, discordUserId, foundryUserId, foundryUserName, foundryRole,
                LinkMethod.CODE, null);
    }

    /**
     * Stores a code link only if the guild still has the relay, the world and the stored key of
     * {@code asRead}, the guild row that the link request read at its start. The proof of the
     * request came from that relay and that world. Each pairing stores a new key value, thus a
     * request of a previous pairing stores no link.
     *
     * <p>The read locks the guild row, and a pairing locks the row before it deletes the links.
     * Thus a pairing that runs at the same time deletes this link, or this call sees the row
     * of that pairing. Do not call this in the transaction that read {@code asRead}.
     *
     * @return false, and nothing changes, when the guild row is gone or is different
     */
    @Transactional
    public boolean saveCodeLinkOfPairing(GuildConfig asRead, String discordUserId, String foundryUserId,
                                         String foundryUserName, Integer foundryRole) {
        if (!lockIfSamePairing(asRead, discordUserId)) {
            return false;
        }
        saveCodeLink(asRead.guildId, asRead.clientId, discordUserId, foundryUserId, foundryUserName, foundryRole);
        return true;
    }

    /** The result of a link save that tests the pairing of the guild. */
    public enum Stored {
        /** The link is stored. */
        SAVED,
        /** Nothing changed: another Discord user holds a link to the same Foundry user in this world. */
        HELD,
        /** Nothing changed: the guild row is gone, or has a different relay, world or stored key. */
        GUILD_CHANGED
    }

    /**
     * Stores a link that a GM made, with the guard of {@link #saveCodeLinkOfPairing}. The role
     * that the caller read came from the relay of {@code asRead}, and the caller can wait on
     * that relay while the guild pairs again.
     */
    @Transactional
    public Stored saveGmLinkOfPairing(GuildConfig asRead, String discordUserId, String foundryUserId,
                                      String foundryUserName, Integer foundryRole, String linkedBy) {
        if (!lockIfSamePairing(asRead, null)) {
            return Stored.GUILD_CHANGED;
        }
        return saveGmLink(asRead.guildId, asRead.clientId, discordUserId, foundryUserId, foundryUserName,
                foundryRole, linkedBy) ? Stored.SAVED : Stored.HELD;
    }

    /**
     * Stores the pairing link, with the guard of {@link #saveCodeLinkOfPairing}. The role that
     * the caller read came from the relay of {@code asRead}, and the caller can wait on that
     * relay while the guild pairs again.
     */
    @Transactional
    public Stored savePairingLinkOfPairing(GuildConfig asRead, String discordUserId, String foundryUserId,
                                           String foundryUserName, Integer foundryRole) {
        if (!lockIfSamePairing(asRead, null)) {
            return Stored.GUILD_CHANGED;
        }
        return savePairingLink(asRead.guildId, asRead.clientId, discordUserId, foundryUserId, foundryUserName,
                foundryRole) ? Stored.SAVED : Stored.HELD;
    }

    /**
     * Locks the guild row until the transaction ends.
     *
     * @return true when the row has the relay, the world and the stored key of {@code asRead}
     */
    private boolean lockIfSamePairing(GuildConfig asRead, String member) {
        GuildConfig current = getEntityManager().find(GuildConfig.class, asRead.guildId, LockModeType.PESSIMISTIC_READ);
        if (current == null || !current.samePairing(asRead)) return false;
        if (asRead.personalUserId == null) return Objects.equals(current.clientId, asRead.clientId);
        if (!asRead.personalUserId.equals(member)) return false;
        UserWorld choice = getEntityManager().find(UserWorld.class, new UserWorld.Key(asRead.guildId, member));
        return choice != null && choice.clientId.equals(asRead.clientId);
    }

    /**
     * Stores a link that a GM made for a Discord member.
     *
     * @return false, and nothing changes, when another Discord user holds a link to the same
     *         Foundry user in this world. The GM must remove that link first.
     */
    @Transactional
    public boolean saveGmLink(String guildId, String clientId, String discordUserId,
                              String foundryUserId, String foundryUserName, Integer foundryRole,
                              String linkedBy) {
        Objects.requireNonNull(linkedBy, "linkedBy");
        return saveUnlessHeld(guildId, clientId, discordUserId, foundryUserId, foundryUserName,
                foundryRole, LinkMethod.GM, linkedBy);
    }

    /**
     * Stores the one link with no code of the member who paired the relay.
     *
     * @return false, and nothing changes, when another Discord user holds a link to the same
     *         Foundry user in this world
     */
    @Transactional
    public boolean savePairingLink(String guildId, String clientId, String discordUserId,
                                   String foundryUserId, String foundryUserName, Integer foundryRole) {
        return saveUnlessHeld(guildId, clientId, discordUserId, foundryUserId, foundryUserName,
                foundryRole, LinkMethod.PAIRING, null);
    }

    private boolean saveUnlessHeld(String guildId, String clientId, String discordUserId,
                                   String foundryUserId, String foundryUserName, Integer foundryRole,
                                   LinkMethod method, String linkedBy) {
        boolean held = count("guildId = ?1 and clientId = ?2 and foundryUserId = ?3 and discordUserId <> ?4",
                guildId, clientId, foundryUserId, discordUserId) > 0;
        if (held) {
            return false;
        }
        save(guildId, clientId, discordUserId, foundryUserId, foundryUserName, foundryRole, method, linkedBy);
        return true;
    }

    /**
     * Stores the Foundry role that a new read gave for the linked user of one world.
     *
     * @return the number of changed rows
     */
    @Transactional
    public int saveFoundryRole(String guildId, String clientId, String foundryUserId, int role) {
        return update("foundryRole = ?1 where guildId = ?2 and clientId = ?3 and foundryUserId = ?4",
                (short) role, guildId, clientId, foundryUserId);
    }

    @Transactional
    public boolean unlink(String guildId, String clientId, String discordUserId) {
        return delete("guildId = ?1 and clientId = ?2 and discordUserId = ?3",
                guildId, clientId, discordUserId) > 0;
    }

    /**
     * Deletes every link of the guild, in all worlds. A link is the word of the relay account
     * that proved it, thus the links do not move to a new pairing.
     *
     * @return the number of deleted rows
     */
    @Transactional
    public long deleteGuild(String guildId) {
        return delete("guildId", guildId);
    }

    private UserMapping save(String guildId, String clientId, String discordUserId, String foundryUserId,
                             String foundryUserName, Integer foundryRole, LinkMethod method,
                             String linkedBy) {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(foundryUserId, "foundryUserId");
        UserMapping mapping = find("guildId = ?1 and clientId = ?2 and discordUserId = ?3",
                guildId, clientId, discordUserId).firstResultOptional().orElse(null);
        boolean isNew = mapping == null;
        if (isNew) {
            mapping = new UserMapping();
            mapping.guildId = guildId;
            mapping.clientId = clientId;
            mapping.discordUserId = discordUserId;
        } else if (!foundryUserId.equals(mapping.foundryUserId)) {
            mapping.activeActorUuid = null;
        }
        mapping.foundryUserId = foundryUserId;
        mapping.foundryUserName = foundryUserName;
        mapping.foundryRole = foundryRole == null ? null : foundryRole.shortValue();
        mapping.verifiedAt = LocalDateTime.now(ZoneOffset.UTC);
        mapping.method = method;
        mapping.linkedBy = linkedBy;
        if (isNew) {
            persist(mapping);
        }
        return mapping;
    }

    /** The verified link in one world whose active actor is this actor. */
    @Transactional
    public Optional<UserMapping> findByActiveActorUuid(String guildId, String clientId, String actorUuid) {
        return find("guildId = ?1 and clientId = ?2 and activeActorUuid = ?3" + VERIFIED,
                guildId, clientId, actorUuid).firstResultOptional();
    }
}
