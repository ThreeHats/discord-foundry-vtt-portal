package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.menu.feed.TextPickers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that a typed id becomes a list.
 *
 * <p>Two layers can do that. The overlay names a picker with {@code "from": "pick"}, and it
 * names one for every parameter below. {@link TextPickers} is the default under the overlay:
 * it upgrades a text field by the parameter name, so a capability the overlay has not
 * reached still gets the list. An overlay entry wins, because the table only ever sees a
 * field that arrived as text.
 *
 * <p>The assertions read the end state and not the layer that made it, thus a parameter can
 * move from the table to the overlay and the guard still holds. {@code PickerWiringTest}
 * checks the overlay side on its own.
 */
class TextPickerConversionTest {

    private static final CapabilityRegistry REGISTRY =
        CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private static final MenuContext GM =
        new MenuContext("g1", "u1", "f1", true, "dnd5e", Set.of());

    /** A catalog with no live relay. The lists stay empty, and the plan is what matters. */
    private static final RegistryCatalog CATALOG = RegistryCatalog.of(REGISTRY,
        FixedFeeds.noLists(), FixedFeeds.empty());

    private static ParamField field(String capabilityId, String parameter) {
        CapabilityView view = CATALOG.find(capabilityId, GM).orElse(null);
        assertNotNull(view, capabilityId + " must be in the overlay for this test to mean anything");
        return CATALOG.plan(view, GM).field(parameter);
    }

    @Test
    @DisplayName("a document uuid becomes a picker over every document of the world")
    void turnsADocumentUuidIntoAPicker() {
        for (String id : List.of("post_kill")) {
            ParamField found = field(id, "uuid");
            assertNotNull(found, id + " must still collect uuid");
            assertEquals(FieldKind.PICK, found.kind(), id + " asks for a uuid as free text");
            assertEquals(RelayPickerFeeds.DOCUMENTS, found.source());
        }
    }

    @Test
    @DisplayName("a token name becomes a picker over the tokens of the scene")
    void turnsATokenNameIntoAPicker() {
        assertEquals(RelayPickerFeeds.SCENE_TOKEN_NAMES, field("get_measure_distance", "originName").source());
        assertEquals(RelayPickerFeeds.SCENE_TOKEN_NAMES, field("get_measure_distance", "targetName").source());
    }

    @Test
    @DisplayName("a name that is not a token stays a text field")
    void keepsAFreeTextNameAsText() {
        // "name" is a new name on these, and no list can hold a name that does not exist.
        assertEquals(FieldKind.TEXT, field("post_create_folder", "name").kind());
        assertEquals(FieldKind.TEXT, field("post_tables", "name").kind());
    }

    @Test
    @DisplayName("a sheet name becomes a picker over the sheet of the invoking user")
    void turnsASheetNameIntoAPicker() {
        assertEquals(RelayPickerFeeds.ACTOR_SPELL_NAMES,
            field("post_dnd5e_prepare_spell", "spellName").source());
    }

    @Test
    @DisplayName("an audio path becomes a picker, and an image path does not")
    void separatesTheTwoMeaningsOfSrc() {
        assertEquals(RelayPickerFeeds.SOUNDS, field("post_play_sound", "src").source());
        assertEquals(RelayPickerFeeds.SOUNDS, field("post_stop_sound", "src").source());
        assertEquals(FieldKind.TEXT, field("post_players_show_image", "src").kind(),
            "an image path is not a playlist track");
    }

    @Test
    @DisplayName("a picker step runs before the modal, whatever upgraded it")
    void putsAnUpgradedFieldWithThePickers() {
        CapabilityView view = CATALOG.find("post_kill", GM).orElseThrow();
        FormPlan plan = CATALOG.plan(view, GM);
        assertTrue(plan.pickFields().stream().anyMatch(f -> f.name().equals("uuid")));
        assertTrue(plan.modalFields().stream().noneMatch(f -> f.name().equals("uuid")));
        assertEquals("uuid", plan.fields().get(0).name(), "the list comes before the form");
    }

    @Test
    @DisplayName("every feed the table names is a feed the bot serves")
    void namesOnlyRealFeeds() {
        List<String> known = RelayPickerFeeds.names();
        for (Map.Entry<String, String> rule : TextPickers.byNameRules().entrySet()) {
            assertTrue(known.contains(rule.getValue()),
                rule.getKey() + " names the feed " + rule.getValue() + ", which does not exist");
        }
        for (Map.Entry<String, String> rule : TextPickers.byCapabilityRules().entrySet()) {
            assertTrue(known.contains(rule.getValue()),
                rule.getKey() + " names the feed " + rule.getValue() + ", which does not exist");
        }
    }

    @Test
    @DisplayName("a choice list that arrives empty falls back to a text input")
    void fallsBackWhenALiveChoiceListIsEmpty() {
        // The catalog above resolves every choice list to nothing, as a failed relay call
        // does. A select with no option cannot open, so the field must not stay a choice.
        assertEquals(FieldKind.TEXT, field("post_create_folder", "folderType").kind());
    }

    @Test
    @DisplayName("a capability rule beats the name rule")
    void prefersTheExactRule() {
        assertEquals(RelayPickerFeeds.SOUNDS, TextPickers.sourceFor("post_play_sound", "src"));
        assertNull(TextPickers.sourceFor("post_players_show_image", "src"));
        assertNull(TextPickers.sourceFor("post_create_folder", "name"));
        assertNull(TextPickers.sourceFor("post_roll", "formula"));
        assertNull(TextPickers.sourceFor(null, null));
    }
}
