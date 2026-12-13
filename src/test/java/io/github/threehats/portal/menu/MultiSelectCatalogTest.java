package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves how the catalog draws a multi select: one modal select, or the paged picker. */
class MultiSelectCatalogTest {

    private static final CapabilityRegistry REGISTRY =
        CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private static final MenuContext GM =
        new MenuContext("g1", "u1", "f1", true, "dnd5e", Set.of());

    private static ParamField uuids(List<PickerItem> rows) {
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, FixedFeeds.noLists(),
            FixedFeeds.serving(RelayPickerFeeds.SCENE_TOKENS, rows));
        CapabilityView view = catalog.find("post_add_to_encounter", GM).orElse(null);
        assertNotNull(view, "post_add_to_encounter must be in the overlay for this test to mean anything");
        return catalog.plan(view, GM).field("uuids");
    }

    @Test
    @DisplayName("two rows with the same name get different labels, and each keeps its detail")
    void separatesTwoRowsOfTheSameName() {
        ParamField field = uuids(List.of(
            PickerItem.of("Scene.s1.Token.aaaaaa11", "Goblin", "Hidden token"),
            PickerItem.of("Scene.s1.Token.bbbbbb22", "Goblin", "By the door"),
            PickerItem.of("Scene.s1.Token.cccccc33", "Orc", null)));

        assertEquals(FieldKind.MULTI, field.kind());
        List<Modals.Choice> choices = field.choices();
        assertEquals("Goblin (aaaaaa)", choices.get(0).label());
        assertEquals("Goblin (bbbbbb)", choices.get(1).label());
        assertEquals("Orc", choices.get(2).label());
        assertEquals("Hidden token", choices.get(0).description());
        assertEquals("By the door", choices.get(1).description());
        assertEquals("Goblin (aaaaaa), Goblin (bbbbbb)",
            field.labelOf("[\"Scene.s1.Token.aaaaaa11\",\"Scene.s1.Token.bbbbbb22\"]"));
    }

    @Test
    @DisplayName("a feed above the option limit goes to the paged picker")
    void sendsALongFeedToThePicker() {
        List<PickerItem> rows = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            rows.add(PickerItem.of("Scene.s1.Token.t" + i, "Token " + i));
        }

        ParamField field = uuids(rows);

        assertEquals(FieldKind.PICK_MANY, field.kind());
        assertEquals(RelayPickerFeeds.SCENE_TOKENS, field.source());
        assertTrue(field.required());
        assertFalse(field.inModal());
    }

    @Test
    @DisplayName("an empty feed goes to the picker, which says so, and never to a text input")
    void sendsAnEmptyFeedToThePicker() {
        ParamField field = uuids(List.of());

        assertEquals(FieldKind.PICK_MANY, field.kind());
        assertEquals(RelayPickerFeeds.SCENE_TOKENS, field.source());
    }

    @Test
    @DisplayName("an empty choice list keeps its text input, because the option is a word")
    void keepsTheTextInputOfAnEmptyChoiceList() {
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, FixedFeeds.noLists(), FixedFeeds.empty());
        CapabilityView view = catalog.find("post_rolls_request", GM).orElseThrow();

        assertEquals(FieldKind.TEXT, catalog.plan(view, GM).field("visibility").kind());
    }
}
