package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.menu.feed.RelayJson;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Wraps core relay endpoints: /get, /update, /increase, /decrease, /roll,
 * /effects, /targets, /search, /chat, /users, /user, /players/prompt,
 * /world-info, /clients, /key
 */
@ApplicationScoped
public class FoundryCoreClient {

    private static final Logger log = Logger.getLogger(FoundryCoreClient.class);

    @Inject FoundryServers servers = FoundryServers.UNRESTRICTED;
    @Inject
    FoundryRelayClient client;

    public JsonNode getEntity(GuildConfig guild, String uuid, String userId) {
        Map<String, String> params = params(userId);
        params.put("uuid", uuid);
        return client.get(guild, "/get", params);
    }

    public JsonNode updateEntity(GuildConfig guild, String uuid, Map<String, Object> data, String userId) {
        Map<String, String> qp = params(userId);
        qp.put("uuid", uuid);
        return client.put(guild, "/update", Map.of("data", data), qp);
    }

    public JsonNode increase(GuildConfig guild, String uuid, String attribute, Number amount, String userId) {
        Map<String, String> qp = params(userId);
        qp.put("uuid", uuid);
        return client.post(guild, "/increase", Map.of("attribute", attribute, "amount", amount), qp);
    }

    public JsonNode decrease(GuildConfig guild, String uuid, String attribute, Number amount, String userId) {
        Map<String, String> qp = params(userId);
        qp.put("uuid", uuid);
        return client.post(guild, "/decrease", Map.of("attribute", attribute, "amount", amount), qp);
    }

    public JsonNode roll(GuildConfig guild, String formula, String flavor, boolean createChatMessage, String userId) {
        Map<String, Object> body = new HashMap<>();
        body.put("formula", formula);
        if (flavor != null) body.put("flavor", flavor);
        body.put("createChatMessage", createChatMessage);
        return client.post(guild, "/roll", body, params(userId));
    }

    /** The active effects of an actor. Each row holds {@code id}, {@code name} and {@code statuses}. */
    public JsonNode getEffects(GuildConfig guild, String uuid, String userId) {
        Map<String, String> qp = params(userId);
        qp.put("uuid", uuid);
        JsonNode body = FoundryRelayClient.unwrap(client.get(guild, "/effects", qp));
        return body.isArray() ? body : body.path("effects");
    }

    /** Applies one status effect, by its exact id from the world's effect list, to an actor. */
    public JsonNode addEffect(GuildConfig guild, String uuid, String statusId, String userId) {
        return client.post(guild, "/effects", Map.of("uuid", uuid, "statusId", statusId), params(userId));
    }

    /** Removes one active effect, by its embedded id, from an actor. */
    public JsonNode removeEffect(GuildConfig guild, String uuid, String effectId, String userId) {
        return client.delete(guild, "/effects", Map.of("uuid", uuid, "effectId", effectId), params(userId));
    }

    /**
     * The tokens that one Foundry user targets. Each row holds {@code tokenUuid} and
     * {@code name}.
     */
    public JsonNode getTargets(GuildConfig guild, String userId) {
        JsonNode body = FoundryRelayClient.unwrap(client.get(guild, "/targets", params(userId)));
        return body.isArray() ? body : body.path("targets");
    }

    /** Replaces the targets of one Foundry user with these tokens. */
    public JsonNode putTargets(GuildConfig guild, List<String> tokenUuids, String userId) {
        return client.put(guild, "/targets", Map.of("uuids", tokenUuids), params(userId));
    }

    /** Releases every target of one Foundry user. */
    public JsonNode clearTargets(GuildConfig guild, String userId) {
        return client.delete(guild, "/targets", Map.of(), params(userId));
    }

    /** Lists the Foundry users. The answer is an array, or a missing node when it holds no list. */
    public JsonNode getUsers(GuildConfig guild) {
        return RelayJson.collection(client.get(guild, "/users", Map.of()), "users");
    }

    /**
     * The Foundry users, or an empty list when the world cannot answer.
     *
     * <p>The read carries no claim, because the module answers a claimed non-GM with an
     * empty list. Foundry shows the same list to every player, so this reveals nothing new.
     */
    public List<JsonNode> usersOrEmpty(GuildConfig guild) {
        return usersOrEmpty(guild, null);
    }

    /**
     * Like {@link #usersOrEmpty(GuildConfig)}, from a call that ends after {@code timeout}.
     *
     * @param timeout the limit of the call, or null for the limits of the normal client
     */
    public List<JsonNode> usersOrEmpty(GuildConfig guild, Duration timeout) {
        List<JsonNode> out = new ArrayList<>();
        try {
            JsonNode users = timeout == null
                ? getUsers(guild)
                : RelayJson.collection(client.get(guild, "/users", Map.of(), timeout), "users");
            users.forEach(out::add);
        } catch (RuntimeException e) {
            log.warnf("Could not read the Foundry users of guild %s: %s", guild.guildId, e.getMessage());
        }
        return out;
    }

    /** One Foundry user by {@code _id}. The call has no {@code userId}, thus it has GM authority. */
    public JsonNode getUser(GuildConfig guild, String foundryUserId) {
        return FoundryRelayClient.unwrap(client.get(guild, "/user", Map.of("id", foundryUserId)));
    }

    /** Like {@link #getUser(GuildConfig, String)}, from a call that ends after {@code timeout}. */
    public JsonNode getUser(GuildConfig guild, String foundryUserId, Duration timeout) {
        return FoundryRelayClient.unwrap(client.get(guild, "/user", Map.of("id", foundryUserId), timeout));
    }

    /**
     * Asks Foundry users a free-text question. The call has no {@code userId}: the bot is
     * not a Foundry user, and the relay route is GM level.
     */
    public JsonNode createPrompt(GuildConfig guild, List<String> foundryUserIds, String question,
                                 int timeoutSeconds, String visibility) {
        Map<String, Object> body = new HashMap<>();
        body.put("users", foundryUserIds);
        body.put("question", question);
        body.put("timeoutSeconds", timeoutSeconds);
        body.put("visibility", visibility);
        return client.post(guild, "/players/prompt", body);
    }

    public JsonNode getPromptStatus(GuildConfig guild, String promptId) {
        return client.get(guild, "/players/prompt/" + FoundryRelayClient.pathSegment(promptId), Map.of());
    }

    public JsonNode getOwnedActors(GuildConfig guild, String foundryUserId) {
        return getOwnedActors(guild, foundryUserId, 0);
    }

    /** @param limit the search limit, or 0 for the default of the module */
    public JsonNode getOwnedActors(GuildConfig guild, String foundryUserId, int limit) {
        Map<String, String> params = new HashMap<>();
        if (limit > 0) params.put("limit", Integer.toString(limit));
        params.put("filter", "Actor");
        params.put("ownedByUserId", foundryUserId);
        params.put("excludeCompendiums", "true");
        // Not minified: the full entry has the subType field. That field separates
        // the player characters from the NPCs. A GM owns every NPC of the world.
        return client.get(guild, "/search", params);
    }

    public JsonNode getChatHistory(GuildConfig guild, int limit, String userId) {
        Map<String, String> qp = params(userId);
        qp.put("limit", String.valueOf(limit));
        return client.get(guild, "/chat", qp);
    }

    public JsonNode sendChatMessage(GuildConfig guild, String content, String whisperTarget, String alias, String userId) {
        return sendChatMessage(guild, content, whisperTarget, alias, userId, null);
    }

    public JsonNode sendChatMessage(GuildConfig guild, String content, String whisperTarget, String alias, String userId, String speakerUuid) {
        Map<String, Object> body = new HashMap<>();
        body.put("content", content);
        if (whisperTarget != null && !whisperTarget.isBlank()) {
            body.put("whisper", new String[]{whisperTarget});
        }
        if (alias != null && !alias.isBlank()) body.put("alias", alias);
        if (speakerUuid != null && !speakerUuid.isBlank()) body.put("speaker", speakerUuid);
        return client.post(guild, "/chat", body, params(userId));
    }

    public JsonNode getWorldInfo(GuildConfig guild, String userId) {
        return client.get(guild, "/world-info", params(userId));
    }

    /** Always returns the client array. The relay wraps it as {@code {"total": n, "clients": [...]}}. */
    public JsonNode getClients(GuildConfig guild) {
        try {
            return servers.filter(guild, FoundryRelayClient.unwrap(client.getWithoutWorld(guild, "/clients")));
        } catch (RuntimeException e) {
            if (servers.restricted()) servers.forget(guild.guildId);
            throw e;
        }
    }

    /** The scopes, worlds and limits of the guild key. The relay answers with no envelope. */
    public JsonNode getKeyInfo(GuildConfig guild) {
        return client.getWithoutWorld(guild, "/key");
    }

    /** Like {@link #getKeyInfo(GuildConfig)}, but the call ends after {@code timeout}. */
    public JsonNode getKeyInfo(GuildConfig guild, Duration timeout) {
        return client.getWithoutWorld(guild, "/key", timeout);
    }

    private Map<String, String> params(String userId) {
        Map<String, String> map = new HashMap<>();
        if (userId != null && !userId.isBlank()) {
            map.put("userId", userId);
        }
        return map;
    }
}
