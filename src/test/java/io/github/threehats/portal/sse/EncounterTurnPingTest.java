package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Proves that the turn ping of the encounter channel does not point at a hidden combatant. */
class EncounterTurnPingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A combat-turn event of the module: the GM view, in turn order. */
    private static JsonNode turn(int index) throws Exception {
        return MAPPER.readTree("""
            {"encounterId": "enc1", "round": 1, "turn": %d, "combatants": [
              {"id": "a", "name": "Lia", "initiative": 20, "hidden": false, "actorUuid": "Actor.lia"},
              {"id": "b", "name": "Scout", "initiative": 15, "hidden": true, "actorUuid": "Actor.scout"},
              {"id": "c", "name": "Token only", "initiative": 10, "hidden": false, "actorUuid": null}]}
            """.formatted(index));
    }

    @Test
    void theTurnOfAVisibleCombatantGivesItsActor() throws Exception {
        assertEquals("Actor.lia", SseSubscriptionManager.turnActorUuid(turn(0)));
    }

    @Test
    void theTurnOfAHiddenCombatantGivesNoActor() throws Exception {
        assertNull(SseSubscriptionManager.turnActorUuid(turn(1)));
    }

    @Test
    void aCombatantWithNoActorGivesNoActor() throws Exception {
        assertNull(SseSubscriptionManager.turnActorUuid(turn(2)));
        assertNull(SseSubscriptionManager.turnActorUuid(turn(7)));
    }

    /**
     * An event of a system that puts ties in its own order (pf2e puts the monster first). The
     * default order of Foundry puts id "aaa" before "zzz".
     */
    private static JsonNode tie(int index, boolean ogreHidden, boolean currentModule) throws Exception {
        return MAPPER.readTree("""
            {"encounterId": "enc1", "round": 1, "turn": %d%s, "combatants": [
              {"id": "zzz", "name": "Ogre", "initiative": 15, "hidden": %s, "actorUuid": "Actor.ogre"},
              {"id": "aaa", "name": "Lia", "initiative": 15, "hidden": false, "actorUuid": "Actor.lia"}]}
            """.formatted(index, currentModule ? ", \"combatantVisibility\": true" : "", ogreHidden));
    }

    @Test
    void thePingFollowsTheOrderOfTheEvent() throws Exception {
        assertEquals("Actor.ogre", SseSubscriptionManager.turnActorUuid(tie(0, false, true)));
        assertEquals("Actor.lia", SseSubscriptionManager.turnActorUuid(tie(1, false, true)));
    }

    @Test
    void theTurnOfAHiddenCombatantThatTheSortWouldMoveGivesNoActor() throws Exception {
        assertNull(SseSubscriptionManager.turnActorUuid(tie(0, true, true)));
    }

    @Test
    void anEventOfAnOldModuleIsSortedBeforeTheTurnIndexIsRead() throws Exception {
        assertEquals("Actor.lia", SseSubscriptionManager.turnActorUuid(tie(0, false, false)));
    }
}
