package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.RenderKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves the {@code /do} autocomplete list.
 *
 * <p>The test endpoint of the bot models a command, a button, a select and a modal. It does
 * not model an autocomplete request, so the choice building is proved here instead.
 */
class CapabilitySearchTest {

    private static CapabilityView cap(String id, String label, MenuHub hub, String group,
                                      String summary) {
        return new CapabilityView(id, label, hub, group, AccessLevel.PLAYER, null,
            RenderKind.RAW, null, summary);
    }

    private static final CapabilityView SKILL =
        cap("post_dnd5e_skill_check", "Skill check", MenuHub.SHEET, "Checks", "Rolls a skill.");
    private static final CapabilityView SAVE =
        cap("post_dnd5e_ability_save", "Saving throw", MenuHub.SHEET, "Checks", "Rolls a save.");
    private static final CapabilityView LONG_REST =
        cap("post_dnd5e_long_rest", "Long rest", MenuHub.SHEET, "Rests", "Takes a long rest.");
    private static final CapabilityView SEND =
        cap("post_chat", "Send a message", MenuHub.CHAT, "Messages", "Posts to the chat log.");
    private static final CapabilityView SCENES =
        cap("get_scene", "List the scenes", MenuHub.WORLD, "Scenes", "Names every scene.");
    private static final CapabilityView ROLL =
        cap("post_roll", "Roll dice", MenuHub.ROLL, "Dice", "Makes a roll.");

    private static final List<CapabilityView> ALL =
        List.of(SKILL, SAVE, LONG_REST, SEND, SCENES, ROLL);

    private static List<String> values(List<CapabilitySearch.Suggestion> found) {
        List<String> out = new ArrayList<>(found.size());
        found.forEach(s -> out.add(s.value()));
        return out;
    }

    @Test
    void aChoiceNamesTheActionAndWhereItLives() {
        assertEquals("Skill check — /sheet · Checks", CapabilitySearch.name(SKILL));
        assertEquals("Roll dice — /roll · Dice", CapabilitySearch.name(ROLL));
    }

    @Test
    void aChoiceCarriesTheOperationIdAsItsValue() {
        assertEquals("post_dnd5e_skill_check", CapabilitySearch.suggest(SKILL).value());
    }

    @Test
    void aLabelThatStartsWithTheTextComesFirst() {
        List<String> found = values(CapabilitySearch.rank(ALL, "roll", 25));
        assertEquals("post_roll", found.get(0), "Roll dice starts with the text");
        assertTrue(found.contains("post_dnd5e_skill_check"), "the summary of Skill check holds it");
    }

    @Test
    void aWordOfTheLabelBeatsAWordOfTheSummary() {
        List<String> found = values(CapabilitySearch.rank(ALL, "message", 25));
        assertEquals("post_chat", found.get(0), "Send a message holds the word in its label");
    }

    @Test
    void aGroupNameFindsEveryActionOfTheGroup() {
        List<String> found = values(CapabilitySearch.rank(ALL, "checks", 25));
        assertTrue(found.contains("post_dnd5e_skill_check"));
        assertTrue(found.contains("post_dnd5e_ability_save"));
    }

    @Test
    void aHubNameFindsTheActionsOfThatHub() {
        List<String> found = values(CapabilitySearch.rank(ALL, "world", 25));
        assertTrue(found.contains("get_scene"), "the /world hub holds the scene list");
    }

    @Test
    void theListNeverGrowsPastTheDiscordLimit() {
        List<CapabilityView> many = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            many.add(cap("id_" + i, "Roll " + i, MenuHub.ROLL, "Dice", "Rolls."));
        }
        assertEquals(CapabilitySearch.MAX_CHOICES, CapabilitySearch.rank(many, "roll", 100).size());
        assertEquals(5, CapabilitySearch.rank(many, "roll", 5).size());
    }

    @Test
    void aChoiceNameStaysInsideTheDiscordLimit() {
        CapabilityView wide = cap("wide", "x".repeat(300), MenuHub.WORLD, "Scenes", "");
        String name = CapabilitySearch.name(wide);
        assertTrue(name.length() <= CapabilitySearch.MAX_NAME_LENGTH,
            "the name is " + name.length() + " characters");
        assertTrue(name.endsWith("/world · Scenes"), "the place survives the cut: " + name);
    }

    @Test
    void anEmptyTextShowsOneActionOfEachHub() {
        List<CapabilitySearch.Suggestion> found = CapabilitySearch.rank(ALL, "", 3);
        List<String> values = values(found);
        assertEquals(3, values.size());
        assertEquals(List.of("post_dnd5e_skill_check", "get_scene", "post_chat"), values,
            "one from each hub in hub order, before a second entry of any hub");
    }

    @Test
    void textThatMatchesNothingGivesNothing() {
        assertTrue(CapabilitySearch.rank(ALL, "zzzz", 25).isEmpty());
        assertNull(CapabilitySearch.best(ALL, "zzzz"));
    }

    @Test
    void theSubmitPathReadsTheIdThatTheListSent() {
        MenuAction found = CapabilitySearch.best(ALL, "post_dnd5e_long_rest");
        assertNotNull(found);
        assertEquals("post_dnd5e_long_rest", found.id());
    }

    @Test
    void theSubmitPathAlsoReadsTextThatTheUserTyped() {
        MenuAction found = CapabilitySearch.best(ALL, "long rest");
        assertNotNull(found);
        assertEquals("post_dnd5e_long_rest", found.id());
    }

    @Test
    void aListFilteredForOneReaderNeverOffersAnotherReadersAction() {
        // The command ranks whatever the catalog gives. A hidden entry is not in the list,
        // so no text can reach it.
        List<CapabilityView> forPlayer = List.of(SKILL, ROLL);
        assertNull(CapabilitySearch.best(forPlayer, "List the scenes"));
        assertTrue(values(CapabilitySearch.rank(forPlayer, "scene", 25)).isEmpty());
    }

    // ------------------------------------------------- per hub action option

    @Test
    @DisplayName("a hub list holds that hub alone")
    void scopesTheListToOneHub() {
        assertEquals(List.of(SKILL, SAVE, LONG_REST), CapabilitySearch.inHub(ALL, MenuHub.SHEET));
        assertEquals(List.of(ROLL), CapabilitySearch.inHub(ALL, MenuHub.ROLL));
        assertEquals(List.of(), CapabilitySearch.inHub(ALL, MenuHub.SETTINGS));
        assertEquals(List.of(), CapabilitySearch.inHub(null, MenuHub.ROLL));
        assertEquals(List.of(), CapabilitySearch.inHub(ALL, null));
    }

    @Test
    @DisplayName("inside one hub a choice shows the label alone")
    void showsTheLabelAloneInsideAHub() {
        List<CapabilitySearch.Suggestion> found = CapabilitySearch.rank(
            CapabilitySearch.inHub(ALL, MenuHub.SHEET), "skill", 25, CapabilitySearch.Place.LABEL);
        assertEquals("Skill check", found.get(0).name());
        assertEquals("Skill check — /sheet · Checks",
            CapabilitySearch.rank(ALL, "skill", 25).get(0).name());
    }

    @Test
    @DisplayName("inside one hub two choices of the same label name their groups")
    void namesTheGroupToBreakATie() {
        CapabilityView partyRest = cap("post_party_long_rest", "Long rest", MenuHub.SHEET, "Party",
            "The whole party rests.");
        List<CapabilitySearch.Suggestion> found = CapabilitySearch.rank(
            List.of(SKILL, LONG_REST, partyRest), "", 25, CapabilitySearch.Place.LABEL);
        assertEquals(List.of("Skill check", "Long rest — Rests", "Long rest — Party"),
            found.stream().map(CapabilitySearch.Suggestion::name).toList());
    }

    @Test
    @DisplayName("a hub option matches the same way the whole list does")
    void ranksInsideOneHub() {
        List<CapabilitySearch.Suggestion> found = CapabilitySearch.rank(
            CapabilitySearch.inHub(ALL, MenuHub.SHEET), "rest", 25,
            CapabilitySearch.Place.LABEL);
        assertEquals(List.of("post_dnd5e_long_rest"), values(found));
        assertEquals("Long rest", found.get(0).name());
    }

    @Test
    @DisplayName("a hub option can never reach an action outside its hub")
    void neverLeavesTheHub() {
        List<MenuAction> roll = CapabilitySearch.inHub(ALL, MenuHub.ROLL);
        assertNull(CapabilitySearch.best(roll, "skill"), "a sheet action is not in /roll");
        assertNull(CapabilitySearch.best(roll, "post_dnd5e_skill_check"));
        assertNotNull(CapabilitySearch.best(roll, "post_roll"));
    }

    @Test
    @DisplayName("an empty hub option spreads over the groups of that hub")
    void spreadsOverTheGroupsOfOneHub() {
        List<CapabilitySearch.Suggestion> found = CapabilitySearch.rank(
            CapabilitySearch.inHub(ALL, MenuHub.SHEET), "", 2, CapabilitySearch.Place.LABEL);
        // One row of Checks, then one row of Rests, and not the two rows of Checks.
        assertEquals(List.of("post_dnd5e_skill_check", "post_dnd5e_long_rest"), values(found));
    }

    @Test
    @DisplayName("a list that hides a GM action hides it from the option as well")
    void hidesWhatTheListHides() {
        // The caller filters. A player list simply does not carry the GM row, and the
        // match therefore cannot offer it, which is what keeps the two paths the same.
        List<CapabilityView> asPlayer = List.of(SKILL, SAVE, ROLL);
        assertNull(CapabilitySearch.best(asPlayer, "Long rest"));
        assertEquals(List.of(), values(CapabilitySearch.rank(asPlayer, "long rest", 25)));
    }

    @Test
    @DisplayName("text that only a summary holds opens no action, and the list still shows the entry")
    void aSummaryMatchOpensNoAction() {
        // "log" is in the summary of Send a message, and in no label, group or hub.
        assertNull(CapabilitySearch.best(ALL, "log"));
        assertEquals(List.of("post_chat"), values(CapabilitySearch.rank(ALL, "log", 25)));
        // The label ranks still open an action.
        assertEquals("post_chat", CapabilitySearch.best(ALL, "message").id());
        assertEquals("get_scene", CapabilitySearch.best(ALL, "the sc").id());
    }
}
