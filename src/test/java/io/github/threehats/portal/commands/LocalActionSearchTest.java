package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.menu.CapabilityView;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.MenuAction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that a search reaches the controls of a hub, and not the relay endpoints alone.
 *
 * <p>The failure this guards against: {@code /settings action:} offered no Status, no Set
 * channels and no Connect to relay, because those nine settings lived only as select options
 * of the panel and the search read the capability registry. The registry holds relay
 * endpoints, and a bot setting is not one.
 *
 * <p>The lists here are the real declarations of the hubs. A control that a hub adds to its
 * panel without a declaration therefore fails this test.
 *
 * <p>The test endpoint of the bot models a command, a button, a select and a modal. It does
 * not model an autocomplete request, so the suggestion building is proved here.
 */
class LocalActionSearchTest {

    /** A server admin who also has a code link to a Foundry GM user. */
    private static final MenuContext GM = new MenuContext("guild", "user", "f1", true, null, Set.of(), true);
    private static final MenuContext PLAYER = new MenuContext("guild", "user", "f1", false, null, Set.of());
    /** A Foundry GM with no Manage Server permission. */
    private static final MenuContext FOUNDRY_GM = new MenuContext("guild", "user", "f1", true, null, Set.of());
    /** A server admin with no link. */
    private static final MenuContext ADMIN = new MenuContext("guild", "user", null, false, null, Set.of(), true);

    /** One relay capability of the settings hub, as the registry gives it. */
    private static final CapabilityView GET_USERS = new CapabilityView(
        "get_users", "List the Foundry users", MenuHub.SETTINGS, "Users", AccessLevel.GM, null,
        RenderKind.RAW, null, "Names every user of the world.");

    /** Every control that a hub declares. This is what {@code HubNavigation} collects. */
    private static List<LocalAction> declared() {
        List<LocalAction> out = new ArrayList<>();
        out.addAll(SettingsHub.ACTIONS);
        out.addAll(ChatHub.ACTIONS);
        out.addAll(EncounterCommands.ACTIONS);
        out.addAll(SheetHub.ACTIONS);
        out.addAll(PartyHub.ACTIONS);
        return out;
    }

    /**
     * The registry list, as the catalog gives it.
     *
     * <p>The catalog filters its own rows before the merge, thus the merge filters the local
     * actions alone. This method models that filter.
     */
    private static List<CapabilityView> capabilities(MenuContext ctx) {
        return GET_USERS.visibleTo(ctx) ? List.of(GET_USERS) : List.of();
    }

    /** What one hub command offers for the text that the reader typed. */
    private static List<String> suggest(MenuHub hub, MenuContext ctx, String typed) {
        List<MenuAction> all = CapabilitySearch.merge(capabilities(ctx), declared(), ctx);
        List<CapabilitySearch.Suggestion> found = CapabilitySearch.rank(
            CapabilitySearch.inHub(all, hub), typed, CapabilitySearch.MAX_CHOICES,
            CapabilitySearch.Place.LABEL);
        List<String> out = new ArrayList<>(found.size());
        found.forEach(s -> out.add(s.value()));
        return out;
    }

    /** What {@code /do} offers for the text that the reader typed. */
    private static List<String> everywhere(MenuContext ctx, String typed) {
        List<MenuAction> all = CapabilitySearch.merge(capabilities(ctx), declared(), ctx);
        List<String> out = new ArrayList<>();
        CapabilitySearch.rank(all, typed, CapabilitySearch.MAX_CHOICES).forEach(s -> out.add(s.value()));
        return out;
    }

    // ------------------------------------------------------ the failure found

    @Test
    @DisplayName("a GM who types chan finds Set channels in /settings")
    void findsSetChannels() {
        assertTrue(suggest(MenuHub.SETTINGS, GM, "chan").contains("settings:channels"));
    }

    @Test
    @DisplayName("a player finds no settings control at all")
    void hidesSetChannelsFromAPlayer() {
        assertEquals(List.of(), suggest(MenuHub.SETTINGS, PLAYER, "chan"));
        assertEquals(List.of(), suggest(MenuHub.SETTINGS, PLAYER, ""));
        assertNull(CapabilitySearch.best(
            CapabilitySearch.merge(capabilities(PLAYER), declared(), PLAYER), "settings:channels"),
            "an exact id is no way past the filter either");
    }

    @Test
    @DisplayName("every settings control of the panel is in the list")
    void findsEverySetting() {
        List<String> offered = suggest(MenuHub.SETTINGS, GM, "");
        for (LocalAction action : SettingsHub.ACTIONS) {
            assertTrue(offered.contains(action.id()), action.label() + " is missing");
        }
        assertEquals(7, SettingsHub.ACTIONS.size());
    }

    @Test
    @DisplayName("the label of a control finds it")
    void findsAControlByItsLabel() {
        assertEquals("settings:streaming", suggest(MenuHub.SETTINGS, GM, "stream").get(0));
        assertTrue(suggest(MenuHub.SETTINGS, GM, "whisper").contains("settings:whispersync"));
        assertTrue(suggest(MenuHub.SETTINGS, GM, "relay").contains("settings:connect"));
        assertTrue(suggest(MenuHub.SETTINGS, GM, "hp alert").contains("settings:hpalert"));
        assertTrue(suggest(MenuHub.SETTINGS, GM, "world").contains("settings:world"));
        assertTrue(suggest(MenuHub.SETTINGS, GM, "player").contains("settings:players"));
    }

    // ------------------------------------------------------------- other hubs

    @Test
    @DisplayName("/chat offers the panel buttons, and a player reads only their own")
    void chatControls() {
        List<String> gm = suggest(MenuHub.CHAT, GM, "");
        assertTrue(gm.containsAll(List.of("chat:send", "chat:whisper", "chat:history",
            "chat:announce", "chat:clear")));
        List<String> player = suggest(MenuHub.CHAT, PLAYER, "");
        assertTrue(player.containsAll(List.of("chat:send", "chat:whisper", "chat:history")));
        assertFalse(player.contains("chat:announce"));
        assertFalse(player.contains("chat:clear"));
    }

    @Test
    @DisplayName("/encounter offers the encounter controls to a GM, and Refresh and the targets to anyone")
    void encounterControls() {
        List<String> gm = suggest(MenuHub.ENCOUNTER, GM, "");
        assertTrue(gm.containsAll(List.of("encounter:next", "encounter:back", "encounter:combatant",
            "encounter:start", "encounter:startroll", "encounter:refresh", "encounter:end")));
        assertEquals(List.of("encounter:refresh", "encounter:targets"), suggest(MenuHub.ENCOUNTER, PLAYER, ""));
        assertTrue(suggest(MenuHub.ENCOUNTER, GM, "turn").contains("encounter:next"));
    }

    @Test
    @DisplayName("/sheet offers its buttons and every row of its section select")
    void sheetControls() {
        List<String> player = suggest(MenuHub.SHEET, PLAYER, "");
        for (LocalAction action : SheetHub.ACTIONS) {
            assertEquals(AccessLevel.PLAYER, action.access(), action.label() + " is not for a player");
        }
        assertTrue(suggest(MenuHub.SHEET, PLAYER, "rest").containsAll(
            List.of("sheet:rest:short", "sheet:rest:long")));
        assertTrue(suggest(MenuHub.SHEET, PLAYER, "initiative").contains("sheet:initiative"));
        assertTrue(suggest(MenuHub.SHEET, PLAYER, "temp").contains("sheet:hptemp"));
        assertTrue(suggest(MenuHub.SHEET, PLAYER, "spellbook").contains("sheet:section:spells"));
        assertFalse(player.isEmpty());
    }

    @Test
    @DisplayName("/party offers Refresh")
    void partyControls() {
        assertTrue(suggest(MenuHub.PARTY, PLAYER, "refresh").contains("party:refresh"));
    }

    // ---------------------------------------------------------------- the merge

    @Test
    @DisplayName("a hub lists its own controls before its relay endpoints")
    void localActionsComeFirst() {
        List<String> offered = suggest(MenuHub.SETTINGS, GM, "");
        assertEquals("settings:connect", offered.get(0));
        assertTrue(offered.contains("get_users"), "the relay endpoints stay in the same list");
        assertTrue(offered.indexOf("settings:connect") < offered.indexOf("get_users"));
    }

    @Test
    @DisplayName("/do reaches a control of any hub")
    void doReachesEveryControl() {
        assertTrue(everywhere(GM, "channels").contains("settings:channels"));
        assertTrue(everywhere(GM, "next turn").contains("encounter:next"));
        assertTrue(everywhere(PLAYER, "send").contains("chat:send"));
    }

    @Test
    @DisplayName("/do damage finds the sheet row and the combatant row, and /do combatant puts Combatant first")
    void doDamageAndCombatant() {
        List<String> damage = everywhere(GM, "damage");
        assertTrue(damage.contains("encounter:combatant"));
        assertTrue(damage.stream().anyMatch(id -> id.startsWith("sheet:")), damage.toString());
        assertEquals("encounter:combatant", everywhere(GM, "combatant").get(0));
    }

    @Test
    @DisplayName("a control runs through its hub, and a capability through the engine")
    void tellsTheTwoKindsApart() {
        List<MenuAction> all = CapabilitySearch.merge(capabilities(GM), declared(), GM);
        MenuAction control = CapabilitySearch.best(all, "settings:channels");
        assertNotNull(control);
        assertTrue(control.local());
        MenuAction capability = CapabilitySearch.best(all, "get_users");
        assertNotNull(capability);
        assertFalse(capability.local());
    }

    // -------------------------------------------------------------- the ids

    @Test
    @DisplayName("no control id can collide with an OpenAPI operationId")
    void idsCarryTheirHub() {
        for (LocalAction action : declared()) {
            assertTrue(action.id().indexOf(':') > 0,
                action.id() + " holds no colon, so a capability id could match it");
            assertTrue(action.id().startsWith(action.hub().id() + ":"),
                action.id() + " does not start with its hub name");
        }
    }

    @Test
    @DisplayName("no two controls share an id")
    void idsAreUnique() {
        List<String> seen = new ArrayList<>();
        for (LocalAction action : declared()) {
            assertFalse(seen.contains(action.id()), action.id() + " is declared twice");
            seen.add(action.id());
        }
    }

    @Test
    @DisplayName("Manage players needs a Foundry GM, and every bot setting needs Manage Server")
    void settingsAreForTheAdminAndTheGm() {
        for (LocalAction action : SettingsHub.ACTIONS) {
            AccessLevel expected = action.id().equals("settings:players") ? AccessLevel.GM : AccessLevel.ADMIN;
            assertEquals(expected, action.access(), action.label() + " has the wrong level");
        }
    }

    @Test
    @DisplayName("a server admin with no link finds the bot settings, and no relay action")
    void anUnlinkedAdminFindsOnlyTheBotSettings() {
        List<String> offered = suggest(MenuHub.SETTINGS, ADMIN, "");
        assertEquals(6, offered.size(), offered.toString());
        assertTrue(offered.contains("settings:connect"));
        assertFalse(offered.contains("settings:players"));
        assertFalse(offered.contains("get_users"));
        assertEquals(List.of(), suggest(MenuHub.CHAT, ADMIN, ""));
    }

    @Test
    @DisplayName("a Foundry GM with no Manage Server finds Manage players, and no bot setting")
    void aFoundryGmFindsThePlayers() {
        List<String> offered = suggest(MenuHub.SETTINGS, FOUNDRY_GM, "");
        assertEquals(List.of("settings:players", "get_users"), offered);
    }

    @Test
    @DisplayName("every control carries a label and a line of help")
    void everyControlReads() {
        for (LocalAction action : declared()) {
            assertFalse(action.label().isBlank(), action.id() + " has no label");
            assertFalse(action.summary().isBlank(), action.id() + " has no summary");
            assertFalse(action.group().isBlank(), action.id() + " has no group");
        }
    }
}
