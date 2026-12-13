package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.components.Component;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The member card of {@code /party}: each edit acts on the actor of the card as the Foundry user of the GM. */
class PartyMemberCardTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";
    private static final String GM_USER = "GmFoundryUser001";
    private static final String VEX = "Actor.vex";

    private final GuildConfig guild = new GuildConfig();
    private PartyMemberCard card;
    private FoundryCoreClient core;
    private FoundryDnd5eClient dnd5e;
    private HubNavigation hubs;
    private ChoiceListSource choices;
    private PartyCommands party;

    @BeforeEach
    void setUp() throws Exception {
        guild.guildId = GUILD;
        guild.clientId = "client-a";
        GuildContextService guildCtx = mock(GuildContextService.class);
        when(guildCtx.resolve(any(BotInteraction.class))).thenReturn(Optional.of(guild));
        when(guildCtx.requireFoundryGm(any(BotInteraction.class))).thenReturn(true);
        LinkLookup links = mock(LinkLookup.class);
        when(links.find(guild, USER)).thenReturn(Optional.of(GM_USER));
        when(links.require(eq(guild), any())).thenReturn(Optional.of(GM_USER));
        core = mock(FoundryCoreClient.class);
        dnd5e = mock(FoundryDnd5eClient.class);
        hubs = mock(HubNavigation.class);
        choices = mock(ChoiceListSource.class);
        party = mock(PartyCommands.class);

        card = new PartyMemberCard();
        set("guildCtx", guildCtx);
        set("links", links);
        set("hubs", hubs);
        set("coreClient", core);
        set("dnd5eClient", dnd5e);
        set("choices", choices);
        set("party", party);
    }

    private void set(String name, Object value) throws Exception {
        Field field = PartyMemberCard.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(card, value);
    }

    @Test
    void theMemberSelectNamesTheCharacterAndItsUser() {
        StringSelectMenu select = PartyMemberCard.memberSelect(List.of(
            new PartyCommands.Row(new PartyCommands.PartyMember("u-alice", "alice", VEX), "Vex", "row"),
            new PartyCommands.Row(new PartyCommands.PartyMember("u-bob", "bob", "Actor.slow"), null, "row")));

        assertEquals("party:member", select.getCustomId());
        assertEquals(List.of("Vex", "bob"), select.getOptions().stream().map(SelectOption::getLabel).toList());
        assertEquals(List.of(VEX, "Actor.slow"), select.getOptions().stream().map(SelectOption::getValue).toList());
        assertEquals("alice", select.getOptions().get(0).getDescription());
        assertNull(PartyMemberCard.memberSelect(List.of()));
    }

    @Test
    void theMemberActionSendsTheMemberSelectAsAPrivateMessage() {
        when(party.roster(guild)).thenReturn(List.of(
            new PartyCommands.Row(new PartyCommands.PartyMember("u-alice", "alice", VEX), "Vex", "row")));
        TestBotInteraction command = new TestBotInteraction("party", USER, GUILD, true, Map.of());

        card.ask(command);

        assertEquals(Boolean.TRUE, command.getDeferredEphemeral());
        List<Component> view = new ArrayList<>();
        command.getCapturedV2Components().forEach(c -> view.addAll(flatten(List.of(c))));
        assertEquals(List.of("party:member"), view.stream().filter(StringSelectMenu.class::isInstance)
            .map(c -> ((StringSelectMenu) c).getCustomId()).toList());
    }

    @Test
    void theMemberActionSaysSoWhenThePartyHasNoMember() {
        when(party.roster(guild)).thenReturn(List.of());
        TestBotInteraction command = new TestBotInteraction("party", USER, GUILD, true, Map.of());

        card.ask(command);

        assertEquals("No members", command.getCapturedEmbeds().get(0).getTitle());
        assertEquals(PartyCommands.NO_MEMBERS, command.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aPickOpensTheCardWithHitPointsExperienceAndEffects() throws Exception {
        when(core.getEntity(guild, VEX, GM_USER)).thenReturn(MAPPER.readTree("""
            {"data": {"name": "Vex", "system": {"attributes": {"hp": {"value": 5, "max": 10}},
              "details": {"xp": {"value": 300, "max": 900}}}}}
            """));
        when(core.getEffects(guild, VEX, GM_USER)).thenReturn(MAPPER.readTree(
            "[{\"id\": \"eff1\", \"name\": \"Poisoned\", \"statuses\": [\"poisoned\"]}]"));
        when(choices.resolve(eq(ChoiceListSource.STATUSES), any())).thenReturn(List.of(
            Modals.Choice.of("blinded", "Blinded"), Modals.Choice.of("prone", "Prone")));
        TestBotSelectInteraction pick = new TestBotSelectInteraction("party:member", List.of(VEX), USER, GUILD, false);

        card.handleSelect(pick);

        List<Component> view = new ArrayList<>();
        pick.getCapturedV2Components().forEach(c -> view.addAll(flatten(List.of(c))));
        String text = view.stream().filter(TextDisplay.class::isInstance)
            .map(c -> ((TextDisplay) c).getContent()).findFirst().orElseThrow();
        assertEquals("### Vex", text.lines().findFirst().orElseThrow());
        assertEquals("Experience: 300 / 900", text.lines().toList().get(2));
        assertEquals("Conditions and effects: Poisoned", text.lines().toList().get(3));
        assertEquals(List.of("party:member:dmg:Actor.vex", "party:member:xp:Actor.vex"),
            view.stream().filter(Button.class::isInstance).map(c -> ((Button) c).getCustomId()).toList());
        List<StringSelectMenu> selects = view.stream().filter(StringSelectMenu.class::isInstance)
            .map(StringSelectMenu.class::cast).toList();
        assertEquals(List.of("party:member:add:Actor.vex", "party:member:rm:Actor.vex"),
            selects.stream().map(StringSelectMenu::getCustomId).toList());
        assertEquals(List.of("blinded", "prone"),
            selects.get(0).getOptions().stream().map(SelectOption::getValue).toList());
        assertEquals(List.of("eff1"), selects.get(1).getOptions().stream().map(SelectOption::getValue).toList());
    }

    @Test
    void damageHealChangesTheHitPointsAsTheGm() {
        TestBotButtonInteraction click = new TestBotButtonInteraction("party:member:dmg:Actor.vex", USER, GUILD, false);
        card.handleButton(click);

        card.handleModal(new TestBotModalInteraction(click.getCapturedModal().getId(),
            Map.of("amount", "-7"), USER, GUILD, false));

        verify(core).decrease(guild, VEX, "system.attributes.hp.value", 7, GM_USER);
        verify(hubs).refresh(any(), eq(MenuHub.PARTY));
    }

    @Test
    void awardExperienceCallsTheRouteForThisActorAsTheGm() {
        TestBotButtonInteraction click = new TestBotButtonInteraction("party:member:xp:Actor.vex", USER, GUILD, false);
        card.handleButton(click);
        assertEquals("Award experience", click.getCapturedModal().getTitle());

        card.handleModal(new TestBotModalInteraction(click.getCapturedModal().getId(),
            Map.of("experience", "300"), USER, GUILD, false));

        verify(dnd5e).modifyExperience(guild, VEX, 300, GM_USER);
        verify(hubs).refresh(any(), eq(MenuHub.PARTY));
    }

    @Test
    void aWordIsNotExperience() {
        TestBotModalInteraction form = new TestBotModalInteraction("party:member:xp:Actor.vex",
            Map.of("experience", "lots"), USER, GUILD, false);

        card.handleModal(form);

        verify(dnd5e, never()).modifyExperience(any(), any(), anyInt(), any());
        assertEquals("The experience needs a whole number.", form.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void applyConditionAddsTheStatusAsTheGm() {
        card.handleSelect(new TestBotSelectInteraction("party:member:add:Actor.vex", List.of("prone"), USER, GUILD, false));

        verify(core).addEffect(guild, VEX, "prone", GM_USER);
        verify(hubs).refresh(any(), eq(MenuHub.PARTY));
    }

    @Test
    void removeConditionRemovesTheEffectAsTheGm() {
        card.handleSelect(new TestBotSelectInteraction("party:member:rm:Actor.vex", List.of("eff1"), USER, GUILD, false));

        verify(core).removeEffect(guild, VEX, "eff1", GM_USER);
        verify(hubs).refresh(any(), eq(MenuHub.PARTY));
    }

    @Test
    void aRefusedChangeSaysWhyAndKeepsTheCard() {
        when(core.removeEffect(any(), any(), any(), any())).thenThrow(new RuntimeException("boom"));
        TestBotSelectInteraction pick = new TestBotSelectInteraction("party:member:rm:Actor.vex", List.of("eff1"), USER, GUILD, false);

        card.handleSelect(pick);

        assertEquals("Change refused", pick.getCapturedEmbeds().get(0).getTitle());
        assertEquals(PartyMemberCard.FAILED, pick.getCapturedEmbeds().get(0).getDescription());
        verify(hubs, never()).refresh(any(), any());
    }

    @Test
    void anUnreadableCharacterSaysSoInTheTitle() {
        when(core.getEntity(guild, VEX, GM_USER)).thenThrow(new RuntimeException("boom"));
        TestBotSelectInteraction pick = new TestBotSelectInteraction("party:member", List.of(VEX), USER, GUILD, false);

        card.handleSelect(pick);

        assertEquals("Character not readable", pick.getCapturedEmbeds().get(0).getTitle());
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
}
