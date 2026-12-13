package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.OverlayDocument;
import io.github.threehats.portal.capability.ParamOverlay;
import io.github.threehats.portal.capability.ParamSource;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import net.dv8tion.jda.api.modals.Modal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the form collects a JSON object of numbers as one number field for each key. */
class ObjectFieldFormTest {

    private static final String ID = "post_dnd5e_transfer_currency";

    private static final MenuContext GM =
        new MenuContext("g1", "u1", "f1", true, "dnd5e", Set.of());

    private static final List<ParamOverlay.ObjectKey> COINS = List.of(
        new ParamOverlay.ObjectKey("pp", "Platinum", 0.0, null),
        new ParamOverlay.ObjectKey("gp", "Gold", 0.0, null),
        new ParamOverlay.ObjectKey("ep", "Electrum", 0.0, null),
        new ParamOverlay.ObjectKey("sp", "Silver", 0.0, null),
        new ParamOverlay.ObjectKey("cp", "Copper", 0.0, 500.0));

    private static FormPlan plan() {
        CapabilityOverlay overlay = new CapabilityOverlay(ID, MenuHub.SHEET, "Coins", "Send coins",
            AccessLevel.PLAYER, "dnd5e", RenderKind.STATUS, Map.of(
                "sourceActorUuid", new ParamOverlay("sourceActorUuid", ParamSource.ACTIVE_ACTOR,
                    null, null, null, null, false, false),
                "currency", new ParamOverlay("currency", ParamSource.OBJECT, "Currency",
                    null, null, null, false, false, COINS)));
        CapabilityRegistry registry = CapabilityRegistry.of(
            new OverlayDocument(Map.of(ID, overlay), Map.of()));
        RegistryCatalog catalog = RegistryCatalog.of(registry, FixedFeeds.noLists(), FixedFeeds.empty());
        CapabilityView view = catalog.find(ID, GM).orElse(null);
        assertNotNull(view, ID + " must be in the test registry");
        return catalog.plan(view, GM);
    }

    @Test
    @DisplayName("each key becomes a number field of one group, in one modal")
    void eachKeyIsANumberField() {
        FormPlan plan = plan();

        assertEquals(List.of("currency.pp", "currency.gp", "currency.ep", "currency.sp", "currency.cp"),
            plan.modalFields().stream().map(ParamField::name).toList());
        ParamField copper = plan.field("currency.cp");
        assertEquals(FieldKind.NUMBER, copper.kind());
        assertEquals("Copper", copper.label());
        assertEquals("currency", copper.group());
        assertTrue(copper.groupRequired());
        assertFalse(copper.required());
        assertEquals(500.0, copper.max());

        assertEquals(1, FormBuilder.stepCount(plan));
        assertEquals(1, FormBuilder.requiredStepCount(plan),
            "a required object keeps its step, thus the menu does not run before the form");
        Modal modal = FormBuilder.build(plan, 0, "menu:form:~sf0123456789", Map.of());
        assertEquals(5, modal.getComponents().size());
    }

    @Test
    @DisplayName("a required group needs one value, and each value needs a number in its limits")
    void validatesTheGroup() {
        FormPlan plan = plan();

        List<String> empty = FormBuilder.validate(plan, Map.of());
        assertEquals(List.of("Give a value in at least one of these fields: "
            + "Platinum, Gold, Electrum, Silver, Copper."), empty);

        assertTrue(FormBuilder.validate(plan, Map.of("currency.gp", "12")).isEmpty(),
            "a partial object is enough");
        assertTrue(FormBuilder.validate(plan, Map.of("currency.pp", "1", "currency.gp", "2",
            "currency.ep", "3", "currency.sp", "4", "currency.cp", "5")).isEmpty());

        assertEquals(List.of("Gold needs a number. You gave `lots`."),
            FormBuilder.validate(plan, Map.of("currency.gp", "lots")));
        assertEquals(List.of("Silver must be 0 or more."),
            FormBuilder.validate(plan, Map.of("currency.sp", "-2")));
        assertEquals(List.of("Copper must be 500 or less."),
            FormBuilder.validate(plan, Map.of("currency.cp", "501")));
    }

    @Test
    @DisplayName("an optional group may stay empty")
    void optionalGroupMayStayEmpty() {
        FormPlan plan = new FormPlan("t", "Test", List.of(
            ParamField.objectKey("bonus.a", "A", "bonus", false, null, null),
            ParamField.objectKey("bonus.b", "B", "bonus", false, null, null)));

        assertTrue(FormBuilder.validate(plan, Map.of()).isEmpty());
        assertEquals(0, FormBuilder.requiredStepCount(plan));
    }
}
