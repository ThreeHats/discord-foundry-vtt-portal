package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Glyphs;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.components.Component;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The controls of the {@code /encounter} panel: End encounter, the combatant card and the encounter picker. */
class EncounterPanelTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";
    private static final String ENCOUNTERS = """
        {"encounters": [
          {"id": "enc1", "round": 2, "turn": 0, "current": true, "combatants": [
            {"id": "c-gob", "name": "Goblin", "actorUuid": "Actor.gob", "hp": {"value": 5, "max": 7}}]},
          {"id": "enc2", "name": "Ambush", "round": 1, "turn": 0, "current": false, "combatants": [
            {"id": "c-wolf", "name": "Wolf", "tokenUuid": "Scene.s1.Token.wolf", "actorUuid": "Actor.wolf",
             "initiative": 14, "hp": {"value": 11, "max": 11}},
            {"id": "c-bear", "name": "Bear", "actorUuid": "Actor.bear", "hp": {"value": 30, "max": 34}}]}]}
        """;

    private final GuildConfig guild = new GuildConfig();
    private final MenuContext gm = new MenuContext(GUILD, USER, "f1", true, "dnd5e", Set.of(), true);
    private EncounterCommands panel;
    private FoundryEncounterClient encounters;
    private HubNavigation hubs;
    private FoundryCoreClient core;

    @BeforeEach
    void setUp() throws Exception {
        guild.guildId = GUILD;
        guild.clientId = "client-a";
        GuildContextService guildCtx = mock(GuildContextService.class);
        when(guildCtx.resolve(any(BotInteraction.class))).thenReturn(Optional.of(guild));
        when(guildCtx.requireFoundryGm(any(BotInteraction.class))).thenReturn(true);
        encounters = mock(FoundryEncounterClient.class);
        when(encounters.listEncounters(eq(guild), any())).thenReturn(MAPPER.readTree(ENCOUNTERS));
        hubs = mock(HubNavigation.class);

        panel = new EncounterCommands();
        set("guildCtx", guildCtx);
        set("encounterClient", encounters);
        set("links", mock(LinkLookup.class));
        set("hubs", hubs);
        core = mock(FoundryCoreClient.class);
        set("coreClient", core);
        set("feeds", mock(RelayPickerFeeds.class));
    }

    private void set(String name, Object value) throws Exception {
        Field field = EncounterCommands.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(panel, value);
    }

    @Test
    void theFirstEndClickAsksAndSendsNoRelayCall() {
        panel.handleEncounterButton("encounter:end:enc1", new TestBotButtonInteraction("encounter:end:enc1", USER, GUILD, false));

        verify(encounters, never()).endEncounter(any(), any(), any());
        verify(hubs).refresh(any(), eq(MenuHub.ENCOUNTER));
        List<Component> asked = flatten(panel.block(guild, gm).children());
        assertTrue(texts(asked).contains("End this encounter?"));
        assertEquals(List.of("encounter:end:enc1:yes", "encounter:refresh:enc1"), buttonIds(asked));

        List<Component> after = flatten(panel.block(guild, gm).children());
        assertFalse(texts(after).contains("End this encounter?"), "the question shows for one draw only");
        assertTrue(buttonIds(after).contains("encounter:end:enc1"));
    }

    @Test
    void aDrawWithNoEncounterClearsTheQuestion() throws Exception {
        panel.handleEncounterButton("encounter:end:enc1", new TestBotButtonInteraction("encounter:end:enc1", USER, GUILD, false));
        when(encounters.listEncounters(eq(guild), any())).thenReturn(MAPPER.readTree("{\"encounters\": []}"));
        panel.block(guild, gm);
        when(encounters.listEncounters(eq(guild), any())).thenReturn(MAPPER.readTree(ENCOUNTERS));

        List<Component> view = flatten(panel.block(guild, gm).children());

        assertFalse(texts(view).contains("End this encounter?"));
        assertTrue(buttonIds(view).contains("encounter:end:enc1"));
    }

    @Test
    void withNoEncounterOnlyTheGmIsToldToStartOne() throws Exception {
        when(encounters.listEncounters(eq(guild), any())).thenReturn(MAPPER.readTree("{\"encounters\": []}"));
        MenuContext player = new MenuContext(GUILD, USER, "f1", false, "dnd5e", Set.of(), true);

        List<Component> gmView = flatten(panel.block(guild, gm).children());
        assertTrue(texts(gmView).contains("No active encounter. Start one below."));
        assertEquals(List.of("encounter:start:-", "encounter:startroll:-"), buttonIds(gmView));

        List<Component> playerView = flatten(panel.block(guild, player).children());
        assertTrue(texts(playerView).contains("No active encounter."));
        assertFalse(texts(playerView).contains("No active encounter. Start one below."));
        assertEquals(List.of(), buttonIds(playerView));
    }

    /** The answer of the module for a call with no Foundry user: the GM view. */
    private static final String GM_VIEW = """
        {"encounters": [
          {"id": "enc1", "round": 1, "turn": 1, "current": true, "currentCombatantId": "c-ass", "combatants": [
            {"id": "c-lia", "name": "Lia", "hidden": false, "hp": {"value": 20, "max": 24}},
            {"id": "c-ass", "name": "Assassin", "hidden": true, "hp": {"value": 40, "max": 52}},
            {"id": "c-gob", "name": "Goblin", "hidden": false, "hp": {"value": 5, "max": 7}}]},
          {"id": "enc2", "round": 3, "turn": 0, "current": false, "currentCombatantId": "c-spy", "combatants": [
            {"id": "c-spy", "name": "Spy", "hidden": true}]}]}
        """;

    @Test
    void thePanelReadsTheEncountersAsTheFoundryUserOfTheReader() {
        MenuContext player = new MenuContext(GUILD, USER, "f7", false, "dnd5e", Set.of(), false);

        panel.block(guild, player);

        verify(encounters).listEncounters(guild, "f7");
        verify(encounters, never()).listEncounters(guild, null);
    }

    @Test
    void aReaderWithNoLinkGetsNoHiddenCombatantAndNoHitPoints() throws Exception {
        when(encounters.listEncounters(guild, null)).thenReturn(MAPPER.readTree(GM_VIEW));
        MenuContext noLink = new MenuContext(GUILD, USER, null, false, "dnd5e", Set.of(), false);

        List<Component> view = flatten(panel.block(guild, noLink).children());

        String text = String.join("\n", texts(view));
        assertTrue(text.contains("Lia") && text.contains("Goblin"), text);
        assertFalse(text.contains("Assassin"), text);
        assertFalse(text.contains("/24") || text.contains("/52") || text.contains("/7"), text);
        assertFalse(text.contains(Glyphs.TURN_CURRENT), "the turn of a hidden combatant has no marker: " + text);
        assertEquals(List.of("Encounter · round 1 · 2 combatants", "Encounter · round 3 · 0 combatants"),
            select(view, "encounter:pick").getOptions().stream().map(SelectOption::getLabel).toList());
    }

    @Test
    void theCombatantSelectAndTheCardReadTheEncountersAsTheCaller() throws Exception {
        LinkLookup links = mock(LinkLookup.class);
        when(links.findCaller(eq(guild), any(BotInteraction.class))).thenReturn(Optional.of("f1"));
        when(links.find(guild, USER)).thenReturn(Optional.of("f1"));
        set("links", links);
        when(encounters.listEncounters(guild, "f1")).thenReturn(MAPPER.readTree(ENCOUNTERS));

        panel.runLocal(new TestBotInteraction("encounter", USER, GUILD, true, Map.of()), "encounter:combatant");
        panel.handleCombatantSelect(new TestBotSelectInteraction(
            "encounter:cb:enc2", List.of("c-wolf"), USER, GUILD, false));
        TestBotButtonInteraction reroll = new TestBotButtonInteraction("encounter:cb:reroll:enc2:c-wolf", USER, GUILD, false);
        panel.handleEncounterButton(reroll.getComponentId(), reroll);
        panel.handleCardModal(new TestBotModalInteraction("encounter:form:dmg:enc2:c-wolf",
            Map.of("amount", "-7"), USER, GUILD, false));

        verify(encounters, times(4)).listEncounters(guild, "f1");
        verify(encounters, never()).listEncounters(guild, null);
    }

    @Test
    void theConfirmedEndClickEndsTheEncounterOfThePanel() {
        panel.handleEncounterButton("encounter:end:enc1:yes",
            new TestBotButtonInteraction("encounter:end:enc1:yes", USER, GUILD, false));

        verify(encounters).endEncounter(eq(guild), eq("enc1"), any());
    }

    @Test
    void theGmControlsAreTheTurnButtonsRefreshAndEnd() {
        List<Component> view = flatten(panel.block(guild, gm).children());

        assertEquals(List.of("encounter:back:enc1", "encounter:next:enc1", "encounter:refresh:enc1", "encounter:end:enc1"),
            buttonIds(view));
        assertTrue(texts(view).stream().anyMatch(t -> t.contains("Round 2")));
    }

    @Test
    void theGmPanelHasTheCombatantSelectOfItsEncounterAndAPlayerPanelDoesNot() {
        StringSelectMenu select = select(flatten(panel.block(guild, gm).children()), "encounter:cb:enc1");
        assertEquals(List.of("Goblin"), select.getOptions().stream().map(SelectOption::getLabel).toList());
        assertEquals("5/7 HP", select.getOptions().get(0).getDescription());

        MenuContext player = new MenuContext(GUILD, USER, "f1", false, "dnd5e", Set.of(), true);
        assertTrue(selects(flatten(panel.block(guild, player).children())).stream()
            .noneMatch(s -> s.getCustomId().startsWith(EncounterCommands.COMBATANT)));
    }

    @Test
    void theEncounterPickerShowsTheNameOrTheRoundAndSize() {
        StringSelectMenu picker = select(flatten(panel.block(guild, gm).children()), "encounter:pick");

        assertEquals(List.of("Encounter · round 2 · 1 combatant", "Ambush"),
            picker.getOptions().stream().map(SelectOption::getLabel).toList());
    }

    @Test
    void aCombatantPickOpensItsCardWithTheEncounterOfThePanel() {
        TestBotSelectInteraction pick = new TestBotSelectInteraction(
            "encounter:cb:enc2", List.of("c-wolf"), USER, GUILD, false);

        panel.handleCombatantSelect(pick);

        List<Component> card = new ArrayList<>();
        pick.getCapturedV2Components().forEach(c -> card.addAll(flatten(List.of(c))));
        assertEquals("### Wolf\n11/11 HP\nInitiative: 14", texts(card).get(0));
        assertEquals(List.of("encounter:cb:dmg:enc2:c-wolf", "encounter:cb:init:enc2:c-wolf",
            "encounter:cb:reroll:enc2:c-wolf", "encounter:cb:rm:enc2:c-wolf"), buttonIds(card));
    }

    @Test
    void theDamageActionSendsTheCombatantSelectOfTheActiveEncounter() {
        TestBotInteraction click = new TestBotInteraction("encounter", USER, GUILD, true, Map.of());

        assertTrue(panel.runLocal(click, "encounter:combatant"));

        List<Component> sent = flatten(click.getCapturedV2Components());
        assertEquals(List.of("Goblin"), select(sent, "encounter:cb:enc1").getOptions().stream()
            .map(SelectOption::getLabel).toList());
    }

    @Test
    void theDamageActionSendsTheCombatantSelectOfTheRememberedEncounter() {
        panel.handleEncounterSelect(new TestBotSelectInteraction("encounter:pick", List.of("enc2"), USER, GUILD, false));
        TestBotInteraction click = new TestBotInteraction("encounter", USER, GUILD, true, Map.of());

        assertTrue(panel.runLocal(click, "encounter:combatant"));

        List<Component> sent = flatten(click.getCapturedV2Components());
        assertEquals(List.of("Wolf", "Bear"), select(sent, "encounter:cb:enc2").getOptions().stream()
            .map(SelectOption::getLabel).toList());
    }

    @Test
    void damageHealOnTheCardChangesTheHitPointsOfTheActor() {
        TestBotButtonInteraction click = new TestBotButtonInteraction("encounter:cb:dmg:enc2:c-wolf", USER, GUILD, false);
        panel.handleEncounterButton(click.getComponentId(), click);
        Label amount = (Label) click.getCapturedModal().getComponents().get(0);
        assertEquals("Amount", amount.getLabel());
        assertEquals("A positive number heals, a negative number damages. Example: -7", amount.getDescription());

        panel.handleCardModal(new TestBotModalInteraction(click.getCapturedModal().getId(),
            Map.of("amount", "-7"), USER, GUILD, false));

        verify(core).decrease(eq(guild), eq("Actor.wolf"), eq("system.attributes.hp.value"), eq(7), any());
        verify(hubs).refresh(any(), eq(MenuHub.ENCOUNTER));
    }

    @Test
    void setInitiativeOnTheCardSetsItInTheEncounterOfThePanel() {
        TestBotButtonInteraction click = new TestBotButtonInteraction("encounter:cb:init:enc2:c-wolf", USER, GUILD, false);
        panel.handleEncounterButton(click.getComponentId(), click);

        panel.handleCardModal(new TestBotModalInteraction(click.getCapturedModal().getId(),
            Map.of("initiative", "15"), USER, GUILD, false));

        verify(encounters).setInitiative(eq(guild), eq("enc2"), eq("c-wolf"), eq(15.0), any());
        verify(hubs).refresh(any(), eq(MenuHub.ENCOUNTER));
    }

    @Test
    void aWordIsNotAnInitiative() {
        TestBotModalInteraction form = new TestBotModalInteraction("encounter:form:init:enc2:c-wolf",
            Map.of("initiative", "high"), USER, GUILD, false);

        panel.handleCardModal(form);

        verify(encounters, never()).setInitiative(any(), any(), any(), anyDouble(), any());
        assertEquals("The initiative needs a number.", form.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void anInitiativeIsADecimalNumberAndNotJavaFloatSyntax() {
        assertEquals(15.0, EncounterCommands.number(" +15 "));
        assertEquals(-2.5, EncounterCommands.number("-2.5"));
        for (String text : List.of("15d", "1f", "0x1p4", "9e99", "NaN", "Infinity", "1 5", "")) {
            assertEquals(null, EncounterCommands.number(text), text);
        }
    }

    @Test
    void rerollOnTheCardRerollsInTheEncounterOfThePanel() {
        TestBotButtonInteraction click = new TestBotButtonInteraction("encounter:cb:reroll:enc2:c-wolf", USER, GUILD, false);

        panel.handleEncounterButton(click.getComponentId(), click);

        verify(encounters).rerollInitiative(eq(guild), eq("enc2"), eq("c-wolf"), any());
        verify(hubs).refresh(any(), eq(MenuHub.ENCOUNTER));
    }

    @Test
    void removeAsksFirstAndThenRemovesTheTokenFromTheEncounterOfThePanel() throws Exception {
        TestBotButtonInteraction ask = new TestBotButtonInteraction("encounter:cb:rm:enc2:c-wolf", USER, GUILD, false);
        panel.handleEncounterButton(ask.getComponentId(), ask);

        verify(encounters, never()).removeCombatants(any(), any(), any(), any());
        List<Component> question = new ArrayList<>();
        ask.getCapturedV2Components().forEach(c -> question.addAll(flatten(List.of(c))));
        assertEquals("Remove **Wolf** from the encounter?", texts(question).get(0));
        assertEquals(List.of("encounter:cb:rm:enc2:c-wolf:yes", "encounter:cb:card:enc2:c-wolf"), buttonIds(question));

        when(encounters.removeCombatants(any(), any(), any(), any()))
            .thenReturn(MAPPER.readTree("{\"removed\": [\"Scene.s1.Token.wolf\"], \"failed\": []}"));
        TestBotButtonInteraction yes = new TestBotButtonInteraction("encounter:cb:rm:enc2:c-wolf:yes", USER, GUILD, false);
        panel.handleEncounterButton(yes.getComponentId(), yes);

        verify(encounters).removeCombatants(eq(guild), eq("enc2"), eq(List.of("Scene.s1.Token.wolf")), any());
        verify(hubs).refresh(any(), eq(MenuHub.ENCOUNTER));
    }

    @Test
    void aRemoveThatFoundryRefusesSaysWhy() throws Exception {
        when(encounters.removeCombatants(any(), any(), any(), any())).thenReturn(MAPPER.readTree(
            "{\"removed\": [], \"failed\": [{\"uuid\": \"Scene.s1.Token.wolf\", \"reason\": \"No combatant found for this entity\"}]}"));
        TestBotButtonInteraction yes = new TestBotButtonInteraction("encounter:cb:rm:enc2:c-wolf:yes", USER, GUILD, false);

        panel.handleEncounterButton(yes.getComponentId(), yes);

        assertEquals("Foundry did not remove Wolf. No combatant found for this entity",
            yes.getCapturedEmbeds().get(0).getDescription());
        verify(hubs, never()).refresh(any(), any());
    }

    @Test
    void aCombatantThatLeftTheEncounterGetsNoCall() {
        TestBotButtonInteraction click = new TestBotButtonInteraction("encounter:cb:reroll:enc2:c-gone", USER, GUILD, false);

        panel.handleEncounterButton(click.getComponentId(), click);

        verify(encounters, never()).rerollInitiative(any(), any(), any(), any());
        assertEquals("Combatant gone", click.getCapturedEmbeds().get(0).getTitle());
        assertEquals(EncounterCommands.GONE, click.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aRerollThatTheWorldRefusesSaysSoInTheTitle() {
        when(encounters.rerollInitiative(any(), any(), any(), any())).thenThrow(new RuntimeException("boom"));
        TestBotButtonInteraction click = new TestBotButtonInteraction("encounter:cb:reroll:enc2:c-wolf", USER, GUILD, false);

        panel.handleEncounterButton(click.getComponentId(), click);

        assertEquals("Change refused", click.getCapturedEmbeds().get(0).getTitle());
        verify(hubs, never()).refresh(any(), any());
    }

    @Test
    void aSecondStartRightAfterAStartMakesNoSecondEncounter() {
        click("encounter:start:-");
        click("encounter:start:-");

        verify(encounters, times(1)).startEncounter(eq(guild), eq(false), eq(true), any());
    }

    @Test
    void aStartRightAfterAnEndMakesANewEncounter() {
        click("encounter:start:-");
        click("encounter:end:enc1:yes");
        click("encounter:startroll:-");

        verify(encounters).startEncounter(eq(guild), eq(false), eq(true), any());
        verify(encounters).startEncounter(eq(guild), eq(true), eq(true), any());
    }

    @Test
    void aStartRightAfterTheEndOfTheStartedEncounterMakesANewEncounter() throws Exception {
        when(encounters.startEncounter(any(), anyBoolean(), anyBoolean(), any()))
            .thenReturn(MAPPER.readTree("{\"encounter\": {\"id\": \"enc7\"}}"));
        click("encounter:start:-");
        click("encounter:end:enc7:yes");
        click("encounter:start:-");

        verify(encounters, times(2)).startEncounter(eq(guild), eq(false), eq(true), any());
    }

    @Test
    void theEndOfADifferentEncounterKeepsTheGuardOfAStart() throws Exception {
        when(encounters.startEncounter(any(), anyBoolean(), anyBoolean(), any()))
            .thenReturn(MAPPER.readTree("{\"encounter\": {\"id\": \"enc7\"}}"));
        click("encounter:start:-");
        click("encounter:end:enc2:yes");
        click("encounter:start:-");

        verify(encounters).endEncounter(eq(guild), eq("enc2"), any());
        verify(encounters, times(1)).startEncounter(any(), anyBoolean(), anyBoolean(), any());
    }

    private void click(String id) {
        panel.handleEncounterButton(id, new TestBotButtonInteraction(id, USER, GUILD, false));
    }

    @Test
    void aRefusedTurnOfTheRememberedEncounterRunsAgainWithNoId() throws Exception {
        panel.handleEncounterSelect(new TestBotSelectInteraction("encounter:pick", List.of("enc2"), USER, GUILD, false));
        when(encounters.nextTurn(eq(guild), eq("enc2"), any()))
            .thenThrow(new RelayException("Encounter with ID enc2 not found", 400, true));
        when(encounters.nextTurn(eq(guild), eq(null), any()))
            .thenReturn(MAPPER.readTree("{\"encounter\": {\"id\": \"enc9\", \"round\": 1, \"turn\": 1}}"));
        TestBotInteraction first = new TestBotInteraction("do", USER, GUILD, true, Map.of());

        assertTrue(panel.runLocal(first, "encounter:next"));

        verify(encounters).nextTurn(eq(guild), eq(null), any());
        assertEquals(List.of(), first.getCapturedEmbeds());
        verify(hubs, times(2)).refresh(any(), eq(MenuHub.ENCOUNTER));

        panel.runLocal(new TestBotInteraction("do", USER, GUILD, true, Map.of()), "encounter:next");
        verify(encounters).nextTurn(eq(guild), eq("enc9"), any());
        verify(encounters, times(1)).nextTurn(eq(guild), eq("enc2"), any());
    }

    @Test
    void aTurnThatDidNotReachTheRelayGetsNoSecondCall() {
        panel.handleEncounterSelect(new TestBotSelectInteraction("encounter:pick", List.of("enc2"), USER, GUILD, false));
        when(encounters.nextTurn(any(), any(), any()))
            .thenThrow(new RelayException("timeout", new java.io.IOException("timeout")));
        TestBotInteraction command = new TestBotInteraction("do", USER, GUILD, true, Map.of());

        panel.runLocal(command, "encounter:next");

        verify(encounters, times(1)).nextTurn(any(), any(), any());
        assertEquals("Encounter not reachable", command.getCapturedEmbeds().get(0).getTitle());
    }

    @Test
    void aClickOnAPanelOfAnEncounterThatIsGoneMovesNoOtherEncounter() {
        when(encounters.nextTurn(eq(guild), eq("enc2"), any()))
            .thenThrow(new RelayException("Encounter with ID enc2 not found", 400, true));
        TestBotButtonInteraction click = new TestBotButtonInteraction("encounter:next:enc2", USER, GUILD, false);

        panel.handleEncounterButton("encounter:next:enc2", click);

        verify(encounters, times(1)).nextTurn(any(), any(), any());
        assertEquals("Encounter with ID enc2 not found", click.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aRememberedEncounterThatIsGoneIsForgottenAlsoWhenTheSecondCallFails() {
        panel.handleEncounterSelect(new TestBotSelectInteraction("encounter:pick", List.of("enc2"), USER, GUILD, false));
        when(encounters.nextTurn(eq(guild), eq("enc2"), any()))
            .thenThrow(new RelayException("Encounter with ID enc2 not found", 400, true));
        when(encounters.nextTurn(eq(guild), eq(null), any()))
            .thenThrow(new RelayException("No active encounter", 400, true));
        TestBotInteraction first = new TestBotInteraction("do", USER, GUILD, true, Map.of());

        panel.runLocal(first, "encounter:next");
        assertEquals("No active encounter", first.getCapturedEmbeds().get(0).getDescription());

        panel.runLocal(new TestBotInteraction("do", USER, GUILD, true, Map.of()), "encounter:next");
        verify(encounters, times(1)).nextTurn(eq(guild), eq("enc2"), any());
        verify(encounters, times(2)).nextTurn(eq(guild), eq(null), any());
    }

    @Test
    void aTurnThatPossiblyRanGetsNoSecondCall() {
        List<RelayException> answers = List.of(
            new RelayException("Request timed out", 504, true),
            new RelayException("Request timed out", 408, true),
            new RelayException("Too many requests", 429, true),
            new RelayException("Internal error", 500, true),
            new RelayException("Encounter with ID enc2 not found", 400),
            // Only status 400 is the refusal of the module. The same text with a different status proves nothing.
            new RelayException("Encounter with ID enc2 not found", 404, true),
            new RelayException("Encounter with ID enc2 not found", 502, true),
            new RelayException("Combatant with ID c1 not found in encounter enc2", 400, true),
            RelayException.answerTooLarge(200, 1000),
            RelayException.unreadableAnswer(200, new java.io.IOException("end of the body")));
        for (RelayException answer : answers) {
            org.mockito.Mockito.reset(encounters);
            panel.handleEncounterSelect(
                new TestBotSelectInteraction("encounter:pick", List.of("enc2"), USER, GUILD, false));
            when(encounters.nextTurn(any(), any(), any())).thenThrow(answer);
            TestBotInteraction command = new TestBotInteraction("do", USER, GUILD, true, Map.of());

            panel.runLocal(command, "encounter:next");

            String why = answer.getHttpStatus() + " " + answer.getMessage();
            verify(encounters, times(1)).nextTurn(any(), any(), any());
            verify(encounters).nextTurn(eq(guild), eq("enc2"), any());
            assertEquals(1, command.getCapturedEmbeds().size(), why);

            org.mockito.Mockito.reset(encounters);
            panel.runLocal(new TestBotInteraction("do", USER, GUILD, true, Map.of()), "encounter:next");
            verify(encounters).nextTurn(eq(guild), eq("enc2"), any());
        }
    }

    @Test
    void theErrorCardOfATurnGoesOutAfterThePanel() {
        when(encounters.nextTurn(any(), any(), any())).thenThrow(new RelayException("No active encounter", 400, true));
        TestBotInteraction command = new TestBotInteraction("do", USER, GUILD, true, Map.of());
        List<Integer> cardsAtTheDraw = new ArrayList<>();
        org.mockito.Mockito.doAnswer(call -> cardsAtTheDraw.add(command.getCapturedEmbeds().size()))
            .when(hubs).refresh(any(), eq(MenuHub.ENCOUNTER));

        panel.runLocal(command, "encounter:next");

        assertEquals(List.of(0), cardsAtTheDraw, "the panel replaces the first answer of a command");
        assertEquals("No active encounter", command.getCapturedEmbeds().get(0).getDescription());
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

    private static List<String> texts(List<Component> components) {
        return components.stream().filter(TextDisplay.class::isInstance)
            .map(c -> ((TextDisplay) c).getContent()).toList();
    }

    private static List<String> buttonIds(List<Component> components) {
        return components.stream().filter(Button.class::isInstance)
            .map(c -> ((Button) c).getCustomId()).toList();
    }

    private static List<StringSelectMenu> selects(List<Component> components) {
        return components.stream().filter(StringSelectMenu.class::isInstance)
            .map(StringSelectMenu.class::cast).toList();
    }

    private static StringSelectMenu select(List<Component> components, String id) {
        return selects(components).stream().filter(s -> s.getCustomId().equals(id)).findFirst().orElseThrow();
    }
}
