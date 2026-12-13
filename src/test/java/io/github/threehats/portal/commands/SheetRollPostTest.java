package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotHookAction;
import io.github.threehats.portal.interaction.CaptureHook;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves that a roll from a sheet control gives one card in Discord, not two, and that the
 * card follows the same privacy rule on every path.
 */
class SheetRollPostTest {

    /** Records the last private flag of each embed follow-up when the handler queues it. */
    private static final class FlagHook extends CaptureHook {
        final List<Boolean> flags = new ArrayList<>();

        @Override
        public BotHookAction sendMessageEmbeds(MessageEmbed first, MessageEmbed... rest) {
            return new BotHookAction() {
                private boolean ephemeral;

                public BotHookAction addEmbeds(MessageEmbed... embeds) { return this; }

                @Override
                public BotHookAction setEphemeral(boolean ephemeral) {
                    this.ephemeral = ephemeral;
                    return this;
                }

                public void queue() { flags.add(ephemeral); }
            };
        }
    }

    private GuildConfig guild;
    private TextChannel channel;
    private CharacterSheetCommands commands;

    @BeforeEach
    void setUp() throws Exception {
        guild = new GuildConfig();
        guild.guildId = "g1";
        guild.rollChannelId = "123";

        channel = mock(TextChannel.class, RETURNS_DEEP_STUBS);
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel.class, "123"))
            .thenReturn(channel);

        commands = new CharacterSheetCommands();
        commands.guildConfigRepo = mock(GuildConfigRepository.class);
        when(commands.guildConfigRepo.findByGuildId("g1")).thenReturn(Optional.of(guild));
        commands.links = mock(LinkLookup.class);
        when(commands.links.find(guild, "u1")).thenReturn(Optional.of("f1"));
        commands.dnd5eClient = mock(FoundryDnd5eClient.class);
        when(commands.dnd5eClient.deathSave(guild, "Actor.a1", "f1")).thenReturn(new ObjectMapper()
            .readTree("{\"data\":{\"formula\":\"1d20\",\"rollTotal\":12}}"));
        when(commands.dnd5eClient.abilityCheck(guild, "Actor.a1", "str", null, "f1")).thenReturn(new ObjectMapper()
            .readTree("{\"data\":{\"formula\":\"1d20\",\"rollTotal\":9}}"));
        commands.botService = mock(DiscordBotService.class);
        when(commands.botService.getJda()).thenReturn(jda);
    }

    @Test
    void leavesTheChannelCardToTheRollStream() {
        guild.sseEnabled = true;
        TestBotButtonInteraction click = new TestBotButtonInteraction("sheet:deathsave:Actor.a1", "u1", "g1", false);

        commands.handleButton(click);

        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));
        assertEquals(1, click.getCapturedEmbeds().size());
        assertTrue(click.getCapturedMessages().isEmpty());
    }

    @Test
    void givesTheReaderTheCardPrivatelyWhenTheRollStreamIsOpen() {
        guild.sseEnabled = true;
        BotHookAction action = mock(BotHookAction.class);
        when(action.setEphemeral(anyBoolean())).thenReturn(action);
        BotHook hook = mock(BotHook.class);
        when(hook.sendMessageEmbeds(any(MessageEmbed.class))).thenReturn(action);
        TestBotButtonInteraction click = new TestBotButtonInteraction("sheet:deathsave:Actor.a1", "u1", "g1", false) {
            @Override
            public BotHook getHook() { return hook; }
        };

        commands.handleButton(click);

        verify(hook, times(1)).sendMessageEmbeds(any(MessageEmbed.class));
        verify(action, atLeastOnce()).setEphemeral(true);
        verify(action, never()).setEphemeral(false);
        verify(action).queue();
        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void postsTheCardItselfWhenNoRollStreamIsOpen() {
        guild.sseEnabled = false;
        TestBotButtonInteraction click = new TestBotButtonInteraction("sheet:deathsave:Actor.a1", "u1", "g1", false);

        commands.handleButton(click);

        verify(channel, times(1)).sendMessageEmbeds(any(MessageEmbed.class));
        assertTrue(click.getCapturedEmbeds().isEmpty());
    }

    @Test
    void givesASelectCheckAsAPublicCardWhenTheServerHasNoRollChannel() {
        guild.rollChannelId = null;
        FlagHook hook = new FlagHook();
        TestBotSelectInteraction select = new TestBotSelectInteraction("sheet:check:Actor.a1", List.of("str"), "u1", "g1", false) {
            @Override
            public BotHook getHook() { return hook; }
        };

        commands.handleSelect(select);

        assertEquals(List.of(false), hook.flags);
        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void givesAButtonRollAsAPublicCardWhenTheServerHasNoRollChannel() {
        guild.rollChannelId = null;
        FlagHook hook = new FlagHook();
        TestBotButtonInteraction click = new TestBotButtonInteraction("sheet:deathsave:Actor.a1", "u1", "g1", false) {
            @Override
            public BotHook getHook() { return hook; }
        };

        commands.handleButton(click);

        assertEquals(List.of(false), hook.flags);
        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void defersACommandRollInPublicOnlyWhenTheServerHasNoRollChannel() {
        guild.rollChannelId = null;

        assertEquals(Boolean.FALSE, runCommand(SheetHub.DEATH_SAVE).getDeferredEphemeral());
        assertEquals(Boolean.TRUE, runCommand(SheetHub.SHORT_REST).getDeferredEphemeral());

        guild.rollChannelId = "123";
        assertEquals(Boolean.TRUE, runCommand(SheetHub.DEATH_SAVE).getDeferredEphemeral());
    }

    private TestBotInteraction runCommand(String actionId) {
        SheetHub hub = new SheetHub();
        hub.guildCtx = mock(GuildContextService.class);
        when(hub.guildCtx.resolve(any())).thenReturn(Optional.of(guild));
        hub.activeActors = mock(ActiveActorService.class);
        when(hub.activeActors.uuid(guild, "u1")).thenReturn("Actor.a1");
        hub.characterSheet = commands;
        hub.botService = commands.botService;
        TestBotInteraction command = new TestBotInteraction("do", "u1", "g1", false, Map.of());

        hub.runLocal(command, actionId);
        return command;
    }
}
