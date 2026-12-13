package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.ActorLookupService;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Proves the access gates of the sheet and party controls. A component id comes back from
 * the client, and a player can replay the id of a GM control. Each GM handler must refuse a
 * caller who is not a GM before the first relay call. Each call for a player must carry the
 * Foundry user id of the caller, because a call with no user id has the authority of the key.
 */
class SheetPartyGateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";
    private static final String FOUNDRY_USER = "PlayerUser000001";
    private static final String OTHER = "OtherUser0000001";
    private static final String ACTOR = "Actor.0123456789abcdef";

    private final GuildConfig guild = new GuildConfig();
    private GuildContextService guildCtx;
    private LinkLookup links;
    private FoundryRelayClient relay;
    private FoundryCoreClient core;
    private FoundryDnd5eClient dnd5e;

    @BeforeEach
    void setUp() {
        guild.guildId = GUILD;
        guild.clientId = "client-a";
        // The caller has a valid link to a player. The refusal of the gate is the real one.
        guildCtx = mock(GuildContextService.class);
        when(guildCtx.resolve(any(BotInteraction.class))).thenReturn(Optional.of(guild));
        when(guildCtx.isFoundryGm(any(BotInteraction.class))).thenReturn(false);
        when(guildCtx.requireFoundryGm(any(BotInteraction.class))).thenCallRealMethod();
        when(guildCtx.requireFoundryGm(any(BotInteraction.class), any())).thenCallRealMethod();
        links = mock(LinkLookup.class);
        when(links.find(guild, USER)).thenReturn(Optional.of(FOUNDRY_USER));
        when(links.findCaller(eq(guild), any())).thenReturn(Optional.of(FOUNDRY_USER));
        when(links.require(eq(guild), any())).thenReturn(Optional.of(FOUNDRY_USER));
        relay = mock(FoundryRelayClient.class);
        core = mock(FoundryCoreClient.class);
        dnd5e = mock(FoundryDnd5eClient.class);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertNotGm(List<MessageEmbed> shown) {
        assertEquals(List.of("Not a GM"), shown.stream().map(MessageEmbed::getTitle).toList());
    }

    // ------------------------------------------------------ party member card

    private PartyMemberCard memberCard(PartyCommands party) throws Exception {
        PartyMemberCard card = new PartyMemberCard();
        set(card, "guildCtx", guildCtx);
        set(card, "links", links);
        set(card, "hubs", mock(HubNavigation.class));
        set(card, "coreClient", core);
        set(card, "dnd5eClient", dnd5e);
        set(card, "choices", mock(ChoiceListSource.class));
        set(card, "party", party);
        return card;
    }

    @Test
    @DisplayName("member card: a player gets no member select")
    void aPlayerGetsNoMemberSelect() throws Exception {
        PartyCommands party = mock(PartyCommands.class);
        TestBotInteraction command = new TestBotInteraction("party", USER, GUILD, false, Map.of());

        memberCard(party).ask(command);

        assertNotGm(command.getCapturedEmbeds());
        verifyNoInteractions(party);
    }

    @Test
    @DisplayName("member card: a player who replays a select reads no character and changes no condition")
    void aPlayerSelectOnTheMemberCardSendsNothing() throws Exception {
        PartyMemberCard card = memberCard(mock(PartyCommands.class));
        for (String id : List.of("party:member", "party:member:add:" + ACTOR, "party:member:rm:" + ACTOR)) {
            TestBotSelectInteraction pick = new TestBotSelectInteraction(id, List.of(ACTOR), USER, GUILD, false);

            card.handleSelect(pick);

            assertNotGm(pick.getCapturedEmbeds());
        }
        verifyNoInteractions(core, dnd5e);
    }

    @Test
    @DisplayName("member card: a player who replays a form changes no hit points and no experience")
    void aPlayerFormOnTheMemberCardSendsNothing() throws Exception {
        PartyMemberCard card = memberCard(mock(PartyCommands.class));
        TestBotModalInteraction damage = new TestBotModalInteraction("party:member:dmg:" + ACTOR,
            Map.of("amount", "-7"), USER, GUILD, false);
        TestBotModalInteraction experience = new TestBotModalInteraction("party:member:xp:" + ACTOR,
            Map.of("experience", "300"), USER, GUILD, false);

        card.handleModal(damage);
        card.handleModal(experience);

        assertNotGm(damage.getCapturedEmbeds());
        assertNotGm(experience.getCapturedEmbeds());
        verifyNoInteractions(core, dnd5e);
    }

    // --------------------------------------------------------- grant currency

    private CurrencyGrant grant() {
        CurrencyGrant grant = new CurrencyGrant();
        grant.guildCtx = guildCtx;
        grant.links = links;
        grant.relay = relay;
        return grant;
    }

    @Test
    @DisplayName("grant currency: a player gets no form")
    void aPlayerGetsNoGrantForm() {
        TestBotInteraction command = new TestBotInteraction("party", USER, GUILD, false, Map.of());

        assertTrue(grant().runLocal(command, CurrencyGrant.GRANT));

        assertNull(command.getCapturedModal());
        assertNotGm(command.getCapturedEmbeds());
    }

    @Test
    @DisplayName("grant currency: a player who replays the form reads no actor")
    void aPlayerGrantFormSendsNothing() {
        TestBotModalInteraction form = new TestBotModalInteraction(CurrencyGrant.GRANT,
            Map.of("gp", "10"), USER, GUILD, false);

        grant().handleModal(form);

        assertNotGm(form.getCapturedEmbeds());
        assertTrue(form.getCapturedV2Components().isEmpty());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("grant currency: a player who replays the actor select grants nothing")
    void aPlayerGrantPickSendsNothing() {
        TestBotSelectInteraction pick = new TestBotSelectInteraction(CurrencyGrant.PICK + "gp=10",
            List.of(ACTOR), USER, GUILD, false);

        grant().handleSelect(pick);

        assertNotGm(pick.getCapturedEmbeds());
        verifyNoInteractions(relay);
    }

    // ------------------------------------------------- a link that is gone

    /** The caller passes the GM gate, and then the link read gives empty. */
    private void gmWhoseLinkIsGone() {
        when(guildCtx.isFoundryGm(any(BotInteraction.class))).thenReturn(true);
        when(links.require(eq(guild), any())).thenReturn(Optional.empty());
        when(links.findCaller(eq(guild), any())).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("member card: no call goes out with no user id when the link is gone after the gate")
    void theMemberCardSendsNoCallWithNoUserId() throws Exception {
        gmWhoseLinkIsGone();
        PartyMemberCard card = memberCard(mock(PartyCommands.class));

        for (String id : List.of("party:member", "party:member:add:" + ACTOR, "party:member:rm:" + ACTOR)) {
            card.handleSelect(new TestBotSelectInteraction(id, List.of(ACTOR), USER, GUILD, false));
        }
        card.handleModal(new TestBotModalInteraction("party:member:dmg:" + ACTOR,
            Map.of("amount", "-7"), USER, GUILD, false));
        card.handleModal(new TestBotModalInteraction("party:member:xp:" + ACTOR,
            Map.of("experience", "300"), USER, GUILD, false));

        verifyNoInteractions(core, dnd5e);
    }

    @Test
    @DisplayName("grant currency: no call goes out with no user id when the link is gone after the gate")
    void theGrantSendsNoCallWithNoUserId() {
        gmWhoseLinkIsGone();
        CurrencyGrant grant = grant();
        TestBotSelectInteraction pick = new TestBotSelectInteraction(CurrencyGrant.PICK + "gp=10",
            List.of(ACTOR), USER, GUILD, false);

        grant.handleModal(new TestBotModalInteraction(CurrencyGrant.GRANT, Map.of("gp", "10"), USER, GUILD, false));
        grant.handleSelect(pick);

        verifyNoInteractions(relay);
        assertTrue(pick.getCapturedV2Components().isEmpty(), "the select must stay for a second try");
    }

    // ------------------------------------------------------------ quick edits

    private QuickEdits quickEdits() throws Exception {
        QuickEdits edits = new QuickEdits();
        set(edits, "guildCtx", guildCtx);
        set(edits, "links", links);
        set(edits, "relay", relay);
        return edits;
    }

    @Test
    @DisplayName("set ownership: a player who replays a select of one of the three steps changes nothing")
    void aPlayerOwnershipSelectSendsNothing() throws Exception {
        QuickEdits edits = quickEdits();
        List<TestBotSelectInteraction> picks = List.of(
            new TestBotSelectInteraction(QuickEdits.PICK + "owner", List.of(ACTOR), USER, GUILD, false),
            new TestBotSelectInteraction(QuickEdits.USER_PICK + ACTOR, List.of(OTHER), USER, GUILD, false),
            new TestBotSelectInteraction(QuickEdits.LEVEL_PICK + ACTOR + ":" + OTHER, List.of("3"), USER, GUILD, false));

        for (TestBotSelectInteraction pick : picks) {
            edits.handleSelect(pick);

            assertNotGm(pick.getCapturedEmbeds());
            assertTrue(pick.getCapturedV2Components().isEmpty(), pick.getComponentId());
        }
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("rename: a player who does not own the document writes nothing")
    void aPlayerRenameOfAForeignDocumentWritesNothing() throws Exception {
        when(relay.get(eq(guild), eq("/get"), any())).thenReturn(
            json("{\"data\":{\"name\":\"Sam\",\"ownership\":{\"" + OTHER + "\":3}}}"));
        TestBotModalInteraction form = new TestBotModalInteraction(QuickEdits.EDIT + "rename:" + ACTOR,
            Map.of("name", "Mine"), USER, GUILD, false);

        quickEdits().handleModal(form);

        assertEquals("Rename", form.getCapturedEmbeds().get(0).getTitle());
        assertTrue(form.getCapturedEmbeds().get(0).getDescription().contains("does not own"));
        verify(relay, never()).put(any(), any(), any(), any());
    }

    // ------------------------------------------------- hit points of /sheet

    private SheetHub sheetHub() {
        ActorLookupService actorLookup = mock(ActorLookupService.class);
        when(actorLookup.getActorDetails(guild, USER)).thenReturn(json("{\"data\": {\"stats\": {\"uuid\": \""
            + ACTOR + "\", \"name\": \"Vala\", \"hp\": {\"value\": 5, \"max\": 9}}}}"));
        SheetHub sheet = new SheetHub();
        sheet.guildCtx = guildCtx;
        sheet.links = links;
        sheet.actorLookup = actorLookup;
        sheet.coreClient = core;
        return sheet;
    }

    private void submit(SheetHub sheet, String control, String amount) {
        sheet.handleModal(new TestBotModalInteraction(control + ":-", Map.of("amount", amount), USER, GUILD, false));
    }

    @Test
    @DisplayName("/sheet: Heal, Damage and Temporary HP write as the Foundry user of the caller")
    void theHitPointWritesCarryTheUserId() {
        SheetHub sheet = sheetHub();

        submit(sheet, SheetHub.HEAL, "3");
        submit(sheet, SheetHub.DAMAGE, "2");
        submit(sheet, SheetHub.TEMP_HP, "4");

        verify(core).increase(guild, ACTOR, "system.attributes.hp.value", 3, FOUNDRY_USER);
        verify(core).decrease(guild, ACTOR, "system.attributes.hp.value", 2, FOUNDRY_USER);
        verify(core).updateEntity(guild, ACTOR, Map.of("system.attributes.hp.temp", 4), FOUNDRY_USER);
    }

    @Test
    @DisplayName("/sheet: a form of an old panel changes the character of that panel, as the caller")
    void aFormOfAnOldPanelActsOnItsCharacter() {
        String old = "Actor.fedcba9876543210";
        SheetHub sheet = sheetHub();
        when(sheet.actorLookup.getActorDetails(guild, USER, old)).thenReturn(json(
            "{\"data\": {\"stats\": {\"uuid\": \"" + old + "\", \"name\": \"Old\", \"hp\": {\"value\": 5, \"max\": 9}}}}"));

        sheet.handleModal(new TestBotModalInteraction(SheetHub.DAMAGE + ":" + old, Map.of("amount", "2"),
            USER, GUILD, false));

        verify(core).decrease(guild, old, "system.attributes.hp.value", 2, FOUNDRY_USER);
        verify(core, never()).decrease(eq(guild), eq(ACTOR), any(), any(), any());
    }

    @Test
    @DisplayName("/sheet: the section select of an old panel reads the character of that panel")
    void aSectionOfAnOldPanelShowsItsCharacter() {
        String old = "Actor.fedcba9876543210";
        SheetHub sheet = sheetHub();
        when(sheet.actorLookup.getActorDetails(guild, USER, old)).thenReturn(json(
            "{\"data\": {\"stats\": {\"uuid\": \"" + old + "\", \"name\": \"Old\"}}}"));
        sheet.sections = new SheetSections();
        sheet.sections.actorLookup = sheet.actorLookup;
        TestBotSelectInteraction pick = new TestBotSelectInteraction("sheet:sec:" + old, List.of("saves"),
            USER, GUILD, false);

        sheet.handleSelect(pick);

        assertEquals("Old — Saving throws", pick.getCapturedEmbeds().get(0).getTitle());
    }

    @Test
    @DisplayName("/sheet: an old panel of a character that is gone tells the user to open /sheet again")
    void anOldPanelOfACharacterThatIsGoneSaysSo() {
        String old = "Actor.fedcba9876543210";
        SheetHub sheet = sheetHub();
        when(sheet.actorLookup.getActorDetails(guild, USER, old))
            .thenThrow(new io.github.threehats.portal.relay.RelayException("Actor not found: " + old));
        sheet.sections = new SheetSections();
        sheet.sections.actorLookup = sheet.actorLookup;
        TestBotSelectInteraction pick = new TestBotSelectInteraction("sheet:sec:" + old, List.of("saves"),
            USER, GUILD, false);
        TestBotModalInteraction form = new TestBotModalInteraction(SheetHub.DAMAGE + ":" + old,
            Map.of("amount", "2"), USER, GUILD, false);

        sheet.handleSelect(pick);
        sheet.handleModal(form);

        assertEquals(io.github.threehats.portal.format.Texts.PANEL_CHARACTER_GONE,
            pick.getCapturedEmbeds().get(0).getDescription());
        assertEquals(io.github.threehats.portal.format.Texts.PANEL_CHARACTER_GONE,
            form.getCapturedEmbeds().get(0).getDescription());
        verifyNoInteractions(core);
    }

    @Test
    @DisplayName("/sheet: a caller with no link changes no hit points")
    void noLinkNoHitPointWrite() {
        when(links.require(eq(guild), any())).thenReturn(Optional.empty());

        submit(sheetHub(), SheetHub.DAMAGE, "2");

        verifyNoInteractions(core);
    }

    // ------------------------------------------------ rolls and rests of /sheet

    private FoundryEncounterClient encounters;

    private CharacterSheetCommands sheetCommands() {
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        encounters = mock(FoundryEncounterClient.class);
        CharacterSheetCommands commands = new CharacterSheetCommands();
        commands.guildConfigRepo = guilds;
        commands.dnd5eClient = dnd5e;
        commands.encounterClient = encounters;
        commands.coreClient = core;
        commands.botService = mock(DiscordBotService.class);
        commands.links = links;
        return commands;
    }

    @Test
    @DisplayName("/sheet: the ability check and the saving throw carry the Foundry user id of the caller")
    void theRollsCarryTheUserId() {
        CharacterSheetCommands commands = sheetCommands();

        commands.handleSelect(new TestBotSelectInteraction("sheet:check:" + ACTOR, List.of("str"), USER, GUILD, false));
        commands.handleSelect(new TestBotSelectInteraction("sheet:save:" + ACTOR, List.of("dex"), USER, GUILD, false));

        verify(dnd5e).abilityCheck(guild, ACTOR, "str", null, FOUNDRY_USER);
        verify(dnd5e).abilitySave(guild, ACTOR, "dex", null, FOUNDRY_USER);
    }

    @Test
    @DisplayName("/sheet: a select or a button with an unknown action rolls nothing and gets an answer")
    void anUnknownControlRollsNothing() {
        CharacterSheetCommands commands = sheetCommands();
        TestBotSelectInteraction pick = new TestBotSelectInteraction("sheet:other:" + ACTOR, List.of("str"),
            USER, GUILD, false);
        TestBotInteraction click = new TestBotInteraction("sheet", USER, GUILD, false, Map.of());

        commands.handleSelect(pick);
        commands.run(click, "other", ACTOR);

        assertEquals("Unknown control", pick.getCapturedEmbeds().get(0).getTitle());
        assertEquals("Unknown control", click.getCapturedEmbeds().get(0).getTitle());
        verifyNoInteractions(dnd5e, core, encounters);
    }

    @Test
    @DisplayName("/sheet: a reader with no link gets a refusal and no relay call from a select")
    void noLinkNoRoll() {
        when(links.find(guild, USER)).thenReturn(Optional.empty());
        CharacterSheetCommands commands = sheetCommands();
        TestBotSelectInteraction pick = new TestBotSelectInteraction("sheet:check:" + ACTOR, List.of("str"),
            USER, GUILD, false);

        commands.handleSelect(pick);

        assertEquals("No link", pick.getCapturedEmbeds().get(0).getTitle());
        verifyNoInteractions(dnd5e, core, encounters);
    }

    @Test
    @DisplayName("/sheet: a reader with no link gets a refusal and no relay call from a button")
    void noLinkNoRestAndNoInitiative() {
        when(links.find(guild, USER)).thenReturn(Optional.empty());
        CharacterSheetCommands commands = sheetCommands();

        for (String[] control : new String[][] {{"rest", "short:" + ACTOR}, {"rest", "long:" + ACTOR},
                {"deathsave", ACTOR}, {"initiative", ACTOR}}) {
            TestBotInteraction click = new TestBotInteraction("sheet", USER, GUILD, false, Map.of());

            commands.run(click, control[0], control[1]);

            assertEquals("No link", click.getCapturedEmbeds().get(0).getTitle(), control[0]);
        }
        verifyNoInteractions(dnd5e, core, encounters);
    }
}
