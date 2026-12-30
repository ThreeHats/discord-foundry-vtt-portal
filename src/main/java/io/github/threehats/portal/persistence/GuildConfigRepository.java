package io.github.threehats.portal.persistence;

import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.relay.RelayUrlPolicy;
import io.github.threehats.portal.service.KeyCipher;
import io.quarkus.arc.Arc;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

@ApplicationScoped
public class GuildConfigRepository implements PanacheRepositoryBase<GuildConfig, String> {

    private static final Logger log = Logger.getLogger(GuildConfigRepository.class);

    @Inject InteractionWorld interaction;
    @Inject FoundryServers servers = FoundryServers.UNRESTRICTED;
    @Inject KeyCipher cipher;
    @Inject RelayUrlPolicy relayUrlPolicy;
    @Inject Event<GuildConfigChanged> changes;

    /** Tells the caches of guild settings that the row of this guild changed, with the same relay. */
    public void changed(String guildId) {
        changes.fire(new GuildConfigChanged(guildId, false));
    }

    /** Runs before the bot opens any relay stream, thus every stored key is encrypted when it is read. */
    @Transactional
    void onStart(@Observes @Priority(Interceptor.Priority.APPLICATION) StartupEvent ev) {
        int count = encryptPlainKeys();
        if (count > 0) log.infof("Encrypted the stored relay key of %d guilds", count);
        int completed = completeRelayUrls();
        if (completed > 0) log.infof("Added the scheme to the stored relay URL of %d guilds", completed);
        int unreadable = countUnreadableKeys();
        if (unreadable > 0) log.warn(unreadableKeysWarning(unreadable));
    }

    /**
     * How many stored relay keys the encryption key of this start cannot read. A changed
     * {@code BOT_CREDENTIALS_ENCRYPTION_KEY} has the correct form, thus without this count it
     * shows only when a server uses its key.
     */
    @Transactional
    public int countUnreadableKeys() {
        return unreadableKeys(listAll(), cipher);
    }

    static int unreadableKeys(List<GuildConfig> rows, KeyCipher cipher) {
        int count = 0;
        for (GuildConfig cfg : rows) {
            try {
                cfg.apiKey(cipher);
            } catch (RuntimeException e) {
                count++;
            }
        }
        return count;
    }

    static String unreadableKeysWarning(int count) {
        return "The bot cannot decrypt the stored relay key of " + count + (count == 1 ? " server" : " servers")
            + ". Restore the old BOT_CREDENTIALS_ENCRYPTION_KEY, or pair again with `/settings` → Connect to relay "
            + "in each of these servers.";
    }

    /**
     * Gives each stored relay URL with no scheme the scheme that the URL policy picks. A URL that
     * the policy refuses stays as it is, and the relay streams of that guild do not open.
     */
    @Transactional
    public int completeRelayUrls() {
        int completed = 0;
        for (GuildConfig cfg : list("relayUrl not like ?1", "%://%")) {
            RelayUrlPolicy.Result check = relayUrlPolicy.check(cfg.relayUrl);
            if (check.normalizedUrl().isPresent()) {
                cfg.relayUrl = check.normalizedUrl().get();
                completed++;
            } else {
                log.warnf("Guild %s keeps the relay URL %s with no scheme: %s", cfg.guildId, cfg.relayUrl, check.logReason());
            }
        }
        return completed;
    }

    /** Encrypts each stored key that has no {@code v1:} prefix. Returns how many rows changed. */
    @Transactional
    public int encryptPlainKeys() {
        List<GuildConfig> plain = list("storedApiKey not like ?1", KeyCipher.PREFIX + "%");
        for (GuildConfig cfg : plain) cfg.storeApiKey(cipher, cfg.storedApiKey);
        return plain.size();
    }

    /**
     * Runs one short change of stored rows in a transaction, and gives its result after the
     * commit. A caller reads the relay before, and opens streams after, so that a relay that
     * does not answer holds no database connection, and a rollback leaves no stream with values
     * that the database does not have.
     */
    @Transactional
    public <T> T inTransaction(Supplier<T> change) {
        return change.get();
    }

    /** The caller's world for a game command, otherwise the shared configuration. */
    public Optional<GuildConfig> findByGuildId(String guildId) {
        if (Arc.container().requestContext().isActive()) {
            GuildConfig selected = interaction.current(guildId);
            if (selected != null) return Optional.of(selected);
        }
        return findShared(guildId);
    }

    /**
     * The row of a guild. Out of a transaction, the row is a copy that the session does not keep.
     *
     * <p>One interaction runs in one request, and the session of a request gives its first copy
     * of a row to each later read. A handler that reads the row, changes it in a transaction and
     * reads it again then draws the old values. In a transaction the row stays managed, thus a
     * change of its fields is stored.
     */
    public Optional<GuildConfig> findShared(String guildId) {
        Optional<GuildConfig> found = find("guildId", guildId).firstResultOptional();
        if (!QuarkusTransaction.isActive()) {
            found.ifPresent(guild -> {
                getEntityManager().detach(guild);
                // Hide stale links and suggestions while the selected server is unavailable.
                // Leave the stored choice intact so the next refresh can follow it.
                if (!servers.permits(guild)) guild.clientId = null;
            });
        }
        return found;
    }

    @Transactional
    public void saveEncounterMessageId(String guildId, String messageId) {
        GuildConfig cfg = findById(guildId);
        if (cfg != null) cfg.encounterMessageId = messageId;
    }

    @Transactional
    public void clearEncounterMessageId(String guildId) {
        GuildConfig cfg = findById(guildId);
        if (cfg != null) cfg.encounterMessageId = null;
    }

    @Transactional
    public void saveSceneMessageId(String guildId, String messageId) {
        GuildConfig cfg = findById(guildId);
        if (cfg != null) cfg.sceneMessageId = messageId;
    }

    /** Stores the scope list that a {@code GET /key} read gave. Null keeps the guild at "not known". */
    @Transactional
    public void saveGrantedScopes(String guildId, String grantedScopes) {
        GuildConfig cfg = findById(guildId);
        if (cfg == null) return;
        cfg.grantedScopes = grantedScopes;
        changed(guildId);
    }

    /**
     * Stores the row of a pairing, and tells the caches that the relay can be different.
     *
     * <p>The one caller in the bot passes a new row or the managed row, which needs no copy.
     * The copy is for a row that is not managed while the guild has a row. A persist of such a
     * row fails on the primary key, and a database test of this class passes such a row.
     */
    public void upsert(GuildConfig config) {
        GuildConfig existing = findById(config.guildId);
        if (existing == null) {
            persist(config);
        } else {
            getEntityManager().createQuery("delete from UserWorld where id.guildId = :guild")
                .setParameter("guild", config.guildId).executeUpdate();
            existing.relayUrl = config.relayUrl;
            existing.copyStoredKeyFrom(config);
            existing.clientId = config.clientId;
            existing.foundryServer = config.foundryServer;
            if (config.grantedScopes != null) existing.grantedScopes = config.grantedScopes;
        }
        changes.fire(new GuildConfigChanged(config.guildId, true));
    }
}
