package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.LinkLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that the two rests confirm with a green card that names the character, as Heal and Damage do. */
class SheetRestTest {

    private GuildConfig guild;
    private CharacterSheetCommands commands;

    @BeforeEach
    void setUp() {
        guild = new GuildConfig();
        guild.guildId = "g1";

        commands = new CharacterSheetCommands();
        commands.guildConfigRepo = mock(GuildConfigRepository.class);
        when(commands.guildConfigRepo.findByGuildId("g1")).thenReturn(Optional.of(guild));
        commands.links = mock(LinkLookup.class);
        when(commands.links.find(guild, "u1")).thenReturn(Optional.of("f1"));
        commands.dnd5eClient = mock(FoundryDnd5eClient.class);
    }

    @Test
    void aShortRestNamesTheCharacter() throws Exception {
        when(commands.dnd5eClient.getActorStats(guild, "Actor.a1", "f1"))
            .thenReturn(new ObjectMapper().readTree("{\"data\":{\"stats\":{\"name\":\"Lia\"}}}"));

        TestBotButtonInteraction click = click("short");

        verify(commands.dnd5eClient).shortRest(guild, "Actor.a1", "f1");
        assertEquals(List.of(EmbedFactory.success("Lia", "**Lia** took a short rest.")), click.getCapturedEmbeds());
    }

    @Test
    void aLongRestStillConfirmsWhenTheNameReadFails() {
        when(commands.dnd5eClient.getActorStats(guild, "Actor.a1", "f1"))
            .thenThrow(new RelayException("Request timed out", 504));

        TestBotButtonInteraction click = click("long");

        verify(commands.dnd5eClient).longRest(guild, "Actor.a1", "f1");
        assertEquals(List.of(EmbedFactory.success("Character", "**Character** took a long rest.")),
            click.getCapturedEmbeds());
    }

    private TestBotButtonInteraction click(String length) {
        TestBotButtonInteraction click =
            new TestBotButtonInteraction("sheet:rest:" + length + ":Actor.a1", "u1", "g1", false);
        commands.handleButton(click);
        return click;
    }
}
