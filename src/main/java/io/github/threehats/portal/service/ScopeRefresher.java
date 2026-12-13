package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.BoundKeys;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.relay.ScopeDenied;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.vertx.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps the stored scope list of each guild key current.
 *
 * <p>The bot reads {@code GET /key} for every guild at start-up and every 6 hours. It reads the
 * key of one guild again when the relay refuses a call of that guild because the key lacks a
 * scope. The answer replaces {@code granted_scopes}. A failed read keeps the stored list.
 *
 * <p>Each read also tells {@link BoundKeys} if the key has a user binding.
 */
@ApplicationScoped
public class ScopeRefresher {

    private static final Logger log = Logger.getLogger(ScopeRefresher.class);

    static final Duration INTERVAL = Duration.ofHours(6);

    /** After a scope refusal, the bot reads the key of that guild at most once in this time. */
    static final Duration DENIAL_PAUSE = Duration.ofMinutes(1);

    @Inject Vertx vertx;
    @Inject FoundryCoreClient core;
    @Inject GuildConfigRepository guilds;
    @Inject BoundKeys boundKeys;

    private Clock clock = Clock.systemUTC();
    private final Map<String, Instant> denialReads = new ConcurrentHashMap<>();
    private long timerId = -1;

    public ScopeRefresher() {
    }

    /** Builds a refresher around a client and a store, for a test that needs no container. */
    ScopeRefresher(FoundryCoreClient core, GuildConfigRepository guilds, Clock clock) {
        this.core = core;
        this.guilds = guilds;
        this.boundKeys = new BoundKeys(core, clock);
        this.clock = clock;
    }

    void onStart(@Observes StartupEvent ev) {
        timerId = vertx.setPeriodic(1, INTERVAL.toMillis(),
                id -> vertx.executeBlocking(this::refreshAll)
                        .onFailure(e -> log.warnf("The scope read of the guild keys failed: %s", e.getMessage())));
    }

    void onShutdown(@Observes ShutdownEvent ev) {
        if (timerId >= 0) vertx.cancelTimer(timerId);
    }

    void onScopeDenied(@ObservesAsync ScopeDenied denied) {
        refreshAfterDenial(denied.guildId());
    }

    /** Reads the key of every guild. Returns how many reads succeeded. */
    @ActivateRequestContext
    public int refreshAll() {
        int read = 0;
        for (GuildConfig guild : guilds.listAll()) {
            if (refresh(guild)) read++;
        }
        return read;
    }

    /** Reads the key of a guild that has no scope list yet. */
    @ActivateRequestContext
    public boolean refreshIfUnknown(String guildId) {
        return guilds.findByGuildId(guildId)
                .filter(guild -> guild.grantedScopes == null || guild.grantedScopes.isBlank())
                .map(this::refresh)
                .orElse(false);
    }

    /**
     * Reads the key of a guild after the relay refused one of its calls for a missing scope.
     *
     * @return false when a read for the same reason ran less than {@link #DENIAL_PAUSE} ago
     */
    @ActivateRequestContext
    public boolean refreshAfterDenial(String guildId) {
        Instant now = clock.instant();
        boolean[] due = {false};
        denialReads.compute(guildId, (id, last) -> {
            if (last != null && last.plus(DENIAL_PAUSE).isAfter(now)) return last;
            due[0] = true;
            return now;
        });
        if (!due[0]) return false;
        return guilds.findByGuildId(guildId).map(this::refresh).orElse(false);
    }

    /**
     * Reads the key of one guild and stores its scopes.
     *
     * @return true when the relay gave a scope list
     */
    public boolean refresh(GuildConfig guild) {
        JsonNode info;
        try {
            info = core.getKeyInfo(guild);
        } catch (RelayException e) {
            log.warnf("Could not read the key scopes of guild %s: %s", guild.guildId, e.getMessage());
            return false;
        }
        boundKeys.record(guild.guildId, info);
        JsonNode scopes = info == null ? null : info.get("scopes");
        if (scopes == null || !scopes.isArray()) {
            log.warnf("The relay gave no scope list for the key of guild %s", guild.guildId);
            return false;
        }
        String list = scopeList(scopes);
        if (!Objects.equals(list, guild.grantedScopes)) {
            guilds.saveGrantedScopes(guild.guildId, list);
            guild.grantedScopes = list;
            log.infof("Stored %d key scopes for guild %s", guild.grantedScopeSet().size(), guild.guildId);
        }
        return true;
    }

    /** The scopes as a comma list, or null when the array holds none. */
    static String scopeList(JsonNode scopes) {
        if (scopes == null || !scopes.isArray() || scopes.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (JsonNode scope : scopes) {
            String text = scope.asText("").trim();
            if (text.isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(text);
        }
        return sb.length() == 0 ? null : sb.toString();
    }
}
