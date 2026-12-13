package io.github.threehats.portal.capability;

import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.menu.MenuHub;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the registry joins the overlay onto the generated rows and hides what a reader may not run. */
class CapabilityRegistryTest {

    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private static final ReaderFilter GM_5E =
            ReaderFilter.gm(GrantedScopes.unknown(), "dnd5e");

    private static List<String> ids(List<CapabilityEntry> entries) {
        return entries.stream().map(CapabilityEntry::id).toList();
    }

    // ------------------------------------------------------------------ load

    @Test
    @DisplayName("the classpath overlay loads into typed entries")
    void loadsTheWholeOverlay() {
        // The split between the two files moves whenever a decision moves an id from one to
        // the other, and that is a normal edit. What must hold is that the two files cover
        // every relay operation between them and that neither one is empty.
        assertEquals(GeneratedCapabilities.OPERATION_COUNT,
                REGISTRY.all().size() + REGISTRY.exclusions().size(),
                "every relay operation is in the overlay or on the exclusion list");
        assertFalse(REGISTRY.all().isEmpty(), "the overlay must surface actions");
        assertFalse(REGISTRY.exclusions().isEmpty(), "the exclusion list must keep its reasons");
        assertEquals(GeneratedCapabilities.OPERATION_COUNT, REGISTRY.coverage(),
                "every relay operation is surfaced or excluded");
        assertEquals(List.of(), REGISTRY.problems(), "the overlay must load without a problem");
    }

    @Test
    @DisplayName("a lookup finds an entry and reports its overlay facts")
    void lookupReportsOverlayFacts() {
        CapabilityEntry entry = REGISTRY.find("post_dnd5e_skill_check");
        assertNotNull(entry);
        assertEquals(MenuHub.SHEET, entry.hub());
        assertEquals("Checks", entry.group());
        assertEquals("Skill check", entry.label());
        assertEquals(AccessLevel.PLAYER, entry.access());
        assertEquals(RenderKind.ROLL, entry.render());
        assertEquals("dnd5e:write", entry.scope());
        assertFalse(entry.binary());
        assertFalse(entry.requiresConfirm());
        assertEquals("POST /dnd5e/skill-check", entry.signature());

        assertTrue(REGISTRY.find("get_sheet").binary());
        assertTrue(REGISTRY.find("delete_chat").requiresConfirm());
        assertEquals(AccessLevel.DESTRUCTIVE, REGISTRY.find("delete_scene").access());

        CapabilityEntry macro = REGISTRY.find("post_macro_uuid_execute");
        assertNotNull(macro);
        assertEquals(MenuHub.WORLD, macro.hub());
        assertEquals(AccessLevel.GM, macro.access());
        assertEquals("POST /macro/{uuid}/execute", macro.signature());
    }

    @Test
    @DisplayName("no playlist action is a player action")
    void noPlaylistActionIsAPlayerAction() {
        // The module gives each playlist and each track name to each user, with no
        // permission filter. In Foundry a player sees none of them by default.
        List<CapabilityEntry> playlist = REGISTRY.all().stream()
                .filter(e -> "playlist:control".equals(e.scope())).toList();
        assertTrue(ids(playlist).contains("get_playlists"), "the playlist list must be in the overlay");
        for (CapabilityEntry entry : playlist) {
            assertTrue(entry.access() != AccessLevel.PLAYER,
                    entry.id() + " is a playlist action that a player can run");
        }
    }

    @Test
    @DisplayName("the world, time and distance reads have their own cards")
    void readsWithTheirOwnCards() {
        assertEquals(RenderKind.WORLD_INFO, REGISTRY.find("get_world_info").render());
        assertEquals(RenderKind.TIME, REGISTRY.find("get_time").render());
        assertEquals(RenderKind.DISTANCE, REGISTRY.find("get_measure_distance").render());
    }

    @Test
    @DisplayName("the concentration read has its own card")
    void concentrationHasItsOwnCard() {
        assertEquals(RenderKind.CONCENTRATION, REGISTRY.find("get_dnd5e_concentration").render());
    }

    @Test
    @DisplayName("the paged reads ask for a page start next to the page size")
    void pagedReadsOfferAnOffset() {
        for (String id : List.of("get_compendium_index", "post_filter")) {
            ParamPlan plan = REGISTRY.find(id).plan();
            assertNotNull(plan.field("limit"), id);
            ParamPlan.FormField offset = plan.field("offset");
            assertNotNull(offset, id);
            assertEquals("How many to skip", offset.label(), id);
            assertFalse(offset.required(), id);
        }
    }

    @Test
    @DisplayName("no overlay entry uses the raw JSON card")
    void noEntryRendersRaw() {
        assertEquals(List.of(), REGISTRY.all().stream()
                .filter(entry -> entry.render() == RenderKind.RAW).map(CapabilityEntry::id).toList());
    }

    @Test
    @DisplayName("an excluded operation is not in the registry, and it says why")
    void exclusionsStayOut() {
        assertNull(REGISTRY.find("post_execute_js"));
        assertTrue(REGISTRY.lookup("post_execute_js").isEmpty());

        String reason = REGISTRY.exclusionReason("post_execute_js");
        assertNotNull(reason);
        assertTrue(reason.contains("JavaScript"));

        assertNotNull(GeneratedCapabilities.byId("post_execute_js"),
                "the generated row must stay readable even when no hub surfaces it");
    }

    @Test
    @DisplayName("an unknown id is not an entry")
    void unknownIdIsNull() {
        assertNull(REGISTRY.find("no_such_operation"));
        assertNull(REGISTRY.find(null));
    }

    // ---------------------------------------------------------------- filters

    @Test
    @DisplayName("a player does not see a GM action or a destructive one")
    void accessLevelHidesGmActions() {
        List<String> playerSees = ids(REGISTRY.list(ReaderFilter.player(GrantedScopes.unknown(), "dnd5e")));
        assertFalse(playerSees.contains("post_switch_scene"));
        assertFalse(playerSees.contains("delete_scene"));
        assertTrue(playerSees.contains("post_roll"));

        List<String> gmSees = ids(REGISTRY.list(GM_5E));
        assertTrue(gmSees.contains("post_switch_scene"));
        assertTrue(gmSees.contains("delete_scene"), "a GM sees a destructive entry and confirms it");
        assertTrue(gmSees.contains("post_roll"), "a GM sees a player entry too");
    }

    @Test
    @DisplayName("a world running another system hides the dnd5e entries")
    void systemIdHidesFiveEEntries() {
        List<String> onPf2e = ids(REGISTRY.list(ReaderFilter.gm(GrantedScopes.unknown(), "pf2e")));
        assertFalse(onPf2e.contains("post_dnd5e_skill_check"));
        assertFalse(onPf2e.contains("post_dnd5e_ability_save"));
        assertTrue(onPf2e.contains("post_roll"), "a generic entry works on any system");

        assertTrue(ids(REGISTRY.list(GM_5E)).contains("post_dnd5e_skill_check"));
        assertTrue(ids(REGISTRY.list(ReaderFilter.gm(GrantedScopes.unknown(), null)))
                        .contains("post_dnd5e_skill_check"),
                "an unknown world system must hide nothing");
    }

    @Test
    @DisplayName("a key without the scope hides the action that needs it")
    void scopeHidesUngrantedActions() {
        ReaderFilter rollOnly = ReaderFilter.gm(GrantedScopes.of("roll:execute"), "dnd5e");
        List<String> visible = ids(REGISTRY.list(rollOnly));
        assertEquals(List.of("post_rolls_request", "post_roll", "post_tables_tableId_roll"), visible);

        assertTrue(ids(REGISTRY.list(ReaderFilter.gm(GrantedScopes.none(), "dnd5e"))).isEmpty(),
                "a key that holds nothing must show nothing");
        assertFalse(ids(REGISTRY.list(ReaderFilter.gm(GrantedScopes.unknown(), "dnd5e"))).isEmpty(),
                "an unknown scope list must hide nothing");
    }

    @Test
    @DisplayName("an entry that the reader may not see cannot be reached by id")
    void lookupWithAViewRefusesAnEntryTheReaderMayNotSee() {
        ReaderFilter player = ReaderFilter.player(GrantedScopes.unknown(), "dnd5e");
        assertTrue(REGISTRY.lookup("delete_scene").isPresent());
        assertTrue(REGISTRY.lookup("delete_scene", player).isEmpty(),
                "a user who edits a custom id must not reach an entry the menu hid");
        assertTrue(REGISTRY.lookup("post_roll", player).isPresent());
    }

    @Test
    @DisplayName("a hidden entry runs by id, and no list shows it")
    void hiddenEntryStaysOutOfEveryList() {
        CapabilityEntry clear = REGISTRY.find("delete_chat");
        assertNotNull(clear);
        assertTrue(clear.hidden());
        assertTrue(REGISTRY.lookup("delete_chat", GM_5E).isPresent(),
                "the Clear button reaches the entry through the same checks as a menu row");
        assertFalse(ids(REGISTRY.list(GM_5E)).contains("delete_chat"));
        assertFalse(ids(REGISTRY.list(MenuHub.CHAT, GM_5E)).contains("delete_chat"));
        assertFalse(ids(REGISTRY.list(MenuHub.CHAT, clear.group(), GM_5E)).contains("delete_chat"));
    }

    // ---------------------------------------------------------------- menus

    @Test
    @DisplayName("hubs and groups come back in menu order")
    void listsMenusInOrder() {
        assertEquals(List.of(MenuHub.SHEET, MenuHub.ENCOUNTER, MenuHub.PARTY, MenuHub.WORLD, MenuHub.ROLL),
                REGISTRY.hubs(GM_5E), "a hub with no listed entry, such as /settings or /chat, is not in the list");
        assertEquals(List.of("Checks", "Concentration", "Currency", "Effects",
                        "Features", "Items", "Resources", "Sheet", "Spells"),
                REGISTRY.groups(MenuHub.SHEET, GM_5E));
        assertEquals(List.of("get_sheet"), ids(REGISTRY.list(MenuHub.SHEET, "Sheet", GM_5E)),
                "the sheet image is the one entry of its group");
        assertEquals(List.of("delete_scene", "get_scene", "post_switch_scene"),
                ids(REGISTRY.list(MenuHub.WORLD, "Scenes", GM_5E)),
                "inside a group the label decides the order, so \"Delete a scene\" sorts first");
        assertEquals(List.of("Tokens"), REGISTRY.groups(MenuHub.ENCOUNTER, GM_5E),
                "Damage / Heal is on the combatant card, thus no group of one entry stays");
        assertEquals(List.of("post_add_to_encounter", "post_kill", "post_spawn_token"),
                ids(REGISTRY.list(MenuHub.ENCOUNTER, "Tokens", GM_5E)));
        assertEquals(List.of(), REGISTRY.groups(MenuHub.SETTINGS, GM_5E));
    }

    @Test
    @DisplayName("a group name matches whatever case the caller uses")
    void groupLookupIgnoresCase() {
        assertEquals(ids(REGISTRY.list(MenuHub.SHEET, "Sheet", GM_5E)),
                ids(REGISTRY.list(MenuHub.SHEET, "sheet", GM_5E)));
    }

    // --------------------------------------------------------------- problems

    @Test
    @DisplayName("an overlay entry for an operation that no longer exists is reported, not surfaced")
    void reportsAnOverlayEntryWithNoOperation() {
        CapabilityOverlay ghost = new CapabilityOverlay("get_removed_endpoint", MenuHub.WORLD, "Ghosts",
                "Gone", AccessLevel.GM, null, RenderKind.RAW, Map.of());
        CapabilityRegistry registry = CapabilityRegistry.of(
                new OverlayDocument(Map.of("get_removed_endpoint", ghost), Map.of()));

        assertTrue(registry.all().isEmpty());
        assertEquals(1, registry.problems().size());
        assertTrue(registry.problems().get(0).contains("get_removed_endpoint"));
    }

    @Test
    @DisplayName("an id in both files stays out, and the clash is reported")
    void exclusionWinsOverAnOverlayEntry() {
        CapabilityOverlay both = new CapabilityOverlay("post_roll", MenuHub.ROLL, "Dice", "Roll dice",
                AccessLevel.PLAYER, null, RenderKind.ROLL, Map.of());
        CapabilityRegistry registry = CapabilityRegistry.of(new OverlayDocument(
                Map.of("post_roll", both), Map.of("post_roll", "Excluded on purpose")));

        assertTrue(registry.all().isEmpty());
        assertTrue(registry.problems().get(0).contains("The exclusion wins"));
    }

    @Test
    @DisplayName("a required parameter with no overlay source is reported")
    void reportsARequiredParameterWithNoSource() {
        CapabilityOverlay thin = new CapabilityOverlay("post_roll", MenuHub.ROLL, "Dice", "Roll dice",
                AccessLevel.PLAYER, null, RenderKind.ROLL, Map.of());
        CapabilityRegistry registry = CapabilityRegistry.of(
                new OverlayDocument(Map.of("post_roll", thin), Map.of()));

        assertEquals(1, registry.all().size(), "the entry stays reachable through a fallback field");
        assertEquals(1, registry.problems().size());
        assertTrue(registry.problems().get(0).contains("formula"));
    }

    @Test
    @DisplayName("an overlay parameter that the operation does not have is reported")
    void reportsAnOverlayParameterWithNoOperationParameter() {
        // A fixed value under a wrong name has no effect, and the call then runs without it.
        OverlayDocument document = OverlayLoader.parse("""
            {
              "post_roll": {
                "hub": "roll", "group": "Dice", "label": "Roll dice", "access": "player", "render": "roll",
                "params": {
                  "formula": { "from": "text", "label": "Formula" },
                  "createChatMesage": { "from": "const", "value": "true" }
                }
              }
            }
            """, null);
        CapabilityRegistry registry = CapabilityRegistry.of(document);

        assertEquals(1, registry.problems().size(), registry.problems().toString());
        assertTrue(registry.problems().get(0).contains("createChatMesage"), registry.problems().get(0));
    }

    // ----------------------------------------------------------------- parsing

    @Test
    @DisplayName("the loader reads the plain shape and the wrapped shape alike")
    void loaderReadsBothShapes() {
        String plain = "{\"post_roll\":{\"hub\":\"roll\",\"group\":\"Dice\",\"label\":\"Roll\"}}";
        String wrapped = "{\"capabilities\":" + plain + "}";

        assertEquals(1, OverlayLoader.parse(plain, null).entries().size());

        OverlayDocument document = OverlayLoader.parse(wrapped, null);
        assertEquals(1, document.entries().size());
        assertEquals(AccessLevel.GM, document.entries().get("post_roll").access(),
                "an entry that declares no access must fall back to the safe level");
        assertEquals(RenderKind.RAW, document.entries().get("post_roll").render());
    }

    @Test
    @DisplayName("a missing file is not an error")
    void missingFilesAreEmpty() {
        OverlayDocument document = OverlayLoader.parse(null, null);
        assertTrue(document.entries().isEmpty());
        assertTrue(document.exclusions().isEmpty());
        assertEquals(0, document.coverage());
    }

    @Test
    @DisplayName("a malformed entry stops the load and names itself")
    void malformedEntryNamesItself() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> OverlayLoader.parse(
                "{\"post_roll\":{\"hub\":\"nowhere\",\"group\":\"Dice\",\"label\":\"Roll\"}}", null));
        assertTrue(e.getMessage().contains("post_roll"));
        assertTrue(e.getMessage().contains("nowhere"));

        assertThrows(IllegalStateException.class, () -> OverlayLoader.parse(
                "{\"post_roll\":{\"group\":\"Dice\",\"label\":\"Roll\"}}", null),
                "an entry with no hub cannot reach a command");
        assertThrows(IllegalStateException.class, () -> OverlayLoader.parse(
                "{\"post_roll\":{\"hub\":\"roll\",\"group\":\"Dice\"}}", null),
                "an entry with no label has nothing to show");
        assertThrows(IllegalStateException.class, () -> OverlayLoader.parse(
                "{\"post_roll\":{\"hub\":\"roll\",\"group\":\"D\",\"label\":\"R\","
                        + "\"params\":{\"formula\":{\"from\":\"choice\"}}}}", null),
                "a choice with no list cannot build a select menu");
    }

    @Test
    @DisplayName("a hidden entry needs a reason, and a reason needs the flag")
    void hiddenNeedsAReason() {
        String base = "{\"delete_chat\":{\"hub\":\"chat\",\"group\":\"Messages\",\"label\":\"Clear\"";
        assertTrue(OverlayLoader.parse(base + ",\"hidden\":true,\"hiddenReason\":\"The Clear button\"}}", null)
                .entries().get("delete_chat").hidden());
        assertFalse(OverlayLoader.parse(base + "}}", null).entries().get("delete_chat").hidden());

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> OverlayLoader.parse(base + ",\"hidden\":true}}", null));
        assertTrue(e.getMessage().contains("hiddenReason"), e.getMessage());
        assertThrows(IllegalStateException.class,
                () -> OverlayLoader.parse(base + ",\"hiddenReason\":\"The Clear button\"}}", null));
    }

    @Test
    @DisplayName("an exclusion without a reason stops the load")
    void exclusionNeedsAReason() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> OverlayLoader.parse(null, "{\"post_execute_js\":\"\"}"));
        assertTrue(e.getMessage().contains("post_execute_js"));
    }

    @Test
    @DisplayName("a wire name becomes text a reader understands")
    void humanizesWireNames() {
        assertEquals("Actor UUID", ParamLabels.humanize("actorUuid"));
        assertEquals("Clamp to max", ParamLabels.humanize("clampToMax"));
        assertEquals("Client ID", ParamLabels.humanize("clientId"));
        assertEquals("Delta", ParamLabels.humanize("delta"));
        assertEquals("Table ID", ParamLabels.humanize("tableId"));
        assertEquals("", ParamLabels.humanize(null));
    }
}
