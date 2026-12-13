package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Calls the encounter endpoints of the relay: start, turns, initiative, combatants and end. */
@ApplicationScoped
public class FoundryEncounterClient {

    @Inject
    FoundryRelayClient client;

    /**
     * Lists the encounters as one Foundry user sees them.
     *
     * <p>Foundry removes the hidden combatants and the hit points that the user cannot see.
     * A call with no user gets the GM view, thus the answer of such a call is not for a player.
     *
     * @param userId the Foundry user who gets the answer, or null for the GM view
     */
    public JsonNode listEncounters(GuildConfig guild, String userId) {
        return client.get(guild, "/encounters", params(userId));
    }

    public JsonNode startEncounter(GuildConfig guild, boolean rollAll, boolean startWithPlayers, String userId) {
        Map<String, Object> body = new HashMap<>();
        body.put("rollAll", rollAll);
        body.put("startWithPlayers", startWithPlayers);
        return client.post(guild, "/start-encounter", body, params(userId));
    }

    public JsonNode nextTurn(GuildConfig guild, String encounterId, String userId) {
        Map<String, String> qp = params(userId);
        if (encounterId != null) qp.put("encounter", encounterId);
        return client.post(guild, "/next-turn", Map.of(), qp);
    }

    public JsonNode lastTurn(GuildConfig guild, String encounterId, String userId) {
        Map<String, String> qp = params(userId);
        if (encounterId != null) qp.put("encounter", encounterId);
        return client.post(guild, "/last-turn", Map.of(), qp);
    }

    public JsonNode endEncounter(GuildConfig guild, String encounterId, String userId) {
        Map<String, String> qp = params(userId);
        if (encounterId != null) qp.put("encounter", encounterId);
        return client.post(guild, "/end-encounter", Map.of(), qp);
    }

    public JsonNode setInitiative(GuildConfig guild, String encounterId, String combatantId,
                                  double initiative, String userId) {
        return client.patch(guild, combatantPath(encounterId, combatantId) + "/initiative",
            Map.of("initiative", initiative), params(userId));
    }

    public JsonNode rerollInitiative(GuildConfig guild, String encounterId, String combatantId, String userId) {
        return client.post(guild, combatantPath(encounterId, combatantId) + "/reroll", Map.of(), params(userId));
    }

    /** Removes the combatants of these token or actor uuids from the encounter. */
    public JsonNode removeCombatants(GuildConfig guild, String encounterId, List<String> uuids, String userId) {
        return client.post(guild, "/remove-from-encounter",
            Map.of("encounter", encounterId, "uuids", uuids), params(userId));
    }

    private static String combatantPath(String encounterId, String combatantId) {
        return "/encounters/" + FoundryRelayClient.pathSegment(encounterId)
            + "/combatants/" + FoundryRelayClient.pathSegment(combatantId);
    }

    private Map<String, String> params(String userId) {
        Map<String, String> map = new HashMap<>();
        if (userId != null && !userId.isBlank()) map.put("userId", userId);
        return map;
    }
}
