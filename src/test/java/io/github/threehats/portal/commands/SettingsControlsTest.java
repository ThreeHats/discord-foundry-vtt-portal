package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The {@code /settings} controls test Manage Server, then call {@link SetupCommands} with the
 * typed values of the component.
 */
class SettingsControlsTest {

    private static final String GUILD = "900";
    private static final String ADMIN = "111111111111111111";
    private static final String CHANNEL = "700000000000000000";

    private SetupCommands setup;
    private SettingsHub hub;

    @BeforeEach
    void setUp() throws Exception {
        setup = mock(SetupCommands.class);
        when(setup.setChannel(any(), any(), any())).thenReturn(EmbedFactory.success("Set", "set"));
        GuildContextService guildCtx = new GuildContextService();
        set(guildCtx, "guildConfigRepo", mock(GuildConfigRepository.class));
        hub = new SettingsHub();
        set(hub, "guildCtx", guildCtx);
        set(hub, "setup", setup);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void aChannelSelectStoresTheChannelOfItsKind() {
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            SettingsHub.CHANNEL + ChannelKind.SCENE.key, List.of(CHANNEL), ADMIN, GUILD, true);

        hub.handleSelect(select);

        verify(setup).setChannel(GUILD, ChannelKind.SCENE, CHANNEL);
        assertEquals("Set", select.getCapturedEmbeds().get(0).getTitle());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ChannelKind.class)
    void aChannelSelectListsOnlyTextAndAnnouncementChannels(ChannelKind kind) {
        assertEquals(java.util.EnumSet.of(net.dv8tion.jda.api.entities.channel.ChannelType.TEXT,
                net.dv8tion.jda.api.entities.channel.ChannelType.NEWS),
            SettingsHub.channelSelect(kind).getChannelTypes());
        assertEquals(SettingsHub.CHANNEL + kind.key, SettingsHub.channelSelect(kind).getCustomId());
    }

    @Test
    void aMemberWhoseRoleTheBotCannotReadIsNotToldToBeAGm() throws Exception {
        GuildContextService guildCtx = mock(GuildContextService.class);
        set(hub, "guildCtx", guildCtx);
        BotInteraction unknown = mock(BotInteraction.class);
        when(unknown.getGuild()).thenReturn(() -> GUILD);
        when(guildCtx.foundryRoleUnknown(unknown)).thenReturn(true);
        BotInteraction player = mock(BotInteraction.class);
        when(player.getGuild()).thenReturn(() -> GUILD);

        hub.showPanel(unknown);
        hub.showPanel(player);

        verify(unknown).replyPrivately(EmbedFactory.error("Role not known", Texts.roleUnknown(null)));
        verify(player).replyPrivately(EmbedFactory.error("Not allowed",
            "Only a server admin or a Foundry GM can open `/settings`."));
    }

    @Test
    void aChannelSelectNeedsManageServer() {
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            SettingsHub.CHANNEL + ChannelKind.ROLL.key, List.of(CHANNEL), ADMIN, GUILD, false);

        hub.handleSelect(select);

        verifyNoInteractions(setup);
        assertTrue(select.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).anyMatch(m -> m.contains("Manage Server")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"half", "-1", "150"})
    void anHpAlertOutsideTheRangeChangesNothing(String percent) {
        TestBotModalInteraction modal = new TestBotModalInteraction(
            SettingsHub.HP_ALERT, Map.of("percent", percent), ADMIN, GUILD, true);

        hub.handleModal(modal);

        verify(setup, never()).setHpAlert(any(), anyInt());
        assertEquals("The percent needs a whole number from 0 to 100.",
            modal.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void anHpAlertSendsTheNumber() {
        when(setup.setHpAlert(GUILD, 40)).thenReturn(EmbedFactory.success("HP alert set", "40"));
        TestBotModalInteraction modal = new TestBotModalInteraction(
            SettingsHub.HP_ALERT, Map.of("percent", "40"), ADMIN, GUILD, true);

        hub.handleModal(modal);

        verify(setup).setHpAlert(GUILD, 40);
    }

    /** Each control of the panel that is a bot setting. */
    static Stream<String> adminControls() {
        return SettingsHub.ACTIONS.stream()
            .filter(action -> action.access() == AccessLevel.ADMIN)
            .map(action -> action.id());
    }

    @Test
    void thePanelHasSixAdminControls() {
        assertEquals(6, adminControls().count());
    }

    @ParameterizedTest
    @MethodSource("adminControls")
    void anAdminButtonNeedsManageServer(String control) {
        TestBotButtonInteraction button = new TestBotButtonInteraction(control, ADMIN, GUILD, false);

        hub.handleButton(button);

        verifyNoInteractions(setup);
        assertNull(button.getCapturedModal());
        assertEquals(1, button.getCapturedEmbeds().size());
        assertTrue(button.getCapturedEmbeds().get(0).getDescription().contains("Manage Server"));
    }

    @Test
    void theRelayUrlFieldTakesNoMoreThanTheColumnHolds() throws Exception {
        io.github.threehats.portal.config.BotConfig config = mock(io.github.threehats.portal.config.BotConfig.class);
        when(config.defaultRelayUrl()).thenReturn("https://foundryrestapi.com");
        set(hub, "botConfig", config);
        TestBotButtonInteraction button = new TestBotButtonInteraction(SettingsHub.CONNECT, ADMIN, GUILD, true);

        hub.handleButton(button);

        net.dv8tion.jda.api.components.label.Label label = (net.dv8tion.jda.api.components.label.Label)
            button.getCapturedModal().getComponents().get(0);
        net.dv8tion.jda.api.components.textinput.TextInput url =
            (net.dv8tion.jda.api.components.textinput.TextInput) label.getChild();
        assertEquals(512, url.getMaxLength());
        assertEquals("https://foundryrestapi.com", url.getValue());
    }

    @Test
    void theConnectModalSendsTheUrlAndTheNameOfTheMember() {
        TestBotModalInteraction modal = new TestBotModalInteraction(
            SettingsHub.CONNECT, Map.of("url", "https://relay.example.com"), ADMIN, GUILD, true);

        hub.handleModal(modal);

        verify(setup).connect(org.mockito.ArgumentMatchers.eq(GUILD), org.mockito.ArgumentMatchers.eq(ADMIN),
            org.mockito.ArgumentMatchers.eq(ADMIN), org.mockito.ArgumentMatchers.eq("https://relay.example.com"), any());
    }

    @Test
    void theConnectModalNeedsManageServer() {
        TestBotModalInteraction modal = new TestBotModalInteraction(
            SettingsHub.CONNECT, Map.of("url", "https://relay.example.com"), ADMIN, GUILD, false);

        hub.handleModal(modal);

        verifyNoInteractions(setup);
        assertEquals(1, modal.getCapturedEmbeds().size());
        assertTrue(modal.getCapturedEmbeds().get(0).getDescription().contains("Manage Server"));
    }

    @Test
    void theHpAlertModalNeedsManageServer() {
        TestBotModalInteraction modal = new TestBotModalInteraction(
            SettingsHub.HP_ALERT, Map.of("percent", "40"), ADMIN, GUILD, false);

        hub.handleModal(modal);

        verifyNoInteractions(setup);
        assertEquals(1, modal.getCapturedEmbeds().size());
        assertTrue(modal.getCapturedEmbeds().get(0).getDescription().contains("Manage Server"));
    }
}
