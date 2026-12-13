package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that {@code /roll formula:} gives one card in Discord, not two. */
class RollFormulaPostTest {

    private GuildConfig guild;
    private TextChannel channel;
    private RollCommands commands;
    private TestBotInteraction event;

    @BeforeEach
    void setUp() throws Exception {
        guild = new GuildConfig();
        guild.guildId = "900";

        channel = mock(TextChannel.class, RETURNS_DEEP_STUBS);
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel.class, "123"))
            .thenReturn(channel);

        event = new TestBotInteraction("roll", "111111111111111111", "900", false,
            Map.of("formula", "1d20"));

        commands = new RollCommands();
        commands.guildCtx = mock(GuildContextService.class);
        when(commands.guildCtx.resolve(event)).thenReturn(Optional.of(guild));
        commands.links = mock(LinkLookup.class);
        when(commands.links.require(guild, event)).thenReturn(Optional.of("f1"));
        commands.coreClient = mock(FoundryCoreClient.class);
        when(commands.coreClient.roll(any(), anyString(), isNull(), anyBoolean(), anyString())).thenReturn(
            new ObjectMapper().readTree("{\"data\":{\"formula\":\"1d20\",\"total\":12}}"));
        commands.botService = mock(DiscordBotService.class);
        when(commands.botService.getJda()).thenReturn(jda);
    }

    @Test
    void anOpenRollStreamPostsTheCardAndTheReaderGetsItPrivately() {
        guild.rollChannelId = "123";
        guild.sseEnabled = true;

        commands.handleRoll(event);

        verify(commands.coreClient).roll(guild, "1d20", null, true, "f1");
        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));
        assertEquals(Boolean.TRUE, event.getDeferredEphemeral());
        assertEquals(1, event.getCapturedEmbeds().size());
    }

    @Test
    void aRollChannelWithNoStreamGetsTheCardFromTheCommand() {
        guild.rollChannelId = "123";
        guild.sseEnabled = false;

        commands.handleRoll(event);

        verify(commands.coreClient).roll(guild, "1d20", null, false, "f1");
        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
        assertEquals(Boolean.TRUE, event.getDeferredEphemeral());
        assertTrue(event.getCapturedEmbeds().isEmpty());
    }

    @Test
    void aFormulaThatTheWorldRefusesGetsACardWithTheReason() {
        when(commands.coreClient.roll(any(), anyString(), isNull(), anyBoolean(), anyString()))
            .thenThrow(new RelayException("Invalid roll formula: 2d6+", 400, true));

        commands.handleRoll(event);

        assertEquals(1, event.getCapturedEmbeds().size());
        assertEquals("Roll failed", event.getCapturedEmbeds().get(0).getTitle());
        assertEquals("Invalid roll formula: 2d6+", event.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aFailureWithNoTextForAReaderGoesToTheRouter() {
        RelayException lost = new RelayException("connect to 10.0.0.5 failed", new java.io.IOException("refused"));
        when(commands.coreClient.roll(any(), anyString(), isNull(), anyBoolean(), anyString())).thenThrow(lost);

        assertEquals(lost, assertThrows(RelayException.class, () -> commands.handleRoll(event)));
        assertTrue(event.getCapturedEmbeds().isEmpty());
    }

    @Test
    void withNoRollChannelTheCardIsThePublicReply() {
        commands.handleRoll(event);

        verify(commands.coreClient).roll(eq(guild), eq("1d20"), isNull(), eq(false), eq("f1"));
        assertEquals(Boolean.FALSE, event.getDeferredEphemeral());
        assertEquals(1, event.getCapturedEmbeds().size());
    }
}
