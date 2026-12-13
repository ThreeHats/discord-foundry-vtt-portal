package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Wraps the /dnd5e/* relay endpoints that a panel control calls. The capability engine calls
 * the other /dnd5e/* endpoints from the overlay.
 */
@ApplicationScoped
public class FoundryDnd5eClient {

    @Inject
    FoundryRelayClient client;

    // Actor Details

    private static final String ALL_DETAILS =
        "[\"stats\",\"abilities\",\"skills\",\"details\",\"conditions\",\"resources\",\"items\",\"spells\",\"features\"]";

    public JsonNode getActorDetails(GuildConfig guild, String actorUuid, String userId) {
        return actorDetails(guild, actorUuid, ALL_DETAILS, userId);
    }

    /** The details, from a call that ends after {@code timeout}. */
    public JsonNode getActorDetails(GuildConfig guild, String actorUuid, String userId, Duration timeout) {
        Map<String, String> qp = params(userId);
        qp.put("actorUuid", actorUuid);
        qp.put("details", ALL_DETAILS);
        return client.get(guild, "/dnd5e/get-actor-details", qp, timeout);
    }

    /** Only the {@code stats} part of the details: name, hit points, AC, initiative bonus. */
    public JsonNode getActorStats(GuildConfig guild, String actorUuid, String userId) {
        return actorDetails(guild, actorUuid, "[\"stats\"]", userId);
    }

    private JsonNode actorDetails(GuildConfig guild, String actorUuid, String details, String userId) {
        Map<String, String> qp = params(userId);
        qp.put("actorUuid", actorUuid);
        qp.put("details", details);
        return client.get(guild, "/dnd5e/get-actor-details", qp);
    }

    /** Adds experience to an actor. A negative amount takes it away. */
    public JsonNode modifyExperience(GuildConfig guild, String actorUuid, int amount, String userId) {
        Map<String, Object> body = new HashMap<>();
        body.put("actorUuid", actorUuid);
        body.put("amount", amount);
        return client.post(guild, "/dnd5e/modify-experience", body, params(userId));
    }

    public JsonNode shortRest(GuildConfig guild, String actorUuid, String userId) {
        Map<String, Object> body = new HashMap<>();
        body.put("actorUuid", actorUuid);
        return client.post(guild, "/dnd5e/short-rest", body, params(userId));
    }

    public JsonNode longRest(GuildConfig guild, String actorUuid, String userId) {
        Map<String, Object> body = new HashMap<>();
        body.put("actorUuid", actorUuid);
        return client.post(guild, "/dnd5e/long-rest", body, params(userId));
    }

    public JsonNode abilitySave(GuildConfig guild, String actorUuid, String ability, String advantage, String userId) {
        Map<String, Object> body = new HashMap<>();
        body.put("actorUuid", actorUuid);
        body.put("ability", ability);
        applyAdvantage(body, advantage);
        body.put("createChatMessage", true);
        return client.post(guild, "/dnd5e/ability-save", body, params(userId));
    }

    public JsonNode abilityCheck(GuildConfig guild, String actorUuid, String ability, String advantage, String userId) {
        Map<String, Object> body = new HashMap<>();
        body.put("actorUuid", actorUuid);
        body.put("ability", ability);
        applyAdvantage(body, advantage);
        body.put("createChatMessage", true);
        return client.post(guild, "/dnd5e/ability-check", body, params(userId));
    }

    public JsonNode deathSave(GuildConfig guild, String actorUuid, String userId) {
        Map<String, Object> body = new HashMap<>();
        body.put("actorUuid", actorUuid);
        body.put("createChatMessage", true);
        return client.post(guild, "/dnd5e/death-save", body, params(userId));
    }

    // createChatMessage: module 4.0.0 posts the chat card only when the field is true, although
    // the relay documents true as the default. Without the card, nothing reaches #rolls.

    private void applyAdvantage(Map<String, Object> body, String advantage) {
        if ("advantage".equals(advantage)) body.put("advantage", true);
        else if ("disadvantage".equals(advantage)) body.put("disadvantage", true);
    }

    private Map<String, String> params(String userId) {
        Map<String, String> map = new HashMap<>();
        if (userId != null && !userId.isBlank()) {
            map.put("userId", userId);
        }
        return map;
    }
}
