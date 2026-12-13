package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves that the Initiative control rolls with the "Init" bonus of the sheet, not a
 * Dexterity check, and that a character in the current encounter gets the value there.
 */
class SheetInitiativeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private GuildConfig guild;
    private CharacterSheetCommands commands;

    @BeforeEach
    void setUp() throws Exception {
        guild = new GuildConfig();
        guild.guildId = "g1";

        commands = new CharacterSheetCommands();
        commands.guildConfigRepo = mock(GuildConfigRepository.class);
        when(commands.guildConfigRepo.findByGuildId("g1")).thenReturn(Optional.of(guild));
        commands.links = mock(LinkLookup.class);
        when(commands.links.find(guild, "u1")).thenReturn(Optional.of("f1"));
        commands.dnd5eClient = mock(FoundryDnd5eClient.class);
        when(commands.dnd5eClient.getActorStats(guild, "Actor.a1", "f1"))
            .thenReturn(json("{\"data\":{\"stats\":{\"name\":\"Lia\",\"initBonus\":5}}}"));
        commands.encounterClient = mock(FoundryEncounterClient.class);
        commands.coreClient = mock(FoundryCoreClient.class);
        when(commands.coreClient.roll(any(), anyString(), any(), anyBoolean(), any()))
            .thenReturn(json("{\"data\":{\"formula\":\"1d20 + 5\",\"total\":17}}"));
        commands.botService = mock(DiscordBotService.class);
        when(commands.botService.getJda()).thenReturn(mock(JDA.class));
    }

    @Test
    void rollsTheInitiativeTotalOfTheSheetOutsideAnEncounter() throws Exception {
        when(commands.encounterClient.listEncounters(guild, "f1")).thenReturn(json("{\"encounters\":[]}"));

        TestBotButtonInteraction click = click();

        verify(commands.coreClient).roll(guild, "1d20 + 5", "Initiative", false, "f1");
        verify(commands.dnd5eClient, never()).abilityCheck(any(), any(), any(), any(), any());
        assertEquals("Initiative", click.getCapturedEmbeds().get(0).getTitle());
    }

    @Test
    void rerollsTheCombatantOfTheCharacterInTheCurrentEncounter() throws Exception {
        when(commands.encounterClient.listEncounters(guild, "f1")).thenReturn(json(
            "{\"encounters\":[{\"id\":\"e1\",\"current\":true,\"combatants\":["
                + "{\"id\":\"c0\",\"actorUuid\":\"Actor.other\"},"
                + "{\"id\":\"c1\",\"actorUuid\":\"Actor.a1\"}]}]}"));
        when(commands.encounterClient.rerollInitiative(guild, "e1", "c1", "f1"))
            .thenReturn(json("{\"encounterId\":\"e1\",\"combatant\":{\"id\":\"c1\",\"name\":\"Lia\",\"initiative\":19}}"));

        TestBotButtonInteraction click = click();

        verify(commands.encounterClient).rerollInitiative(guild, "e1", "c1", "f1");
        verify(commands.coreClient, never()).roll(any(), any(), any(), anyBoolean(), any());
        MessageEmbed card = click.getCapturedEmbeds().get(0);
        assertEquals("Initiative", card.getTitle());
        assertTrue(card.getDescription().contains("**Lia**"), card.getDescription());
        assertTrue(card.getDescription().contains("**19**"), card.getDescription());
    }

    @Test
    void rollsOutsideTheEncounterWhenOnlyAnotherEncounterHoldsTheCharacter() throws Exception {
        when(commands.encounterClient.listEncounters(guild, "f1")).thenReturn(json(
            "{\"encounters\":[{\"id\":\"e1\",\"current\":false,\"combatants\":["
                + "{\"id\":\"c1\",\"actorUuid\":\"Actor.a1\"}]}]}"));

        click();

        verify(commands.encounterClient, never()).rerollInitiative(any(), any(), any(), any());
        verify(commands.coreClient).roll(guild, "1d20 + 5", "Initiative", false, "f1");
    }

    @Test
    void writesANegativeBonusAsASubtraction() {
        assertEquals("1d20 - 1", CharacterSheetCommands.initiativeFormula(-1));
        assertEquals("1d20 + 0", CharacterSheetCommands.initiativeFormula(0));
    }

    private TestBotButtonInteraction click() {
        TestBotButtonInteraction click = new TestBotButtonInteraction("sheet:initiative:Actor.a1", "u1", "g1", false);
        commands.handleButton(click);
        return click;
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }
}
