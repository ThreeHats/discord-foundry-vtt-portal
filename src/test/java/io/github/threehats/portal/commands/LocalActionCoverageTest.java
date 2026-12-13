package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.CapabilityEntry;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.MenuAction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.menu.RegistryCatalog;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.relay.FoundrySceneClient;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.Component;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Guards the controls that the hubs own.
 *
 * <p>{@code CapabilityDriftTest} guards the relay capabilities. It cannot guard these,
 * because no relay endpoint stands behind them: Next turn, Send, Set channels and every
 * section of the sheet exist in the bot alone. This test proves that each declared control
 * runs, that a panel draws it, and that no overlay entry lists the same action a second time.
 */
class LocalActionCoverageTest {

    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private static final List<Class<?>> CLIENTS = List.of(
        FoundryEncounterClient.class, FoundryDnd5eClient.class, FoundryCoreClient.class,
        FoundrySceneClient.class);

    /** The relay route of each client method that a control calls. */
    private static final Map<String, String> CLIENT_ROUTES = Map.ofEntries(
        entry("FoundryEncounterClient.listEncounters", "GET /encounters"),
        entry("FoundryEncounterClient.startEncounter", "POST /start-encounter"),
        entry("FoundryEncounterClient.nextTurn", "POST /next-turn"),
        entry("FoundryEncounterClient.lastTurn", "POST /last-turn"),
        entry("FoundryEncounterClient.endEncounter", "POST /end-encounter"),
        entry("FoundryEncounterClient.setInitiative",
            "PATCH /encounters/{encounterId}/combatants/{combatantId}/initiative"),
        entry("FoundryEncounterClient.rerollInitiative",
            "POST /encounters/{encounterId}/combatants/{combatantId}/reroll"),
        entry("FoundryEncounterClient.removeCombatants", "POST /remove-from-encounter"),
        entry("FoundryDnd5eClient.getActorDetails", "GET /dnd5e/get-actor-details"),
        entry("FoundryDnd5eClient.deathSave", "POST /dnd5e/death-save"),
        entry("FoundryDnd5eClient.shortRest", "POST /dnd5e/short-rest"),
        entry("FoundryDnd5eClient.longRest", "POST /dnd5e/long-rest"),
        entry("FoundryDnd5eClient.modifyExperience", "POST /dnd5e/modify-experience"),
        entry("FoundryCoreClient.increase", "POST /increase"),
        entry("FoundryCoreClient.decrease", "POST /decrease"),
        entry("FoundryCoreClient.updateEntity", "PUT /update"),
        entry("FoundryCoreClient.sendChatMessage", "POST /chat"),
        entry("FoundryCoreClient.getChatHistory", "GET /chat"),
        entry("FoundryCoreClient.getUsers", "GET /users"),
        entry("FoundryCoreClient.getTargets", "GET /targets"),
        entry("FoundryCoreClient.putTargets", "PUT /targets"),
        entry("FoundryCoreClient.clearTargets", "DELETE /targets"),
        entry("FoundrySceneClient.getSceneImage", "GET /scene/image"));

    /**
     * The client methods that each control calls.
     *
     * <p>A control that calls a route owns it. Initiative is not in the table: it calls
     * {@code /dnd5e/ability-check} for Dexterity alone, and the overlay entry takes any
     * ability with advantage. The combatant card reads the hit points of an actor with
     * {@code GET /get}, but it does not own that route: the overlay entry looks up any
     * document.
     */
    private static final Map<String, List<String>> CONTROL_CALLS = Map.ofEntries(
        entry("encounter:start", List.of("FoundryEncounterClient.startEncounter")),
        entry("encounter:startroll", List.of("FoundryEncounterClient.startEncounter")),
        entry("encounter:back", List.of("FoundryEncounterClient.lastTurn")),
        entry("encounter:next", List.of("FoundryEncounterClient.nextTurn")),
        entry("encounter:end", List.of("FoundryEncounterClient.endEncounter")),
        entry("encounter:refresh", List.of("FoundryEncounterClient.listEncounters")),
        entry("encounter:combatant", List.of("FoundryCoreClient.increase", "FoundryCoreClient.decrease",
            "FoundryEncounterClient.setInitiative", "FoundryEncounterClient.rerollInitiative",
            "FoundryEncounterClient.removeCombatants")),
        entry("encounter:targets", List.of("FoundryCoreClient.getTargets", "FoundryCoreClient.putTargets",
            "FoundryCoreClient.clearTargets")),
        entry("sheet:section:overview", List.of("FoundryDnd5eClient.getActorDetails")),
        entry("sheet:deathsave", List.of("FoundryDnd5eClient.deathSave")),
        entry("sheet:rest:short", List.of("FoundryDnd5eClient.shortRest")),
        entry("sheet:rest:long", List.of("FoundryDnd5eClient.longRest")),
        entry("sheet:hpheal", List.of("FoundryCoreClient.increase")),
        entry("sheet:hpdamage", List.of("FoundryCoreClient.decrease")),
        entry("sheet:hptemp", List.of("FoundryCoreClient.updateEntity")),
        entry("chat:send", List.of("FoundryCoreClient.sendChatMessage")),
        entry("chat:whisper", List.of("FoundryCoreClient.sendChatMessage")),
        entry("chat:announce", List.of("FoundryCoreClient.sendChatMessage")),
        entry("chat:history", List.of("FoundryCoreClient.getChatHistory")),
        entry("party:refresh", List.of("FoundryCoreClient.getUsers", "FoundryDnd5eClient.getActorDetails")),
        entry("party:member", List.of("FoundryDnd5eClient.modifyExperience")),
        entry("settings:players", List.of("FoundryCoreClient.getUsers")),
        entry("world:sceneview", List.of("FoundrySceneClient.getSceneImage")));

    /** Each hub with the controls that it declares and runs. */
    private static Map<Class<? extends HubNavigation.HubLocal>, List<LocalAction>> owners() {
        Map<Class<? extends HubNavigation.HubLocal>, List<LocalAction>> out = new LinkedHashMap<>();
        out.put(SheetHub.class, SheetHub.ACTIONS);
        out.put(EncounterCommands.class, EncounterCommands.ACTIONS);
        out.put(PartyHub.class, PartyHub.ACTIONS);
        out.put(CurrencyGrant.class, CurrencyGrant.ACTIONS);
        out.put(ChatHub.class, ChatHub.ACTIONS);
        out.put(SettingsHub.class, SettingsHub.ACTIONS);
        out.put(WorldHub.class, WorldHub.ACTIONS);
        out.put(SceneFromMap.class, SceneFromMap.ACTIONS);
        out.put(QuickEdits.class, QuickEdits.ACTIONS);
        return out;
    }

    private static List<LocalAction> all() {
        List<LocalAction> out = new ArrayList<>();
        owners().values().forEach(out::addAll);
        return out;
    }

    @Test
    @DisplayName("every declared control runs in the hub that declares it")
    void everyControlRuns() throws Exception {
        for (Map.Entry<Class<? extends HubNavigation.HubLocal>, List<LocalAction>> owner : owners().entrySet()) {
            HubNavigation.HubLocal hub = withMocks(owner.getKey());
            for (LocalAction action : owner.getValue()) {
                TestBotInteraction event = new TestBotInteraction(
                    action.hub().id(), "111111111111111111", "900", true, Map.of());
                assertTrue(hub.runLocal(event, action.id()),
                    owner.getKey().getSimpleName() + " declares " + action.id() + " and does not run it");
            }
        }
    }

    @Test
    @DisplayName("a panel draws every declared control, thus no control is reachable by a typed search alone")
    void everyControlIsDrawn() throws Exception {
        Set<String> drawn = drawnIds();
        Set<String> missing = new TreeSet<>();
        for (LocalAction action : all()) {
            if (drawn.stream().noneMatch(id -> id.equals(action.id()) || id.startsWith(action.id() + ":"))) {
                missing.add(action.id());
            }
        }
        assertTrue(missing.isEmpty(), "no panel draws these controls: " + missing);
    }

    @Test
    @DisplayName("no two controls share an id")
    void idsAreUnique() {
        Set<String> seen = new HashSet<>();
        for (LocalAction action : all()) {
            assertTrue(seen.add(action.id()), action.id() + " is declared by two hubs");
        }
    }

    @Test
    @DisplayName("every control holds a colon, thus it can never collide with an operationId")
    void idsCannotCollideWithACapability() {
        for (LocalAction action : all()) {
            assertTrue(action.id().contains(":"), action.id() + " needs a colon");
        }
    }

    @Test
    @DisplayName("every control names the hub that declares it")
    void everyControlNamesItsHub() {
        for (LocalAction action : SheetHub.ACTIONS) assertEquals(MenuHub.SHEET, action.hub());
        for (LocalAction action : EncounterCommands.ACTIONS) assertEquals(MenuHub.ENCOUNTER, action.hub());
        for (LocalAction action : PartyHub.ACTIONS) assertEquals(MenuHub.PARTY, action.hub());
        for (LocalAction action : CurrencyGrant.ACTIONS) assertEquals(MenuHub.PARTY, action.hub());
        for (LocalAction action : ChatHub.ACTIONS) assertEquals(MenuHub.CHAT, action.hub());
        for (LocalAction action : SettingsHub.ACTIONS) assertEquals(MenuHub.SETTINGS, action.hub());
        for (LocalAction action : WorldHub.ACTIONS) assertEquals(MenuHub.WORLD, action.hub());
        for (LocalAction action : SceneFromMap.ACTIONS) assertEquals(MenuHub.WORLD, action.hub());
        for (LocalAction action : QuickEdits.ACTIONS) assertEquals(MenuHub.WORLD, action.hub());
    }

    @Test
    @DisplayName("every control carries a label and a summary, thus a search can rank it")
    void everyControlIsSearchable() {
        for (LocalAction action : all()) {
            assertFalse(action.label() == null || action.label().isBlank(),
                action.id() + " needs a label");
            assertFalse(action.summary() == null || action.summary().isBlank(),
                action.id() + " needs a summary, because a search reads it");
        }
    }

    @Test
    @DisplayName("the route table names real controls, real client methods and real routes")
    void routeTableIsReal() {
        Set<String> declared = new HashSet<>();
        all().forEach(action -> declared.add(action.id()));
        Set<String> routes = new HashSet<>();
        GeneratedCapabilities.all().forEach(capability -> routes.add(capability.signature()));
        for (Map.Entry<String, List<String>> control : CONTROL_CALLS.entrySet()) {
            assertTrue(declared.contains(control.getKey()), control.getKey() + " is not a declared control");
            for (String call : control.getValue()) {
                assertNotNull(CLIENT_ROUTES.get(call), call + " has no route in the table");
            }
        }
        for (Map.Entry<String, String> call : CLIENT_ROUTES.entrySet()) {
            assertTrue(clientHas(call.getKey()), call.getKey() + " is not a client method");
            assertTrue(routes.contains(call.getValue()), call.getValue() + " is not a relay route");
        }
    }

    @Test
    @DisplayName("no listed overlay entry has the route of a control")
    void noOverlayEntryRepeatsAControl() {
        Map<String, String> owners = new HashMap<>();
        CONTROL_CALLS.forEach((control, calls) ->
            calls.forEach(call -> owners.putIfAbsent(CLIENT_ROUTES.get(call), control)));

        Set<String> clashes = new TreeSet<>();
        for (CapabilityEntry entry : REGISTRY.all()) {
            String control = owners.get(entry.capability().signature());
            if (control != null && !entry.hidden()) {
                clashes.add(entry.id() + " repeats " + control + " (" + entry.capability().signature() + ")");
            }
        }
        assertTrue(clashes.isEmpty(), "a control of a panel owns these routes. Move each overlay entry to "
            + "capability-exclusions.json, or mark it hidden when a control runs it:\n  "
            + String.join("\n  ", clashes));
    }

    @Test
    @DisplayName("no hub lists two actions with the same label")
    void noHubListsALabelTwice() {
        MenuContext gm = new MenuContext("g1", "u1", "f1", true, "dnd5e", Set.of(), true);
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, FixedFeeds.noLists(), FixedFeeds.empty());
        List<MenuAction> merged = CapabilitySearch.merge(catalog.all(gm), all(), gm);

        Map<String, String> seen = new HashMap<>();
        Set<String> clashes = new TreeSet<>();
        for (MenuAction action : merged) {
            String other = seen.putIfAbsent(action.hub() + "|" + sameLabel(action.label()), action.id());
            if (other != null) {
                clashes.add(action.hub().command() + ": " + other + " and " + action.id()
                    + " both read \"" + action.label() + "\"");
            }
        }
        assertTrue(clashes.isEmpty(), String.join("\n", clashes));
    }

    /** A label as a reader compares it: no case, and "prev" read as "previous". */
    private static String sameLabel(String label) {
        return label.toLowerCase(Locale.ROOT).replaceAll("\\bprev\\b", "previous").strip();
    }

    // ------------------------------------------------------------- the panels

    private static final MenuContext GM_ADMIN = new MenuContext("900", "111111111111111111", "f1", true,
        "dnd5e", Set.of(), true);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * The component ids that the panels draw for a GM who is also a server admin.
     *
     * <p>Two controls are a select, not a button. A row of the section select names a section
     * of the sheet. The Combatant select of {@code /encounter} is the control of Combatant.
     */
    private static Set<String> drawnIds() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        List<Component> drawn = new ArrayList<>();

        SheetHub sheet = withMocks(SheetHub.class);
        when(sheet.actorLookup.getActorDetails(guild, GM_ADMIN.discordUserId())).thenReturn(MAPPER.readTree(
            "{\"data\": {\"stats\": {\"uuid\": \"Actor.vex\", \"name\": \"Vex\"}}}"));
        drawn.addAll(flatten(sheet.block(guild, GM_ADMIN).children()));

        EncounterCommands encounter = withMocks(EncounterCommands.class);
        when(encounter.feeds.items(RelayPickerFeeds.SCENE_TOKENS, GM_ADMIN))
            .thenReturn(List.of(PickerItem.of("Scene.s1.Token.gob", "Goblin")));
        when(encounter.coreClient.getTargets(guild, GM_ADMIN.foundryUserId())).thenReturn(MAPPER.readTree("[]"));
        when(encounter.encounterClient.listEncounters(guild, GM_ADMIN.foundryUserId())).thenReturn(MAPPER.readTree("{\"encounters\": []}"));
        drawn.addAll(flatten(encounter.block(guild, GM_ADMIN).children()));
        when(encounter.encounterClient.listEncounters(guild, GM_ADMIN.foundryUserId())).thenReturn(MAPPER.readTree("""
            {"encounters": [{"id": "enc1", "round": 1, "turn": 0, "current": true, "combatants": [
              {"id": "c-gob", "name": "Goblin", "actorUuid": "Actor.gob", "hp": {"value": 5, "max": 7}}]}]}
            """));
        drawn.addAll(flatten(encounter.block(guild, GM_ADMIN).children()));

        PartyHub party = withMocks(PartyHub.class);
        when(party.party.roster(guild)).thenReturn(List.of(new PartyCommands.Row(
            new PartyCommands.PartyMember("u-alice", "alice", "Actor.vex"), "Vex", "**Vex** *(alice)*")));
        drawn.addAll(flatten(party.block(guild, GM_ADMIN).children()));

        drawn.addAll(flatten(withMocks(ChatHub.class).block(guild, GM_ADMIN).children()));
        drawn.addAll(flatten(withMocks(WorldHub.class).block(guild, GM_ADMIN).children()));
        drawn.addAll(flatten(SettingsHub.panel(new SettingsHub.Status(guild, null, null, 0), true, true)
            .components()));

        Set<String> ids = new HashSet<>();
        for (Component component : drawn) {
            if (component instanceof Button button) ids.add(button.getCustomId());
            if (component instanceof StringSelectMenu select) {
                ids.add(select.getCustomId());
                if (select.getCustomId().startsWith("sheet:sec:")) {
                    select.getOptions().forEach(option -> ids.add(SheetHub.SECTION + option.getValue()));
                }
                if (select.getCustomId().startsWith(EncounterCommands.COMBATANT)) ids.add("encounter:combatant");
            }
        }
        return ids;
    }

    private static List<Component> flatten(List<? extends Component> components) {
        List<Component> out = new ArrayList<>();
        for (Component component : components) {
            out.add(component);
            if (component instanceof Container container) out.addAll(flatten(container.getComponents()));
            if (component instanceof ActionRow row) out.addAll(flatten(row.getComponents()));
        }
        return out;
    }

    private static boolean clientHas(String call) {
        String type = call.substring(0, call.indexOf('.'));
        String method = call.substring(call.indexOf('.') + 1);
        return CLIENTS.stream()
            .filter(client -> client.getSimpleName().equals(type))
            .flatMap(client -> Arrays.stream(client.getMethods()))
            .map(Method::getName)
            .anyMatch(method::equals);
    }

    /** A hub with a Mockito mock in every injected field. */
    private static <T> T withMocks(Class<T> type) throws Exception {
        T hub = type.getDeclaredConstructor().newInstance();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (field.isAnnotationPresent(Inject.class)) {
                    field.setAccessible(true);
                    field.set(hub, mock(field.getType()));
                }
            }
        }
        return hub;
    }
}
