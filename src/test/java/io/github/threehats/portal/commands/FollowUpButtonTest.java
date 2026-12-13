package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityEntry;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.capability.CapabilityExecutor;
import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.CapabilityRequest;
import io.github.threehats.portal.capability.OverlayDocument;
import io.github.threehats.portal.capability.ParamOverlay;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.MenuIds;
import io.github.threehats.portal.menu.MenuState;
import io.github.threehats.portal.menu.MenuStateCache;
import io.github.threehats.portal.menu.RegistryCatalog;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A follow-up button on an answer runs the named capability with a value of that answer. */
class FollowUpButtonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "100";
    private static final String SOURCE = "post_roll";
    private static final String TARGET = "get_rolls_request_rollRequestId";

    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(new OverlayDocument(Map.of(
            SOURCE, new CapabilityOverlay(SOURCE, MenuHub.ROLL, "Dice", "Roll dice", AccessLevel.PLAYER, null,
                    RenderKind.STATUS, Map.of("formula", ParamOverlay.text("formula")),
                    new CapabilityOverlay.FollowUp(TARGET, "id", "rollRequestId", "Status")),
            TARGET, new CapabilityOverlay(TARGET, MenuHub.PARTY, "Roll requests", "Read a roll request",
                    AccessLevel.GM, null, RenderKind.RAW,
                    Map.of("rollRequestId", ParamOverlay.text("rollRequestId")))), Map.of()));

    private final GuildConfig guild = new GuildConfig();
    private final MenuContext gm = new MenuContext("1", USER, "foundry-user", true, null, Set.of(), false);
    private final MenuContext player = new MenuContext("1", USER, "foundry-user", false, null, Set.of(), false);
    private HubNavigation hubs;
    private MenuStateCache cache;
    private CapabilityExecutor executor;
    private BotHook hook;

    @BeforeEach
    void setUp() throws Exception {
        hubs = new HubNavigation();
        cache = new MenuStateCache();
        executor = mock(CapabilityExecutor.class);
        hook = mock(BotHook.class, RETURNS_DEEP_STUBS);
        set("stateCache", cache);
        set("registry", REGISTRY);
        set("catalog", RegistryCatalog.of(REGISTRY, null, null));
        set("executor", executor);
        set("guildCtx", mock(GuildContextService.class));
    }

    private void set(String name, Object value) throws Exception {
        Field field = HubNavigation.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(hubs, value);
    }

    private static JsonNode answer(String json) throws Exception {
        return MAPPER.readTree(json);
    }

    private CapabilityEntry source() {
        return REGISTRY.find(SOURCE);
    }

    @Test
    @DisplayName("the answer gets a button that stores the second capability and the value")
    void answerGetsAButton() throws Exception {
        Optional<ActionRow> row = hubs.followUpRow(source(), answer("{\"id\":\"rollreq_1_abc\"}"), gm);

        assertTrue(row.isPresent());
        Button button = row.get().getButtons().get(0);
        assertEquals("Status", button.getLabel());
        String id = button.getCustomId();
        assertEquals(MenuIds.FOLLOW_UP, MenuIds.action(id));
        MenuState state = cache.recover(MenuIds.token(id), USER, "1").state();
        assertEquals(TARGET, state.capabilityId());
        assertEquals(Map.of("rollRequestId", "rollreq_1_abc"), state.params());
    }

    @Test
    @DisplayName("no button when the answer lacks the value or the reader cannot run the second capability")
    void noButtonWithoutValueOrAccess() throws Exception {
        assertTrue(hubs.followUpRow(source(), answer("{\"other\":1}"), gm).isEmpty());
        assertTrue(hubs.followUpRow(source(), answer("{\"id\":\"rollreq_1_abc\"}"), player).isEmpty(),
                "a player must not get a button for a GM read");
        assertTrue(hubs.followUpRow(REGISTRY.find(TARGET), answer("{\"id\":\"x\"}"), gm).isEmpty(),
                "an entry with no follow-up gets no button");
    }

    @Test
    @DisplayName("the button runs the second capability with the stored value")
    void buttonRunsTheCapability() throws Exception {
        when(executor.execute(any())).thenThrow(
                new CapabilityException(CapabilityException.Kind.RELAY_ERROR, "stop"));
        String id = hubs.followUpRow(source(), answer("{\"id\":\"rollreq_1_abc\"}"), gm)
                .orElseThrow().getButtons().get(0).getCustomId();

        hubs.followUp(id, hook, gm, guild);

        ArgumentCaptor<CapabilityRequest> request = ArgumentCaptor.forClass(CapabilityRequest.class);
        verify(executor).execute(request.capture());
        assertEquals(TARGET, request.getValue().capability().id());
        assertEquals("rollreq_1_abc", request.getValue().values().get("rollRequestId"));
    }

    @Test
    @DisplayName("the button runs nothing for a reader who lost access, or for an unknown token")
    void buttonChecksAccessAgain() throws Exception {
        String id = hubs.followUpRow(source(), answer("{\"id\":\"rollreq_1_abc\"}"), gm)
                .orElseThrow().getButtons().get(0).getCustomId();

        hubs.followUp(id, hook, player, guild);
        hubs.followUp(MenuIds.of(MenuIds.FOLLOW_UP, "~nothing00000"), hook, gm, guild);

        verify(executor, never()).execute(any());
    }

    @Test
    @DisplayName("the button of one guild runs nothing in a different guild")
    void buttonOfADifferentGuildRunsNothing() throws Exception {
        MenuContext elsewhere = new MenuContext("2", USER, "foundry-user", true, null, Set.of(), false);
        String id = hubs.followUpRow(source(), answer("{\"id\":\"rollreq_1_abc\"}"), gm)
                .orElseThrow().getButtons().get(0).getCustomId();

        hubs.followUp(id, hook, elsewhere, guild);

        verify(executor, never()).execute(any());
    }

    @Test
    @DisplayName("the button runs nothing for the token of a screen that is not a follow-up")
    void buttonRefusesAnotherScreenToken() throws Exception {
        MenuState form = MenuState.landing(MenuHub.PARTY)
                .toCapability(TARGET, null)
                .withParams(Map.of("rollRequestId", "rollreq_1_abc"));
        String token = cache.put(USER, "1", form);

        hubs.followUp(MenuIds.of(MenuIds.FOLLOW_UP, token), hook, gm, guild);

        verify(executor, never()).execute(any());
    }

    @Test
    @DisplayName("a copy of a follow-up state with other values is not a follow-up")
    void copyClearsTheFollowUpMark() {
        MenuState followUp = MenuState.landing(MenuHub.PARTY)
                .toCapability(TARGET, null)
                .withParams(Map.of("rollRequestId", "rollreq_1_abc"))
                .asFollowUp();

        assertTrue(followUp.followUp());
        assertFalse(followUp.withParams(Map.of("rollRequestId", "other")).followUp());
        assertFalse(followUp.withParam("rollRequestId", "other").followUp());
        assertFalse(followUp.withFormStep(1).followUp());
    }
}
