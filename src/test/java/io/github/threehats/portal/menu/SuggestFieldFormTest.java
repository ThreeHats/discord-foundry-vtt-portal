package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.OverlayDocument;
import io.github.threehats.portal.capability.ParamOverlay;
import io.github.threehats.portal.capability.ParamPlan;
import io.github.threehats.portal.capability.ParamSource;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import net.dv8tion.jda.api.modals.Modal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the form shows suggested values with an "Other" path to a text input. */
class SuggestFieldFormTest {

    private static final String ID = "post_roll";

    private static final List<Modals.Choice> DND5E = List.of(
        Modals.Choice.of("1d20 + @abilities.str.mod", "Strength check"),
        Modals.Choice.of("1d20 + @abilities.dex.mod", "Dexterity check"));

    private static MenuContext gm(String system) {
        return new MenuContext("g1", "u1", "f1", true, system, Set.of());
    }

    private static FormPlan plan(MenuContext ctx, List<Modals.Choice> list) {
        CapabilityOverlay overlay = new CapabilityOverlay(ID, MenuHub.ROLL, "Dice", "Roll dice",
            AccessLevel.PLAYER, null, RenderKind.ROLL, Map.of(
                "formula", new ParamOverlay("formula", ParamSource.SUGGEST, "Formula",
                    "{system}.rollFormulas", null, null, false, false)));
        CapabilityRegistry registry = CapabilityRegistry.of(
            new OverlayDocument(Map.of(ID, overlay), Map.of()));
        RegistryCatalog catalog = RegistryCatalog.of(registry,
            FixedFeeds.lists("dnd5e.rollFormulas", list), FixedFeeds.empty());
        CapabilityView view = catalog.find(ID, ctx).orElse(null);
        assertNotNull(view, ID + " must be in the test registry");
        return catalog.plan(view, ctx);
    }

    @Test
    @DisplayName("the list of the world system fills the select, and Other comes last")
    void listOfTheSystemFillsTheSelect() {
        FormPlan plan = plan(gm("dnd5e"), DND5E);

        assertEquals(List.of("formula", "formula.other"),
            plan.modalFields().stream().map(ParamField::name).toList());
        ParamField select = plan.field("formula");
        assertEquals(FieldKind.SUGGEST, select.kind());
        assertEquals(List.of("1d20 + @abilities.str.mod", "1d20 + @abilities.dex.mod", ParamPlan.OTHER_CHOICE),
            select.choices().stream().map(Modals.Choice::value).toList());
        assertEquals("formula", select.group());
        assertEquals("Other formula", plan.field("formula.other").label());
        assertEquals(1, FormBuilder.requiredStepCount(plan));

        Modal modal = FormBuilder.build(plan, 0, "menu:form:~sf0123456789", Map.of());
        assertEquals(2, modal.getComponents().size());
    }

    @Test
    @DisplayName("a long list keeps room for Other")
    void longListKeepsRoomForOther() {
        List<Modals.Choice> many = new ArrayList<>();
        for (int i = 0; i < FormBuilder.MAX_CHOICES; i++) {
            many.add(Modals.Choice.of("1d" + (i + 2), "d" + (i + 2)));
        }
        ParamField select = plan(gm("dnd5e"), many).field("formula");

        assertEquals(FormBuilder.MAX_CHOICES, select.choices().size());
        assertEquals(ParamPlan.OTHER_CHOICE, select.choices().get(FormBuilder.MAX_CHOICES - 1).value());
    }

    @Test
    @DisplayName("with no list for the world system, the form shows the text input alone")
    void noListGivesTheTextInputAlone() {
        for (MenuContext ctx : List.of(gm("pf2e"), gm(null))) {
            FormPlan plan = plan(ctx, DND5E);

            assertNull(plan.field("formula"));
            ParamField text = plan.field("formula.other");
            assertEquals(FieldKind.TEXT, text.kind());
            assertEquals("Formula", text.label());
            assertTrue(text.groupRequired());
            assertFalse(FormBuilder.validate(plan, Map.of()).isEmpty());
            assertTrue(FormBuilder.validate(plan, Map.of("formula.other", "2d6")).isEmpty());
        }
    }

    @Test
    @DisplayName("a suggestion or any typed text passes, and Other with no text does not")
    void validatesTheGroup() {
        FormPlan plan = plan(gm("dnd5e"), DND5E);
        String needOne = "Give a value in at least one of these fields: Formula, Other formula.";

        assertEquals(List.of(needOne), FormBuilder.validate(plan, Map.of()));
        assertEquals(List.of(needOne), FormBuilder.validate(plan, Map.of("formula", ParamPlan.OTHER_CHOICE)));
        assertTrue(FormBuilder.validate(plan, Map.of("formula", "1d20 + @abilities.dex.mod")).isEmpty());
        assertTrue(FormBuilder.validate(plan, Map.of("formula", ParamPlan.OTHER_CHOICE,
            "formula.other", "4d6kh3")).isEmpty());
        assertTrue(FormBuilder.validate(plan, Map.of("formula.other", "not a list value")).isEmpty(),
            "the select may stay empty when the user types a value");
        assertEquals(List.of("Formula does not accept `9d9`."),
            FormBuilder.validate(plan, Map.of("formula", "9d9")),
            "the select itself holds only its own options");
    }
}
