package io.github.threehats.portal.capability;

import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.menu.MenuHub;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that a plan sorts every input into the bucket the user interface expects. */
class ParamPlanTest {

    private static final CapabilityRegistry REGISTRY = EngineFixtures.registry();

    private static ParamPlan plan(String id) {
        CapabilityEntry entry = REGISTRY.find(id);
        assertNotNull(entry, id + " is missing from the overlay");
        return entry.plan();
    }

    private static List<String> names(List<ParamPlan.FormField> fields) {
        return fields.stream().map(ParamPlan.FormField::name).toList();
    }

    @Test
    @DisplayName("the modal cap matches the Discord limit JDA publishes")
    void modalCapMatchesJda() {
        assertEquals(Modals.MAX_COMPONENTS, ParamPlan.MAX_MODAL_FIELDS,
                "ParamPlan repeats the Discord modal limit to stay free of JDA types. The two drifted apart");
    }

    @Test
    @DisplayName("context, choice and text inputs land in their own buckets")
    void sortsSkillCheckInputs() {
        ParamPlan plan = plan("post_dnd5e_skill_check");

        Map<String, ParamPlan.ContextParam> context = new LinkedHashMap<>();
        plan.context().forEach(c -> context.put(c.name(), c));
        assertEquals(List.of("actorUuid", "createChatMessage"), List.copyOf(context.keySet()));
        assertEquals(ParamSource.ACTIVE_ACTOR, context.get("actorUuid").from());
        assertEquals(ParamSource.CONST, context.get("createChatMessage").from());
        assertEquals("true", context.get("createChatMessage").value());

        assertEquals("skill", plan.fields().get(0).name(), "the required field must come first");
        assertTrue(plan.fields().get(0).required());
        assertEquals(FieldKind.CHOICE, plan.fields().get(0).kind());
        assertEquals("dnd5e.skills", plan.fields().get(0).choices());

        assertEquals(List.of("skill", "advantage", "disadvantage", "bonus"), names(plan.fields()));
        assertEquals(FieldKind.BOOL, plan.field("advantage").kind());
        assertEquals(FieldKind.TEXT, plan.field("bonus").kind());
        assertFalse(plan.field("bonus").required());
        assertTrue(plan.pickers().isEmpty());
        assertFalse(plan.hasGaps());
    }

    @Test
    @DisplayName("every action of the character hub acts on the active actor")
    void sheetActionsUseTheActiveActor() {
        for (CapabilityEntry entry : REGISTRY.all()) {
            if (entry.hub() != MenuHub.SHEET) {
                continue;
            }
            assertTrue(entry.plan().context().stream().anyMatch(c -> c.from() == ParamSource.ACTIVE_ACTOR),
                    entry.id() + " is on the character hub, and it does not act on the active actor");
        }
    }

    @Test
    @DisplayName("Add an item and Remove an item ask only for the item name and the quantity")
    void itemActionsAskOnlyForTheItem() {
        for (String id : List.of("post_add_item", "post_remove")) {
            ParamPlan plan = plan(id);
            assertTrue(plan.pickers().isEmpty(), id + " opens a picker");
            assertEquals(1, plan.steps().size(), id + " is not a one-step modal");
            assertEquals(List.of("itemName", "quantity"), names(plan.fields()), id);
        }
    }

    @Test
    @DisplayName("the transport supplies clientId and userId, so no plan collects them")
    void neverCollectsTransportInputs() {
        for (CapabilityEntry entry : REGISTRY.all()) {
            ParamPlan plan = entry.plan();
            for (String name : ParamPlan.TRANSPORT_PARAMS) {
                assertNull(plan.field(name), entry.id() + " asks the user for " + name);
                assertTrue(plan.context().stream().noneMatch(c -> c.name().equals(name)),
                        entry.id() + " fills " + name + " from the overlay, which the executor owns");
                assertTrue(plan.pickers().stream().noneMatch(p -> p.name().equals(name)),
                        entry.id() + " opens a picker for " + name);
            }
        }
    }

    @Test
    @DisplayName("a path parameter becomes a picker step, not a modal field")
    void pathParameterBecomesAPicker() {
        ParamPlan plan = plan("post_actors_actorId_hp");

        assertEquals(1, plan.pickers().size());
        ParamPlan.PickerStep picker = plan.pickers().get(0);
        assertEquals("actorId", picker.name());
        assertEquals("Actor", picker.label());
        assertEquals("world.actors", picker.source());
        assertTrue(picker.required());

        assertEquals(List.of("delta", "temp"), names(plan.fields()));
        assertEquals(FieldKind.NUMBER, plan.field("delta").kind());
        assertEquals(ParamType.NUMBER, plan.field("delta").type());
        assertTrue(plan.field("delta").required());
        assertEquals("clampToMax", plan.context().get(0).name());
    }


    @Test
    @DisplayName("an unlisted optional parameter is left out of the call")
    void unlistedOptionalIsDropped() {
        ParamPlan plan = plan("post_chat");
        assertNull(plan.field("speaker"), "speaker is optional and unlisted, so no form asks for it");
        assertNull(plan.field("alias"));
        assertTrue(plan.unsupported().isEmpty(),
                "an unlisted optional array must be dropped in silence, not reported as a gap");
    }

    @Test
    @DisplayName("an unlisted required parameter falls back to a typed field")
    void unlistedRequiredFallsBackToAField() {
        Capability capability = new Capability("t_fallback", "POST", "/t", "Test", "",
                List.of(new ParamSpec("count", ParamType.INTEGER, true, In.BODY, "How many")),
                false, null);
        ParamPlan plan = ParamPlan.of(capability, overlay(Map.of()));

        assertEquals(1, plan.fields().size());
        assertEquals("count", plan.fields().get(0).name());
        assertEquals("Count", plan.fields().get(0).label());
        assertEquals(FieldKind.NUMBER, plan.fields().get(0).kind());
        assertTrue(plan.fields().get(0).required());
    }

    @Test
    @DisplayName("more than five fields split into a second step")
    void overflowBecomesASecondStep() {
        List<ParamSpec> params = new ArrayList<>();
        Map<String, ParamOverlay> entries = new LinkedHashMap<>();
        for (int i = 1; i <= 7; i++) {
            params.add(new ParamSpec("f" + i, ParamType.STRING, false, In.BODY, ""));
            entries.put("f" + i, ParamOverlay.text("f" + i));
        }
        Capability capability = new Capability("t_overflow", "POST", "/t", "Test", "", params, false, null);
        ParamPlan plan = ParamPlan.of(capability, overlay(entries));

        assertEquals(7, plan.fields().size());
        assertEquals(2, plan.steps().size());
        assertEquals(5, plan.steps().get(0).size());
        assertEquals(2, plan.steps().get(1).size());
    }

    @Test
    @DisplayName("a required parameter sorts ahead of an optional one")
    void requiredFieldsComeFirst() {
        Capability capability = new Capability("t_order", "POST", "/t", "Test", "",
                List.of(new ParamSpec("note", ParamType.STRING, false, In.BODY, ""),
                        new ParamSpec("name", ParamType.STRING, true, In.BODY, "")),
                false, null);
        ParamPlan plan = ParamPlan.of(capability, overlay(new LinkedHashMap<>(Map.of(
                "note", ParamOverlay.text("note"),
                "name", ParamOverlay.text("name")))));

        assertEquals(List.of("name", "note"), names(plan.fields()));
    }

    @Test
    @DisplayName("a JSON array or object is named as a gap, not dropped")
    void jsonInputIsNamedAsAGap() {
        Capability capability = new Capability("t_json", "POST", "/t", "Test", "",
                List.of(new ParamSpec("operations", ParamType.ARRAY, true, In.BODY, "")),
                false, null);
        ParamPlan plan = ParamPlan.of(capability, overlay(Map.of()));

        assertTrue(plan.hasGaps());
        assertEquals("operations", plan.unsupported().get(0).name());
        assertTrue(plan.unsupported().get(0).reason().contains("JSON array"));
        assertTrue(plan.fields().isEmpty());
    }

    @Test
    @DisplayName("a multi select outside the body is named as a gap")
    void multiSelectOutsideTheBodyIsAGap() {
        Capability capability = new Capability("t_multi", "GET", "/t", "Test", "",
                List.of(new ParamSpec("uuids", ParamType.ARRAY, true, In.QUERY, "")),
                false, null);
        ParamPlan plan = ParamPlan.of(capability, overlay(Map.of("uuids",
                new ParamOverlay("uuids", ParamSource.MULTI, null, null, "scene.tokens", null, false, false))));

        assertTrue(plan.hasGaps());
        assertEquals("uuids", plan.unsupported().get(0).name());
        assertTrue(plan.unsupported().get(0).reason().contains("body"));
        assertTrue(plan.fields().isEmpty());
    }

    @Test
    @DisplayName("a header input is named as a gap")
    void headerInputIsNamedAsAGap() {
        Capability capability = new Capability("t_header", "POST", "/t", "Test", "",
                List.of(new ParamSpec("x-foundry-url", ParamType.STRING, true, In.HEADER, "")),
                false, null);
        ParamPlan plan = ParamPlan.of(capability, overlay(Map.of()));

        assertTrue(plan.hasGaps());
        assertEquals("x-foundry-url", plan.unsupported().get(0).name());
    }

    @Test
    @DisplayName("every plan of the seed overlay is reachable")
    void seedPlansAreComplete() {
        for (CapabilityEntry entry : REGISTRY.all()) {
            assertFalse(entry.plan().hasGaps(), entry.id() + " cannot collect " + entry.plan().unsupported());
            assertTrue(entry.plan().steps().size() <= 2,
                    entry.id() + " needs more than two modals, which the engine does not build");
            assertSame(GeneratedCapabilities.byId(entry.id()), entry.capability());
        }
    }

    private static final List<ParamOverlay.ObjectKey> COINS = List.of(
            new ParamOverlay.ObjectKey("pp", "Platinum", 0.0, null),
            new ParamOverlay.ObjectKey("gp", "Gold", 0.0, 1000.0),
            new ParamOverlay.ObjectKey("cp", null, null, null));

    private static ParamOverlay coins() {
        return new ParamOverlay("currency", ParamSource.OBJECT, "Currency", null, null, null, false, false, COINS);
    }

    @Test
    @DisplayName("an object source gives one number field for each key")
    void objectSourceGivesOneFieldPerKey() {
        Capability capability = new Capability("t_object", "POST", "/t", "Test", "",
                List.of(new ParamSpec("note", ParamType.STRING, false, In.BODY, ""),
                        new ParamSpec("currency", ParamType.OBJECT, true, In.BODY, "Coins")),
                false, null);
        ParamPlan plan = ParamPlan.of(capability, overlay(Map.of(
                "note", ParamOverlay.text("note"), "currency", coins())));

        assertFalse(plan.hasGaps());
        assertEquals(List.of("currency.pp", "currency.gp", "currency.cp", "note"), names(plan.fields()),
                "the keys of a required object come before the optional fields, in overlay order");
        ParamPlan.FormField gold = plan.field("currency.gp");
        assertEquals(FieldKind.NUMBER, gold.kind());
        assertEquals("Gold", gold.label());
        assertFalse(gold.required(), "each key may stay empty");
        assertEquals("currency", gold.object());
        assertTrue(gold.objectRequired());
        assertEquals(0.0, gold.min());
        assertEquals(1000.0, gold.max());
        assertEquals("Cp", plan.field("currency.cp").label());
        assertNull(plan.field("currency"));
    }

    @Test
    @DisplayName("an object source on a parameter that is not a JSON object in the body is a gap")
    void objectSourceOnTheWrongParameterIsAGap() {
        Capability capability = new Capability("t_object", "GET", "/t", "Test", "",
                List.of(new ParamSpec("currency", ParamType.STRING, true, In.QUERY, "")),
                false, null);
        ParamPlan plan = ParamPlan.of(capability, overlay(Map.of("currency", coins())));

        assertTrue(plan.hasGaps());
        assertEquals("currency", plan.unsupported().get(0).name());
        assertTrue(plan.fields().isEmpty());
    }

    @Test
    @DisplayName("the loader reads the keys of an object source and refuses a bad list")
    void loaderReadsObjectKeys() {
        OverlayDocument document = OverlayLoader.parse("""
                {"t_object": {"hub": "sheet", "group": "Coins", "label": "Send coins", "params": {
                  "currency": {"from": "object", "keys": [
                    {"key": "pp", "label": "Platinum", "min": 0},
                    {"key": "gp", "max": 50}
                  ]}}}}
                """, null);
        ParamOverlay currency = document.entries().get("t_object").param("currency");
        assertEquals(ParamSource.OBJECT, currency.from());
        assertEquals(List.of(new ParamOverlay.ObjectKey("pp", "Platinum", 0.0, null),
                new ParamOverlay.ObjectKey("gp", null, null, 50.0)), currency.keys());

        for (String params : List.of(
                "{\"currency\": {\"from\": \"object\"}}",
                "{\"currency\": {\"from\": \"object\", \"keys\": [{\"key\": \"a.b\"}]}}",
                "{\"currency\": {\"from\": \"object\", \"keys\": [{\"key\": \"pp\"}, {\"key\": \"pp\"}]}}",
                "{\"currency\": {\"from\": \"object\", \"keys\": [{\"key\": \"pp\", \"min\": \"0\"}]}}",
                "{\"currency\": {\"from\": \"number\", \"keys\": [{\"key\": \"pp\"}]}}")) {
            String json = "{\"t\": {\"hub\": \"sheet\", \"group\": \"G\", \"label\": \"L\", \"params\": "
                    + params + "}}";
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                    () -> OverlayLoader.parse(json, null), params);
        }
    }

    private static CapabilityOverlay overlay(Map<String, ParamOverlay> params) {
        return new CapabilityOverlay("t", MenuHub.WORLD, "Test", "Test action",
                AccessLevel.GM, null, RenderKind.RAW, params);
    }
}
