package io.github.threehats.portal.menu.feed;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The game system id of a connected world.
 *
 * <p>The menu hides an entry that the world system does not carry. A 5e world therefore
 * shows the 21 entries under {@code /dnd5e}, and another world does not. The id comes from
 * {@code GET /world-info}, which answers with {@code data.system.id}.
 *
 * <p>The id of one world can only change when the world restarts, so the store holds it for
 * {@link #TTL}. The key of the store holds the guild and the world, thus a guild that
 * changes its world never gets the id of the world before. An unknown id is not an error. {@code MenuContext} then hides nothing,
 * which is the correct direction: a menu that hides an entry on a missing answer is worse
 * than a call that fails with a clear message.
 */
@ApplicationScoped
public class WorldSystems {

    private static final Logger log = Logger.getLogger(WorldSystems.class);

    /** How long the id of one world stays readable. */
    public static final Duration TTL = Duration.ofMinutes(15);

    @Inject
    FoundryRelayClient relay;

    private final FeedCache<String> cache = new FeedCache<>(TTL);

    /** The store keys that have a read in flight, so a burst of clicks starts one read. */
    private final Set<String> warming = ConcurrentHashMap.newKeySet();

    /** Builds a lookup for a test, which needs no container. */
    public static WorldSystems of(FoundryRelayClient relay) {
        WorldSystems systems = new WorldSystems();
        systems.relay = relay;
        return systems;
    }

    /**
     * The system id of the world of one guild, or null when the bot cannot read it.
     *
     * @param guild         the relay settings that the Discord server holds
     * @param foundryUserId the Foundry user to act as, or null
     */
    public String systemId(GuildConfig guild, String foundryUserId) {
        if (guild == null || guild.guildId == null) {
            return null;
        }
        return cache.get(key(guild), () -> fetch(guild, foundryUserId));
    }

    /**
     * The stored system id of the world of one guild, with no relay call.
     *
     * <p>The answer is null when nothing is stored yet. A null id hides nothing, so a first
     * {@code /do} autocomplete in a fresh process offers the whole list. The next hub panel
     * reads the id and stores it.
     */
    public String cachedSystemId(GuildConfig guild) {
        return guild == null || guild.guildId == null ? null : cache.peek(key(guild));
    }

    /** The store key of the world that the guild uses. */
    private static String key(GuildConfig guild) {
        return guild.guildId + "|" + (guild.clientId == null ? "" : guild.clientId);
    }

    /**
     * The stored system id, and a background read when nothing is stored.
     *
     * <p>Every interaction needs the id, and Discord gives an interaction three seconds to
     * get its first answer. A read of {@code /world-info} on that path spends the budget
     * before the work starts, and a relay that does not answer holds the click until the
     * connect timeout. The interaction therefore takes what the store holds and never waits.
     *
     * <p>A miss starts one read on another thread, thus the next interaction finds the id.
     * The cost of a miss is one menu that hides nothing, which is the safe direction: a
     * capability of another game system stays visible for one click and then fails with a
     * clear message from the relay.
     */
    public String systemIdNow(GuildConfig guild, String foundryUserId) {
        if (guild == null || guild.guildId == null) {
            return null;
        }
        String stored = cache.peek(key(guild));
        if (stored != null) {
            return stored;
        }
        warm(guild, foundryUserId);
        return null;
    }

    /** Reads the id on another thread, and holds one read per world of a guild at a time. */
    private void warm(GuildConfig guild, String foundryUserId) {
        String key = key(guild);
        if (!warming.add(key)) {
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                systemId(guild, foundryUserId);
            } finally {
                warming.remove(key);
            }
        }, "world-system-" + guild.guildId);
        worker.setDaemon(true);
        worker.start();
    }

    private String fetch(GuildConfig guild, String foundryUserId) {
        try {
            JsonNode answer = relay.get(guild, "/world-info", RelayQuery.forUser(foundryUserId));
            JsonNode body = RelayJson.object(answer);
            String id = RelayJson.text(body.path("system"), "id");
            if (id == null) {
                log.debugf("Guild %s: /world-info carries no system id", guild.guildId);
            }
            return id;
        } catch (RuntimeException e) {
            log.warnf("Guild %s: could not read the world system id: %s", guild.guildId, e.getMessage());
            return null;
        }
    }
}
