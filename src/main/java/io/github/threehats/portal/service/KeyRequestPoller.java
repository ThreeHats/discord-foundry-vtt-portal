package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.commands.LinkCommand;
import io.github.threehats.portal.commands.SetupCommands;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.BoundKeys;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import io.quarkus.runtime.ShutdownEvent;
import io.vertx.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Waits for the approval of a relay key request, one per guild. The poller asks the relay
 * every five seconds. On approval it stores the key, opens the streams again and tells the
 * admin. On a denial or an expiry it tells the admin and stops.
 */
@ApplicationScoped
public class KeyRequestPoller {

    private static final Logger log = Logger.getLogger(KeyRequestPoller.class);
    private static final long POLL_INTERVAL_MS = 5000;

    /** Discord keeps the interaction hook of the Connect click alive this long. */
    static final Duration HOOK_LIFETIME = Duration.ofMinutes(15);

    /**
     * The relay scopes that the bot uses, requested once at pairing.
     *
     * <p>The list is the union of three sets: the scopes of the capabilities in the overlay,
     * the scopes of the hand-written relay calls, and the scopes of the conditional parameters
     * that the bot sends ({@code addToCombat} on a token spawn needs {@code encounter:manage}).
     * {@code RequiredScopesTest} keeps the list equal to that union. A feature that needs a new
     * scope adds it here, and each guild must then pair again.
     *
     * <p>Three scopes stay out on purpose. "execute-js" runs any JavaScript in the GM browser.
     * "session:manage" starts a headless Foundry with a real password. "environment:export"
     * dumps every world setting, module configuration included. Add one here only after a
     * deliberate decision to build on it.
     */
    public static final List<String> REQUIRED_SCOPES = List.of(
        // Worlds and users
        "clients:read", "user:read", "world:info", "world:control",
        // Documents, search and folders
        "entity:read", "entity:write", "search", "structure:write",
        // Character sheets and 5e mechanics
        "sheet:read", "dnd5e:read", "dnd5e:write",
        // Conditions and effects
        "effects:read", "effects:write",
        // Dice
        "roll:read", "roll:execute",
        // Chat
        "chat:read", "chat:write",
        // Encounters
        "encounter:read", "encounter:manage",
        // Scenes, canvas and tokens
        "scene:read", "scene:write", "canvas:read", "canvas:write",
        // Audio and macros
        "playlist:control", "macro:list", "macro:execute",
        // Files
        "file:read", "file:write",
        // Player-facing prompts and handouts
        "player:interact",
        // Real-time (the bot reads events over SSE and manages no webhook)
        "events:subscribe"
    );

    /**
     * The longest time that the bot polls one key request. The relay gives 10 minutes. A relay
     * that names a later time cannot make the bot poll for longer than this.
     */
    static final Duration MAX_POLL = HOOK_LIFETIME;

    private static final Duration DEFAULT_POLL = Duration.ofMinutes(10);

    static final String EXPIRED = "Nobody approved the relay key request before it expired. "
        + "Use `/settings` → Connect to relay to try again.";
    static final String EXCHANGED = "The relay already gave out the key of this request, and the bot "
        + "did not get it. Use `/settings` → Connect to relay again. If the relay dashboard shows a "
        + "key that no server uses, delete it there.";

    static final String NO_KEY = "The relay approved the request, but it sent no key. The bot changed "
        + "nothing. Use `/settings` → Connect to relay again.";

    @Inject FoundryServers servers = FoundryServers.UNRESTRICTED;
    @Inject Vertx vertx;
    @Inject FoundryRelayClient relayClient;
    @Inject GuildConfigRepository guildConfigRepo;
    @Inject KeyCipher keyCipher;
    @Inject SseSubscriptionManager sseManager;
    @Inject ScopeRefresher scopeRefresher;
    @Inject LinkVerificationService linkVerification;
    @Inject FoundryCoreClient coreClient;
    @Inject UserMappingRepository userMappingRepo;
    @Inject BoundKeys boundKeys;

    private final Map<String, Long> activeTimers = new ConcurrentHashMap<>();
    private final Map<String, PollContext> pollContexts = new ConcurrentHashMap<>();

    /**
     * {@code hook} is the ephemeral interaction hook of the admin who started the pairing.
     * Outcome messages go through the hook, thus only that admin sees them. Discord keeps the
     * hook alive for 15 minutes, which outlasts the 10-minute key request. When the hook is
     * gone, the message goes to the admin ({@code discordUserId}) as a direct message.
     * {@code hookEndsAt} also ends the pairing link of the admin.
     */
    private record PollContext(
        String relayUrl, String code, String guildId, String discordUserId,
        BotHook hook, Instant expiresAt, Instant hookEndsAt, JDA jda
    ) {}

    /**
     * The time at which the bot stops the poll of a key request.
     *
     * @param expiresAt the {@code expiresAt} of the relay answer, or blank for 10 minutes
     * @return the time of the relay, at most {@link #MAX_POLL} after {@code now}
     * @throws java.time.format.DateTimeParseException when the text is not an instant
     */
    public static Instant pollEnd(String expiresAt, Instant now) {
        Instant limit = now.plus(MAX_POLL);
        if (expiresAt == null || expiresAt.isBlank()) return now.plus(DEFAULT_POLL);
        Instant named = Instant.parse(expiresAt.strip());
        return named.isAfter(limit) ? limit : named;
    }

    public void startPolling(String guildId, String relayUrl, String code, String discordUserId,
                             BotHook hook, Instant expiresAt, JDA jda) {
        cancelPolling(guildId);
        pollContexts.put(guildId,
            new PollContext(relayUrl, code, guildId, discordUserId, hook, expiresAt,
                Instant.now().plus(HOOK_LIFETIME), jda));
        long timerId = vertx.setPeriodic(POLL_INTERVAL_MS, id -> checkStatus(guildId));
        activeTimers.put(guildId, timerId);
        log.infof("Started key-request polling for guild %s, expires %s", guildId, expiresAt);
    }

    void cancelPolling(String guildId) {
        Long timerId = activeTimers.remove(guildId);
        if (timerId != null) vertx.cancelTimer(timerId);
        pollContexts.remove(guildId);
    }

    void onShutdown(@Observes ShutdownEvent ev) {
        activeTimers.forEach((guildId, timerId) -> vertx.cancelTimer(timerId));
        activeTimers.clear();
        pollContexts.clear();
    }

    private void checkStatus(String guildId) {
        PollContext ctx = pollContexts.get(guildId);
        if (ctx == null) {
            cancelPolling(guildId);
            return;
        }

        if (Instant.now().isAfter(ctx.expiresAt())) {
            expire(ctx);
            return;
        }

        vertx.executeBlocking(() -> relayClient.pollKeyStatus(ctx.relayUrl(), ctx.code()))
            .onSuccess(result -> handleStatus(guildId, ctx, result))
            .onFailure(e -> handleFailure(ctx, e));
    }

    /**
     * The relay answers a request that expired with HTTP 410, and a request whose key a parallel
     * poll took with HTTP 409. Both end the request. Each other failure can pass, thus the
     * polling stays on.
     */
    private void handleFailure(PollContext ctx, Throwable e) {
        if (pollContexts.get(ctx.guildId()) != ctx) return;
        int status = e instanceof RelayException failure ? failure.getHttpStatus() : 0;
        if (status == 410) {
            expire(ctx);
        } else if (status == 409) {
            exchanged(ctx);
        } else {
            log.warnf("Failed to poll key-request status for guild %s: %s", ctx.guildId(), e.getMessage());
        }
    }

    private void handleStatus(String guildId, PollContext ctx, JsonNode result) {
        // A slow poll can answer after an earlier poll stopped the polling, or after a new
        // pairing of the guild replaced this one.
        if (pollContexts.get(guildId) != ctx) return;
        String status = result.path("status").asText("pending");

        switch (status) {
            case "approved" -> {
                String apiKey = result.path("apiKey").asText("");
                // The relay sends no key when the key is gone, for example deleted after the
                // approval. The stored key, if any, still works, thus it stays.
                if (apiKey.isBlank()) {
                    cancelPolling(guildId);
                    log.warnf("Key request approved for guild %s, but the relay sent no key", guildId);
                    notify(ctx, EmbedFactory.error("Connection failed", NO_KEY));
                    return;
                }
                JsonNode clientIds = result.path("clientIds");
                String clientId = (!servers.restricted() && clientIds.isArray() && clientIds.size() > 0)
                    ? clientIds.get(0).asText() : null;
                List<String> missingScopes = missingScopes(result.path("scopes"));
                String grantedScopes = ScopeRefresher.scopeList(result.path("scopes"));
                cancelPolling(guildId);
                String finalClientId = clientId;
                vertx.executeBlocking(() -> {
                    PreviousKey previous = previousKey(ctx.guildId());
                    StoredKey key = storeApprovedKey(
                            ctx.guildId(), ctx.relayUrl(), apiKey, finalClientId, grantedScopes);
                    // The record of a user binding belongs to the previous key.
                    boundKeys.forget(ctx.guildId());
                    try {
                        return afterStore(ctx, key, previous, apiKey, finalClientId, grantedScopes == null);
                    } catch (RuntimeException e) {
                        // The key and the delete of the links are committed. A second pairing
                        // does not repair a fault of a later step.
                        log.errorf(e, "A step after the key store failed for guild %s", ctx.guildId());
                        stopStreams(ctx.guildId());
                        return Approved.incomplete(key);
                    }
                }).onSuccess(approved -> {
                    if (approved.incomplete()) {
                        notify(ctx, EmbedFactory.success("Relay connected", incompleteText(approved.linksRemoved())));
                        return;
                    }
                    // The key can name a world that is offline now. The message then gives the
                    // steps of a pairing with no world.
                    String onlineClientId = approved.online() ? approved.guild().clientId : null;
                    boolean linkButton = approved.linkButton();
                    List<ActionRow> rows = linkButton
                        ? List.of(ActionRow.of(LinkCommand.pairButton(guildId))) : List.of();
                    notify(ctx, EmbedFactory.success("Relay connected",
                        connectedText(onlineClientId, linkButton, missingScopes, approved.linksRemoved(),
                            approved.manyWorlds())), rows);
                    log.infof("Key request approved for guild %s", guildId);
                }).onFailure(e -> {
                    log.errorf(e, "Failed to store approved key for guild %s", guildId);
                    notify(ctx, EmbedFactory.error("Connection failed",
                        "The key was approved, but the bot could not save the configuration. Use `/settings` → Connect to relay again."));
                });
            }
            case "denied" -> {
                cancelPolling(guildId);
                notify(ctx, EmbedFactory.error("Connection denied",
                    "The relay key request was denied in the dashboard. Use `/settings` → Connect to relay to try again."));
            }
            case "expired" -> expire(ctx);
            case "exchanged" -> exchanged(ctx);
            // A "pending" status keeps the polling on.
        }
    }

    /**
     * The steps after the commit of the key: the world, the caches, the streams, the previous
     * key and the pairing link.
     *
     * @param readScopes true when the status answer gave no scope list
     */
    private Approved afterStore(PollContext ctx, StoredKey key, PreviousKey previous, String apiKey,
                                String finalClientId, boolean readScopes) {
        // The approval page gives a key for all worlds by default, and such a key
        // names no world.
        List<String> onlineWorlds = finalClientId == null
            ? onlineWorlds(key.guild()) : List.of();
        GuildConfig stored = onlineWorlds.size() == 1
            ? storeWorld(key.guild(), onlineWorlds.get(0)) : key.guild();
        // The roles of the guild go with the change event of the stored row.
        linkVerification.dropUserLists(ctx.guildId());
        linkVerification.endRequests(ctx.guildId());
        if (readScopes) scopeRefresher.refresh(stored);
        // The open streams use the previous key and client id.
        sseManager.unsubscribe(ctx.guildId());
        if (stored.sseEnabled) sseManager.subscribe(stored);
        revoke(previous, apiKey, ctx.guildId());
        boolean online = onlineWorlds.size() == 1
            || finalClientId != null && SetupCommands.findClient(coreClient, stored)
                .map(client -> client.path("isOnline").asBoolean(false)).orElse(false);
        boolean admin = ctx.discordUserId() != null && !ctx.discordUserId().isBlank();
        if (admin) {
            linkVerification.allowPairingLink(stored, ctx.discordUserId(), ctx.hookEndsAt());
        }
        // The link check reads the database, thus it runs here and not on the event loop.
        boolean linkButton = online && admin && linkVerification.pairingLinkOpen(stored, ctx.discordUserId());
        return new Approved(stored, online, linkButton, key.linksRemoved(), onlineWorlds.size() > 1, false);
    }

    /** The open streams use the previous key. They must not stay open when the restart did not run. */
    private void stopStreams(String guildId) {
        try {
            sseManager.unsubscribe(guildId);
        } catch (RuntimeException e) {
            log.warnf("Could not stop the streams of guild %s: %s", guildId, e.getMessage());
        }
    }

    /** The text of the "Relay connected" message when a step after the key store failed. */
    static String incompleteText(boolean linksRemoved) {
        return "The bot saved the relay key." + (linksRemoved ? "\n\n" + Texts.LINKS_REMOVED : "")
            + "\n\nA later step of the setup failed, thus the bot stopped the streams. The relay connection "
            + "is good. Open `/settings`, use Choose world, then turn Streaming off and on.";
    }

    /**
     * Ends the pairing of a request whose key is gone from the relay. The answer with the key
     * did not arrive here, and the relay gives a key one time only.
     */
    private void exchanged(PollContext ctx) {
        cancelPolling(ctx.guildId());
        log.warnf("The relay gave out the key of the request of guild %s, and the bot did not get it", ctx.guildId());
        notify(ctx, EmbedFactory.error("Connection failed", EXCHANGED));
    }

    /** Ends the pairing of a request that expired, by the bot clock or by the relay status. */
    private void expire(PollContext ctx) {
        cancelPolling(ctx.guildId());
        notify(ctx, EmbedFactory.error("Connection expired", EXPIRED));
    }

    /**
     * The guild row after an approval, whether its world is online now, whether the
     * message carries the {@link LinkCommand#pairButton}, whether the pairing deleted links,
     * whether the key names no world while more than one world is online, and whether a step
     * after the key store failed.
     */
    private record Approved(GuildConfig guild, boolean online, boolean linkButton, boolean linksRemoved,
                            boolean manyWorlds, boolean incomplete) {

        /** The answer when a step after the key store failed. */
        static Approved incomplete(StoredKey key) {
            return new Approved(key.guild(), false, false, key.linksRemoved(), false, true);
        }
    }

    /** The worlds that are online for the key of the guild, or none when the read fails. */
    private List<String> onlineWorlds(GuildConfig guild) {
        try {
            return SetupCommands.onlineClientIds(coreClient, guild);
        } catch (RuntimeException e) {
            log.warnf("World list read failed after the pairing of guild %s: %s", guild.guildId, e.getMessage());
            return List.of();
        }
    }

    /**
     * Stores the one world that is online as the world of a guild that has none.
     *
     * @return the row after the commit
     */
    private GuildConfig storeWorld(GuildConfig stored, String clientId) {
        GuildConfig row = guildConfigRepo.inTransaction(() -> {
            GuildConfig current = guildConfigRepo.findByGuildId(stored.guildId).orElse(null);
            if (current != null && (current.clientId == null || current.clientId.isBlank())) {
                servers.select(current, clientId);
            }
            return current;
        });
        return row == null ? stored : row;
    }

    /** The key that the guild used before this pairing. */
    record PreviousKey(String relayUrl, String apiKey) {}

    @Transactional
    PreviousKey previousKey(String guildId) {
        return guildConfigRepo.findByGuildId(guildId).map(config -> {
            try {
                return new PreviousKey(config.relayUrl, config.apiKey(keyCipher));
            } catch (RuntimeException e) {
                return null;
            }
        }).orElse(null);
    }

    /**
     * Deletes the key of the previous pairing at its relay, so that each Connect leaves one
     * live key. A failure only goes to the log: the new key works, and the admin can delete
     * the old key in the relay dashboard.
     */
    private void revoke(PreviousKey previous, String newKey, String guildId) {
        if (previous == null || previous.apiKey() == null || previous.apiKey().isBlank()
                || previous.apiKey().equals(newKey)) {
            return;
        }
        try {
            relayClient.revokeKey(previous.relayUrl(), previous.apiKey());
            log.infof("Deleted the previous relay key of guild %s", guildId);
        } catch (RuntimeException e) {
            log.warnf("Could not delete the previous relay key of guild %s: %s", guildId, e.getMessage());
        }
    }

    /**
     * The text of the "Relay connected" message. With no world online, the first next step
     * names the one screen that chooses a world, and the "World connected" message of that
     * screen carries the {@link LinkCommand#pairButton}. With a world, this message carries it
     * when {@code linkButton} is true. It is false when the world already has a GM link.
     *
     * @param clientId     the world of the guild when it is online now, or null
     * @param linksRemoved true when the pairing deleted the links of the guild
     * @param manyWorlds   true when the guild has no world because more than one world is online
     */
    static String connectedText(String clientId, boolean linkButton, List<String> missingScopes,
                                boolean linksRemoved, boolean manyWorlds) {
        StringBuilder text = new StringBuilder("The bot saved the relay key.");
        if (clientId != null) text.append("\nClient ID: `").append(clientId).append('`');
        if (linksRemoved) text.append("\n\n").append(Texts.LINKS_REMOVED);
        if (!missingScopes.isEmpty()) {
            text.append("\n\nThe approved key does not have these scopes: `")
                .append(String.join("`, `", missingScopes)).append("`. ")
                .append(Texts.REPAIR_RELAY);
        }
        text.append("\n\nNext steps:\n");
        if (clientId == null && manyWorlds) {
            text.append("- More than one Foundry world is online. Use `/settings` → Choose world to ")
                .append("select the world.\n");
        } else if (clientId == null) {
            text.append("- No Foundry world is online now. Open your world with the REST API module ")
                .append("active, then use `/settings` → Choose world.\n");
        }
        text.append("- `/settings` → Set channels, then turn on Streaming\n");
        if (clientId == null) {
            text.append("- After you choose the world, click **Link your Foundry user** on the World connected "
                + "message and choose your Foundry user\n");
        } else if (linkButton) {
            text.append("- Click **Link your Foundry user** below and choose your Foundry user\n");
        }
        text.append("- Each player runs `/link` for their own Foundry user");
        return text.toString();
    }

    /** Scopes that the approver left out. */
    static List<String> missingScopes(JsonNode granted) {
        List<String> missing = new ArrayList<>();
        for (String required : REQUIRED_SCOPES) {
            boolean found = false;
            for (JsonNode s : granted) if (required.equals(s.asText())) { found = true; break; }
            if (!found) missing.add(required);
        }
        return missing;
    }

    /**
     * The guild row after a pairing.
     *
     * @param linksRemoved true when the pairing deleted one link or more
     */
    record StoredKey(GuildConfig guild, boolean linksRemoved) {}

    /**
     * Stores the key. A link is the word of the relay account that held the world, and the
     * relay does not tell the bot which account approved a key. Thus each pairing deletes each
     * link of the guild, in the same transaction.
     *
     * <p>The lock on the guild row comes before the delete. A link request that ends at the
     * same time locks the same row: its link is stored before the delete, or it sees the new
     * row and stores no link.
     */
    @Transactional
    StoredKey storeApprovedKey(
            String guildId, String relayUrl, String apiKey, String clientId, String grantedScopes) {
        Optional<GuildConfig> previous = Optional.ofNullable(
            guildConfigRepo.findById(guildId, LockModeType.PESSIMISTIC_WRITE));
        long removed = userMappingRepo.deleteGuild(guildId);
        if (removed > 0) {
            log.infof("Guild %s paired again, deleted %d links", guildId, removed);
        }
        GuildConfig config = previous
            .orElseGet(() -> { GuildConfig c = new GuildConfig(); c.guildId = guildId; return c; });
        config.relayUrl = relayUrl;
        config.storeApiKey(keyCipher, apiKey);
        config.foundryServer = null;
        config.clientId = servers.restricted() ? null : clientId;
        config.grantedScopes = grantedScopes;
        guildConfigRepo.upsert(config);
        return new StoredKey(config, removed > 0);
    }

    /**
     * Ephemeral follow-up to the admin who started the pairing. If the hook is unusable, the
     * message goes to the admin as a direct message.
     */
    private void notify(PollContext ctx, MessageEmbed embed) {
        notify(ctx, embed, List.of());
    }

    private void notify(PollContext ctx, MessageEmbed embed, List<ActionRow> rows) {
        if (ctx.hook() != null) {
            try {
                ctx.hook().sendMessageEmbeds(embed).addComponents(rows.toArray(ActionRow[]::new))
                    .setEphemeral(true).queue(() -> {}, e -> {
                        logFailure(ctx, "Interaction hook", e);
                        notifyAdmin(ctx, embed, rows);
                    });
                return;
            } catch (RuntimeException e) {
                logFailure(ctx, "Interaction hook", e);
            }
        }
        notifyAdmin(ctx, embed, rows);
    }

    private static void logFailure(PollContext ctx, String path, Throwable e) {
        log.warnf("%s unavailable for the pairing of guild %s: %s", path, ctx.guildId(), e.getMessage());
    }

    private static void notifyAdmin(PollContext ctx, MessageEmbed embed, List<ActionRow> rows) {
        if (ctx.jda() == null || ctx.discordUserId() == null || ctx.discordUserId().isBlank()) return;
        try {
            ctx.jda().openPrivateChannelById(ctx.discordUserId())
                .flatMap(dm -> dm.sendMessageEmbeds(embed).setComponents(rows))
                .queue(m -> {}, e -> logFailure(ctx, "Direct message", e));
        } catch (RuntimeException e) {
            logFailure(ctx, "Direct message", e);
        }
    }
}
