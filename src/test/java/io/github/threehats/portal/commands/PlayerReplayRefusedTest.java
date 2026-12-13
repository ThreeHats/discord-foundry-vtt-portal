package io.github.threehats.portal.commands;

import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A player who sends the id of a GM control gets a refusal, and the world gets no call.
 *
 * <p>The panels hide the GM controls from a player. That is not the boundary, because Discord
 * sends a component id and a modal id back from the client. Each test here is for one GM test
 * of the encounter, chat and Scene from map controls, with a role answer of "not a GM".
 */
class PlayerReplayRefusedTest {

    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";

    private final GuildConfig guild = new GuildConfig();
    private GuildContextService guildCtx;
    private FoundryEncounterClient encounters;
    private FoundryCoreClient core;
    private HubNavigation hubs;

    @BeforeEach
    void setUp() {
        guild.guildId = GUILD;
        guild.clientId = "client-a";
        guildCtx = mock(GuildContextService.class);
        when(guildCtx.resolve(any(BotInteraction.class))).thenReturn(Optional.of(guild));
        when(guildCtx.requireFoundryGm(any(BotInteraction.class))).thenReturn(false);
        when(guildCtx.requireFoundryGm(any(BotInteraction.class), anyString())).thenReturn(false);
        encounters = mock(FoundryEncounterClient.class);
        core = mock(FoundryCoreClient.class);
        hubs = mock(HubNavigation.class);
    }

    // -------------------------------------------------------------- encounter

    private EncounterCommands encounterPanel() throws Exception {
        EncounterCommands panel = new EncounterCommands();
        for (Map.Entry<String, Object> field : Map.of("guildCtx", guildCtx, "encounterClient", encounters,
                "links", mock(LinkLookup.class), "hubs", hubs, "coreClient", core,
                "feeds", mock(RelayPickerFeeds.class)).entrySet()) {
            Field target = EncounterCommands.class.getDeclaredField(field.getKey());
            target.setAccessible(true);
            target.set(panel, field.getValue());
        }
        return panel;
    }

    @Test
    void aTurnAStartAndAnEndOfAPlayerSendNoRelayCall() throws Exception {
        EncounterCommands panel = encounterPanel();

        for (String id : List.of("encounter:next:enc1", "encounter:back:enc1", "encounter:start:-",
                "encounter:startroll:-", "encounter:end:enc1", "encounter:end:enc1:yes")) {
            panel.handleEncounterButton(id, new TestBotButtonInteraction(id, USER, GUILD, false));
        }
        panel.runLocal(new TestBotInteraction("do", USER, GUILD, false, Map.of()), "encounter:next");

        verifyNoInteractions(encounters, hubs);
    }

    @Test
    void theCombatantActionOfAPlayerReadsNoEncounter() throws Exception {
        TestBotInteraction command = new TestBotInteraction("do", USER, GUILD, false, Map.of());

        encounterPanel().runLocal(command, "encounter:combatant");

        verifyNoInteractions(encounters);
        assertTrue(command.getCapturedV2Components().isEmpty());
    }

    @Test
    void aCombatantPickOfAPlayerOpensNoCard() throws Exception {
        TestBotSelectInteraction pick = new TestBotSelectInteraction(
            "encounter:cb:enc1", List.of("c-gob"), USER, GUILD, false);

        encounterPanel().handleCombatantSelect(pick);

        verifyNoInteractions(encounters, core);
        assertTrue(pick.getCapturedV2Components().isEmpty());
    }

    @Test
    void aCardButtonOfAPlayerChangesNothing() throws Exception {
        EncounterCommands panel = encounterPanel();

        for (String id : List.of("encounter:cb:reroll:enc1:c-gob", "encounter:cb:rm:enc1:c-gob",
                "encounter:cb:rm:enc1:c-gob:yes", "encounter:cb:card:enc1:c-gob")) {
            panel.handleEncounterButton(id, new TestBotButtonInteraction(id, USER, GUILD, false));
        }

        verifyNoInteractions(encounters, core, hubs);
    }

    @Test
    void aCardFormOfAPlayerChangesNothing() throws Exception {
        EncounterCommands panel = encounterPanel();

        panel.handleCardModal(new TestBotModalInteraction("encounter:form:init:enc1:c-gob",
            Map.of("initiative", "15"), USER, GUILD, false));
        panel.handleCardModal(new TestBotModalInteraction("encounter:form:dmg:enc1:c-gob",
            Map.of(HitPointChange.FIELD, "-7"), USER, GUILD, false));

        verifyNoInteractions(encounters, core, hubs);
    }

    // ------------------------------------------------------------------- chat

    private ChatHub chatHub() {
        ChatHub hub = new ChatHub();
        hub.guildCtx = guildCtx;
        hub.hubs = hubs;
        hub.chat = mock(ChatCommands.class);
        hub.guilds = mock(GuildConfigRepository.class);
        when(hub.guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        hub.links = mock(LinkLookup.class);
        return hub;
    }

    @Test
    void theAnnounceClickOfAPlayerOpensNoForm() {
        TestBotInteraction click = new TestBotInteraction("chat", USER, GUILD, false, Map.of());

        chatHub().runLocal(click, ChatHub.ANNOUNCE);

        assertNull(click.getCapturedModal());
        assertTrue(click.getCapturedComponents().isEmpty(), "no button that opens the form");
    }

    @Test
    void theAnnounceFormOfAPlayerSendsNoMessage() {
        ChatHub hub = chatHub();

        hub.handleModal(new TestBotModalInteraction(ChatHub.ANNOUNCE, Map.of("message", "Hear me"),
            USER, GUILD, false));

        verify(hub.chat, never()).announce(any(), any());
    }

    @Test
    void exportAndClearOfAPlayerDoNotReachTheMenuEngine() {
        ChatHub hub = chatHub();

        hub.runLocal(new TestBotInteraction("chat", USER, GUILD, false, Map.of()), ChatHub.EXPORT);
        hub.runLocal(new TestBotInteraction("chat", USER, GUILD, false, Map.of()), ChatHub.CLEAR);

        verify(hubs, never()).openCapability(any(), any(), any(), anyString());
    }

    // --------------------------------------------------------- scene from map

    private SceneFromMap sceneFromMap() {
        SceneFromMap control = new SceneFromMap();
        control.guildCtx = guildCtx;
        control.links = mock(LinkLookup.class);
        control.relay = mock(FoundryRelayClient.class);
        control.attachments = mock(AttachmentInput.class);
        return control;
    }

    @Test
    void theSceneFromMapClickOfAPlayerOpensNoForm() {
        TestBotInteraction click = new TestBotInteraction("world", USER, GUILD, false, Map.of());

        assertTrue(sceneFromMap().runLocal(click, SceneFromMap.CREATE));

        assertNull(click.getCapturedModal());
        assertTrue(click.getCapturedComponents().isEmpty(), "no button that opens the form");
    }

    @Test
    void theSceneFromMapFormOfAPlayerUploadsNothing() {
        SceneFromMap control = sceneFromMap();
        AttachmentInput.Attachment map = new AttachmentInput.Attachment(
            "https://cdn.discordapp.com/attachments/1/2/cave.png", "cave.png", "image/png", 2048);

        control.handleModal(new TestBotModalInteraction(SceneFromMap.CREATE,
            Map.of(SceneFromMap.NAME_FIELD, "Cave"), USER, GUILD, false)
            .withAttachments(Map.of(SceneFromMap.FILE_FIELD, List.of(map))));

        verifyNoInteractions(control.attachments, control.relay);
    }
}
