package io.github.threehats.portal.bot;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.commands.DoCommand;
import io.github.threehats.portal.commands.HelpCommands;
import io.github.threehats.portal.commands.HubNavigation;
import io.github.threehats.portal.commands.LinkCommand;
import io.github.threehats.portal.commands.SettingsHub;
import io.github.threehats.portal.commands.SheetHub;
import io.github.threehats.portal.commands.SwitchWorldCommand;
import io.github.threehats.portal.persistence.InteractionWorld;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.LinkMethod;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.FoundryRoleCache;
import io.github.threehats.portal.service.GuildContextService;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The access gate also applies to the destination world after a personal switch. */
class SlashCommandRouterGateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";
    private static final String FOUNDRY_USER = "FoundryUser00001";

    private SlashCommandRouter router;
    private final Map<Class<?>, Object> handlers = new HashMap<>();
    private FoundryRelayClient relay;
    private UserMappingRepository links;
    private GuildConfigRepository guilds;
    private GuildConfig guild;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        links = mock(UserMappingRepository.class);
        guilds = mock(GuildConfigRepository.class);
        guild = new GuildConfig();
        guild.guildId = GUILD;
        guild.clientId = "client-a";
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        when(links.findVerified(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        FoundryCoreClient core = new FoundryCoreClient();
        set(core, "client", relay);
        FoundryRoleCache roles = new FoundryRoleCache();
        set(roles, "core", core);
        set(roles, "executor", (Executor) Runnable::run);
        GuildContextService guildCtx = new GuildContextService();
        set(guildCtx, "guildConfigRepo", guilds);
        set(guildCtx, "userMappings", links);
        set(guildCtx, "roles", roles);

        router = new SlashCommandRouter();
        for (Field field : SlashCommandRouter.class.getDeclaredFields()) {
            if (!field.isAnnotationPresent(Inject.class)) continue;
            Object value = field.getType() == GuildContextService.class ? guildCtx
                : field.getType() == GuildConfigRepository.class ? guilds
                : mock(field.getType());
            handlers.put(field.getType(), value);
            field.setAccessible(true);
            field.set(router, value);
        }
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @SuppressWarnings("unchecked")
    private <T> T handler(Class<T> type) {
        return (T) handlers.get(type);
    }

    private static TestBotInteraction command(String name, boolean serverAdmin) {
        return new TestBotInteraction(name, USER, GUILD, serverAdmin, Map.of());
    }

    private void linkWithRole(int role, String linkedBy) throws Exception {
        UserMapping mapping = new UserMapping();
        mapping.guildId = GUILD;
        mapping.clientId = "client-a";
        mapping.discordUserId = USER;
        mapping.foundryUserId = FOUNDRY_USER;
        mapping.verifiedAt = LocalDateTime.now();
        mapping.method = linkedBy == null ? LinkMethod.CODE : LinkMethod.GM;
        mapping.linkedBy = linkedBy;
        when(links.findVerified(GUILD, "client-a", USER)).thenReturn(Optional.of(mapping));
        when(relay.get(any(), eq("/user"), any(), any())).thenReturn(
            MAPPER.readTree("{\"data\":{\"_id\":\"" + FOUNDRY_USER + "\",\"role\":" + role + "}}"));
    }

    @Test
    void anUnexpectedErrorGivesGenericTextWithAnErrorId() {
        doThrow(new NullPointerException("guild.relayUrl is null")).when(handler(HelpCommands.class)).handle(any());
        TestBotInteraction event = command("help", false);
        router.route(event);

        assertEquals(1, event.getCapturedEmbeds().size());
        assertEquals("Command failed", event.getCapturedEmbeds().get(0).getTitle());
        String message = event.getCapturedEmbeds().get(0).getDescription();
        assertTrue(message.matches("An unexpected error occurred\\. Error ID: `[0-9a-f]{8}`\\."), message);
        assertFalse(message.contains("relayUrl"), message);
    }

    /** Discord drops a hook message of an interaction that has no first answer, thus the card is that answer. */
    @Test
    void aComponentErrorBeforeTheFirstAnswerIsTheFirstAnswer() throws Exception {
        linkWithRole(1, null);
        doThrow(new IllegalStateException("boom")).when(handler(HubNavigation.class)).button(any());
        doThrow(new IllegalStateException("boom")).when(handler(HubNavigation.class)).select(any());
        doThrow(new IllegalStateException("boom")).when(handler(HubNavigation.class)).modal(any());

        TestBotButtonInteraction button = new TestBotButtonInteraction("menu:run:abc", USER, GUILD, false);
        router.routeButton(button);
        TestBotSelectInteraction select = new TestBotSelectInteraction("menu:pick:abc", List.of("a"), USER, GUILD, false);
        router.routeSelect(select);
        TestBotModalInteraction modal = new TestBotModalInteraction("menu:form:abc", Map.of(), USER, GUILD, false);
        router.routeModal(modal);

        assertEquals("reply", button.getFirstAnswer());
        assertEquals("reply", select.getFirstAnswer());
        assertEquals("reply", modal.getFirstAnswer());
        for (List<MessageEmbed> cards : List.of(button.getCapturedEmbeds(), select.getCapturedEmbeds(),
                modal.getCapturedEmbeds())) {
            assertEquals(1, cards.size());
            assertEquals("Action failed", cards.get(0).getTitle());
            assertTrue(cards.get(0).getDescription().contains("Error ID"), cards.get(0).getDescription());
        }
    }

    @Test
    void aComponentErrorAfterTheFirstAnswerGoesThroughTheHook() throws Exception {
        linkWithRole(1, null);
        TestBotButtonInteraction button = new TestBotButtonInteraction("menu:run:abc", USER, GUILD, false);
        org.mockito.Mockito.doAnswer(inv -> {
            button.deferEdit();
            throw new IllegalStateException("boom");
        }).when(handler(HubNavigation.class)).button(any());
        router.routeButton(button);

        assertEquals("deferEdit", button.getFirstAnswer());
        assertEquals(1, button.getCapturedEmbeds().size());
        assertEquals("Action failed", button.getCapturedEmbeds().get(0).getTitle());
    }

    @Test
    void aMemberCanSwitchBeforeLinkingButStillNeedsALinkToOpenASheet() {
        router.route(command("switch-world", false));
        verify(handler(SwitchWorldCommand.class)).show(any());
        var select = new TestBotSelectInteraction(SwitchWorldCommand.PICK + GUILD + ":" + USER,
            List.of("value"), USER, GUILD, false);
        router.routeSelect(select);
        verify(handler(SwitchWorldCommand.class)).pick(select);
        router.route(command("sheet", false));
        verifyNoInteractions(handler(SheetHub.class), relay);
    }

    @Test
    void aControlFromBeforeTheSwitchCannotEditTheNewCharacter() {
        when(handler(InteractionWorld.class).begin(GUILD, USER, 0)).thenReturn(true);
        var select = new TestBotSelectInteraction("sheet:actor", List.of("Actor.same"), USER, GUILD, false);
        router.routeSelect(select);
        assertEquals("World changed", select.getCapturedEmbeds().getFirst().getTitle());
        verifyNoInteractions(handler(SheetHub.class), links, relay);
    }

    @Test
    void anUnlinkedUserCanOpenLinkAndHelp() {
        router.route(command("link", false));
        router.route(command("help", false));
        verify(handler(LinkCommand.class)).handle(any());
        verify(handler(HelpCommands.class)).handle(any());

        // /settings passes the gate. Its panel refuses a member who is not an admin or a GM.
        for (String name : List.of("sheet", "encounter", "party", "world", "chat",
                "do", "roll")) {
            TestBotInteraction event = command(name, false);
            router.route(event);
            assertEquals(List.of(EmbedFactory.error("No link", Texts.NO_LINK)), event.getCapturedEmbeds(),
                "/" + name + " gave no private refusal");
        }
        verifyNoInteractions(handler(SheetHub.class), handler(DoCommand.class));
        router.route(command("settings", false));
        verify(handler(SettingsHub.class)).showPanel(any());
        verifyNoInteractions(relay);
    }

    @Test
    void aServerWithNoRelayNamesTheRelayStep() {
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.empty());
        TestBotInteraction event = command("sheet", false);
        router.route(event);

        assertEquals(List.of(EmbedFactory.error("No relay", Texts.NO_RELAY)), event.getCapturedEmbeds());
        verifyNoInteractions(handler(SheetHub.class), relay);
    }

    @Test
    void aServerWithNoWorldNamesTheWorldStep() {
        guild.clientId = null;
        TestBotInteraction event = command("sheet", false);
        router.route(event);

        assertEquals(List.of(EmbedFactory.error("No world", Texts.NO_WORLD)), event.getCapturedEmbeds());
        verifyNoInteractions(handler(SheetHub.class), relay);
    }

    @Test
    void anUnlinkedUserGetsNoControl() {
        TestBotButtonInteraction button = new TestBotButtonInteraction("encounter:next", USER, GUILD, false);
        router.routeButton(button);
        router.routeButton(new TestBotButtonInteraction("menu:run:abc", USER, GUILD, false));
        router.routeSelect(new TestBotSelectInteraction("sheet:sec:x", List.of("a"), USER, GUILD, false));
        router.routeModal(new TestBotModalInteraction("chat:send", Map.of("message", "hi"), USER, GUILD, false));

        assertTrue(button.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).anyMatch(m -> m.contains("/link")));
        verifyNoInteractions(handler(HubNavigation.class), handler(SheetHub.class));
        verifyNoInteractions(relay);
    }

    /**
     * A user can lose the link between the open and the submit of a form. Discord takes an edit
     * answer only for a form that a component opened, thus the refusal of a command form is a reply.
     */
    @Test
    void theRefusalOfAModalUsesTheAnswerThatDiscordTakesForIt() {
        Map<String, String> firstAnswerOf = new java.util.LinkedHashMap<>();
        for (String id : List.of("chat:send", "menu:form:abc", "chat:send!cmd", "menu:cform:abc")) {
            TestBotModalInteraction modal = new TestBotModalInteraction(id, Map.of(), USER, GUILD, false);
            router.routeModal(modal);
            firstAnswerOf.put(id, modal.getFirstAnswer());
            assertTrue(modal.getCapturedEmbeds().get(0).getDescription().contains("/link"), id);
        }

        assertEquals(Map.of("chat:send", "deferEdit", "menu:form:abc", "deferEdit",
            "chat:send!cmd", "deferReply", "menu:cform:abc", "deferReply"), firstAnswerOf);
        verifyNoInteractions(handler(HubNavigation.class));
    }

    @Test
    void anUnlinkedUserGetsNoAutocomplete() {
        assertEquals(List.of(), router.autocomplete("do", HubNavigation.ACTION_OPTION, "", GUILD, USER, false));
        assertEquals(List.of(), router.autocomplete("sheet", HubNavigation.ACTION_OPTION, "", GUILD, USER, false));
        assertEquals(List.of(), router.autocomplete("settings", HubNavigation.ACTION_OPTION, "", GUILD, USER, false));
        router.autocomplete("link", LinkCommand.USER_OPTION, "", GUILD, USER, false);

        verify(handler(LinkCommand.class)).suggest(GUILD, "");
        verifyNoInteractions(handler(DoCommand.class), handler(HubNavigation.class));
        verifyNoInteractions(relay);
    }

    @Test
    void aServerAdminWithNoLinkOpensOnlySettings() {
        router.route(command("settings", true));
        router.routeButton(new TestBotButtonInteraction("settings:connect", USER, GUILD, true));
        router.autocomplete("settings", HubNavigation.ACTION_OPTION, "", GUILD, USER, true);
        TestBotInteraction sheet = command("sheet", true);
        router.route(sheet);

        verify(handler(SettingsHub.class)).showPanel(any());
        verify(handler(SettingsHub.class)).handleButton(any());
        verify(handler(HubNavigation.class)).suggest(eq(MenuHub.SETTINGS), eq(GUILD), eq(USER), eq(true), anyString());
        verifyNoInteractions(handler(SheetHub.class));
        assertEquals(List.of(), router.autocomplete("do", HubNavigation.ACTION_OPTION, "", GUILD, USER, true));
        verifyNoInteractions(relay);
    }

    @Test
    void aGmLinkThatIsNoLongerValidCanStillBeRemoved() throws Exception {
        linkWithRole(4, "222222222222222222");
        TestBotButtonInteraction remove = new TestBotButtonInteraction(LinkCommand.REMOVE, USER, GUILD, false);
        router.routeButton(remove);

        verify(handler(LinkCommand.class)).handleButton(remove);
        assertTrue(remove.getCapturedEmbeds().isEmpty());
    }

    @Test
    void aLinkedUserPasses() throws Exception {
        linkWithRole(1, null);
        router.route(command("sheet", false));

        verify(handler(SheetHub.class)).showSheet(any(BotInteraction.class));
    }

    @Test
    void aGmLinkToAUserThatIsNowAGmIsRefused() throws Exception {
        linkWithRole(4, "222222222222222222");
        TestBotInteraction event = command("sheet", false);
        router.route(event);

        verifyNoInteractions(handler(SheetHub.class));
        assertTrue(event.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).anyMatch(m -> m.contains("link again")));
        assertEquals(List.of(), router.autocomplete("do", HubNavigation.ACTION_OPTION, "", GUILD, USER, false));
    }
}
