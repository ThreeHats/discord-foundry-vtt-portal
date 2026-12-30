package io.github.threehats.portal.persistence;

import io.github.threehats.portal.relay.FoundryServers;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

/**
 * One snapshot for the access check and every handler of a JDA interaction.
 * Background jobs and shared settings have no personal selection.
 */
@RequestScoped
public class InteractionWorld {
    @Inject EntityManager em;
    @Inject FoundryServers servers;

    private GuildConfig personal;

    public void useShared() {
        personal = null;
    }

    /** Returns true for a control on a Discord message created before the last switch. */
    public boolean begin(String scope, String member, long messageId) {
        useShared();
        if (scope == null || member == null) return false;
        // Read the choice and the matching relay key together. A pairing can change both.
        var rows = em.createQuery("""
            select u, g from UserWorld u join GuildConfig g on g.guildId = u.id.guildId
            where u.id = :id
            """, Object[].class).setParameter("id", new UserWorld.Key(scope, member)).getResultList();
        if (rows.isEmpty()) return false;
        UserWorld choice = (UserWorld) rows.getFirst()[0];
        GuildConfig shared = (GuildConfig) rows.getFirst()[1];
        if (!QuarkusTransaction.isActive()) {
            // A second interaction in this request must see a switch committed in the meantime.
            em.detach(choice);
            em.detach(shared);
        }
        personal = view(shared, choice);
        return messageId != 0 && Long.compareUnsigned(messageId, choice.interactionId) < 0;
    }

    public GuildConfig current(String scope) {
        return personal != null && personal.guildId.equals(scope) ? personal : null;
    }

    /** Copy only the connection. Shared channel IDs and stream state stay on the guild row. */
    private GuildConfig view(GuildConfig shared, UserWorld choice) {
        GuildConfig result = new GuildConfig();
        result.guildId = shared.guildId;
        result.relayUrl = shared.relayUrl;
        result.copyStoredKeyFrom(shared);
        result.grantedScopes = shared.grantedScopes;
        result.personalUserId = choice.id.discordUserId();
        result.clientId = choice.clientId;
        result.foundryServer = choice.foundryServer;
        if (!servers.permits(result)) result.clientId = null;
        return result;
    }

    /** The relay was checked before this transaction. A new pairing invalidates that check. */
    @Transactional
    public GuildConfig choose(GuildConfig asRead, String member, String clientId, long interactionId) {
        GuildConfig shared = em.find(GuildConfig.class, asRead.guildId, LockModeType.PESSIMISTIC_WRITE);
        if (shared == null || !shared.samePairing(asRead)) return null;
        String server = servers.serverFor(shared, clientId);
        UserWorld.Key key = new UserWorld.Key(shared.guildId, member);
        UserWorld choice = em.find(UserWorld.class, key);
        boolean fresh = choice == null;
        if (fresh) {
            choice = new UserWorld();
            choice.id = key;
        } else if (Long.compareUnsigned(interactionId, choice.interactionId) < 0) {
            return null;
        }
        choice.clientId = clientId;
        choice.foundryServer = server;
        choice.interactionId = interactionId;
        if (fresh) em.persist(choice);
        personal = view(shared, choice);
        return personal;
    }
}
