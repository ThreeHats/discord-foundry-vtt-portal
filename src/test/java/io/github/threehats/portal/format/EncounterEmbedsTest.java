package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The roster of an encounter, for one user and for every member of a channel. */
class EncounterEmbedsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A combat event of the module: the GM view, with a turn index and no currentCombatantId. */
    private static final String EVENT = """
        {"encounterId": "enc1", "round": 2, "turn": %d, "combatants": [
          {"id": "a", "name": "Assassin", "initiative": 20, "hidden": true, "playerOwned": false,
           "hp": {"value": 40, "max": 52}},
          {"id": "b", "name": "Lia", "initiative": 15, "hidden": false, "playerOwned": true,
           "hp": {"value": 20, "max": 24}},
          {"id": "c", "name": "Goblin", "initiative": 10, "hidden": false, "playerOwned": false,
           "hp": {"value": 5, "max": 7}}]}
        """;

    private static JsonNode event(int turn) throws Exception {
        return MAPPER.readTree(EVENT.formatted(turn));
    }

    private static String text(JsonNode encounter) {
        return EncounterEmbeds.roster(encounter, "Encounter").getDescriptionBuilder().toString();
    }

    @Test
    void thePublicViewHasNoHiddenCombatant() throws Exception {
        JsonNode view = EncounterEmbeds.publicView(event(1));

        assertEquals(2, view.path("combatants").size());
        assertFalse(view.toString().contains("Assassin"), view.toString());
        assertFalse(text(view).contains("Assassin"), text(view));
    }

    @Test
    void thePublicViewKeepsTheHitPointsOfAPlayerCharacterOnly() throws Exception {
        JsonNode view = EncounterEmbeds.publicView(event(1));

        assertEquals(20, view.path("combatants").path(0).path("hp").path("value").asInt());
        assertFalse(view.path("combatants").path(1).has("hp"), view.toString());
        assertTrue(text(view).contains("20/24"), text(view));
        assertFalse(text(view).contains("5/7"), text(view));
    }

    @Test
    void aRowWithNoPlayerOwnedFieldLosesItsHitPointsInThePublicView() throws Exception {
        JsonNode list = MAPPER.readTree("""
            {"id": "enc1", "turn": 0, "currentCombatantId": "b", "combatants": [
              {"id": "b", "name": "Lia", "hidden": false, "hp": {"value": 20, "max": 24}}]}
            """);

        JsonNode view = EncounterEmbeds.publicView(list);

        assertEquals("Lia", view.path("combatants").path(0).path("name").asText());
        assertFalse(view.path("combatants").path(0).has("hp"), view.toString());
        assertFalse(text(view).contains("20/24"), text(view));
    }

    @Test
    void theTurnMarkerStaysOnTheActiveCombatantWhenAHiddenOneComesFirst() throws Exception {
        String[] rows = text(EncounterEmbeds.publicView(event(2))).split("\n");

        assertEquals(2, rows.length);
        assertTrue(rows[0].startsWith(Glyphs.TURN_IDLE) && rows[0].contains("Lia"), rows[0]);
        assertTrue(rows[1].startsWith(Glyphs.TURN_CURRENT) && rows[1].contains("Goblin"), rows[1]);
    }

    @Test
    void theTurnOfAHiddenCombatantMarksNoRow() throws Exception {
        JsonNode view = EncounterEmbeds.publicView(event(0));

        assertTrue(view.path("currentCombatantId").isNull(), view.toString());
        assertFalse(text(view).contains(Glyphs.TURN_CURRENT), text(view));
    }

    @Test
    void aPublicViewWithOnlyHiddenCombatantsSaysNoCombatants() throws Exception {
        JsonNode encounter = MAPPER.readTree("""
            {"turn": 0, "combatants": [{"id": "a", "name": "Assassin", "hidden": true}]}
            """);

        assertEquals("No combatants.", text(EncounterEmbeds.publicView(encounter)));
    }

    @Test
    void aListThatNamesNoActiveCombatantMarksNoRow() throws Exception {
        JsonNode list = MAPPER.readTree("""
            {"id": "enc1", "turn": null, "currentCombatantId": null, "combatants": [
              {"id": "b", "name": "Lia"}, {"id": "c", "name": "Goblin"}]}
            """);

        String roster = text(list);

        assertTrue(roster.contains("Lia") && roster.contains("Goblin"), roster);
        assertFalse(roster.contains(Glyphs.TURN_CURRENT), roster);
    }

    @Test
    void theRosterOfOneUserShowsTheHitPointsThatFoundryGave() throws Exception {
        JsonNode list = MAPPER.readTree("""
            {"id": "enc1", "turn": 0, "currentCombatantId": "b", "combatants": [
              {"id": "b", "name": "Lia", "hp": {"value": 20, "max": 24}},
              {"id": "c", "name": "Goblin", "hp": null}]}
            """);

        String roster = text(list);

        assertTrue(roster.contains("20/24"), roster);
        assertTrue(roster.split("\n")[0].startsWith(Glyphs.TURN_CURRENT), roster);
    }

    @Test
    void theRosterShowsAnInitiativeOfZeroAndBelowAndNoneForACombatantThatDidNotRoll() throws Exception {
        String roster = text(MAPPER.readTree("""
            {"id": "enc1", "turn": 0, "combatants": [
              {"id": "a", "name": "Lia", "initiative": 0},
              {"id": "b", "name": "Slug", "initiative": -2},
              {"id": "c", "name": "Late", "initiative": null}]}
            """));

        assertTrue(roster.contains("**Lia** *(0)*"), roster);
        assertTrue(roster.contains("**Slug** *(-2)*"), roster);
        assertTrue(roster.contains("**Late**\n"), roster);
    }

    /**
     * An event of a system that puts ties in its own order (pf2e puts the monster first). The
     * default order of Foundry puts id "aaa" before "zzz".
     */
    private static JsonNode tie(int turn, boolean currentModule) throws Exception {
        return MAPPER.readTree("""
            {"encounterId": "enc1", "round": 1, "turn": %d%s, "combatants": [
              {"id": "zzz", "name": "Ogre", "initiative": 15, "hidden": false, "playerOwned": false},
              {"id": "aaa", "name": "Lia", "initiative": 15, "hidden": false, "playerOwned": true}]}
            """.formatted(turn, currentModule ? ", \"combatantVisibility\": true" : ""));
    }

    @Test
    void theRosterOfAnEventKeepsTheOrderOfTheEventAndMarksTheRowAtItsTurnIndex() throws Exception {
        String[] first = text(EncounterEmbeds.publicView(tie(0, true))).split("\n");
        assertTrue(first[0].contains("Ogre") && first[0].startsWith(Glyphs.TURN_CURRENT), first[0]);
        assertTrue(first[1].contains("Lia") && !first[1].startsWith(Glyphs.TURN_CURRENT), first[1]);

        String[] second = text(EncounterEmbeds.publicView(tie(1, true))).split("\n");
        assertTrue(second[0].contains("Ogre") && !second[0].startsWith(Glyphs.TURN_CURRENT), second[0]);
        assertTrue(second[1].contains("Lia") && second[1].startsWith(Glyphs.TURN_CURRENT), second[1]);
    }

    @Test
    void theRosterOfAnEventOfAnOldModuleIsSortedByInitiativeThenId() throws Exception {
        String[] rows = text(EncounterEmbeds.publicView(tie(0, false))).split("\n");

        assertTrue(rows[0].contains("Lia") && rows[0].startsWith(Glyphs.TURN_CURRENT), rows[0]);
        assertTrue(rows[1].contains("Ogre"), rows[1]);
    }
}
