package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.CaptureHook;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.FoundrySceneClient;
import io.github.threehats.portal.service.FoundryRoleCache;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import okhttp3.Headers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that a scene render shows the vision of the reader, never of the GM. */
class SceneImageViewTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String WORLD = "client-a";
    private static final String CALLER = "111111111111111111";
    private static final String CALLER_FOUNDRY = "FoundryUser00001";

    private FoundryRelayClient relay;
    private UserMappingRepository mappings;
    private SceneCommands scenes;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        mappings = mock(UserMappingRepository.class);
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        GuildConfig guild = new GuildConfig();
        guild.guildId = GUILD;
        guild.clientId = WORLD;
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        when(mappings.findVerified(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(relay.getRaw(any(), eq("/scene/image"), any()))
            .thenReturn(new FoundryRelayClient.RawAnswer(new byte[] {1}, Headers.of()));

        FoundryCoreClient core = new FoundryCoreClient();
        set(core, "client", relay);
        FoundryRoleCache roles = new FoundryRoleCache();
        set(roles, "core", core);
        set(roles, "executor", (Executor) Runnable::run);
        GuildContextService guildCtx = new GuildContextService();
        set(guildCtx, "guildConfigRepo", guilds);
        set(guildCtx, "userMappings", mappings);
        set(guildCtx, "roles", roles);
        LinkLookup links = new LinkLookup();
        set(links, "guildCtx", guildCtx);
        FoundrySceneClient sceneClient = new FoundrySceneClient();
        set(sceneClient, "client", relay);

        scenes = new SceneCommands();
        set(scenes, "guildCtx", guildCtx);
        set(scenes, "links", links);
        set(scenes, "sceneClient", sceneClient);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void link(String discordUserId, String foundryUserId, int role) throws Exception {
        UserMapping mapping = new UserMapping();
        mapping.guildId = GUILD;
        mapping.clientId = WORLD;
        mapping.discordUserId = discordUserId;
        mapping.foundryUserId = foundryUserId;
        mapping.foundryRole = (short) role;
        mapping.verifiedAt = LocalDateTime.now();
        when(mappings.findVerified(GUILD, WORLD, discordUserId)).thenReturn(Optional.of(mapping));
        when(relay.get(any(), eq("/user"), eq(Map.of("id", foundryUserId)), any())).thenReturn(
            MAPPER.readTree("{\"data\":{\"_id\":\"" + foundryUserId + "\",\"role\":" + role + "}}"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> imageParams() {
        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(relay).getRaw(any(), eq("/scene/image"), params.capture());
        return params.getValue();
    }

    @Test
    void viewTheSceneSendsTheUserIdOfThePlayer() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 1);
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, false, Map.of());

        scenes.showScene(event, null);

        Map<String, String> params = imageParams();
        assertEquals(CALLER_FOUNDRY, params.get("userId"));
        assertFalse(params.containsKey("viewAsUserId"));
    }

    @Test
    void aGmGetsAPrivateReply() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 4);
        TestBotInteraction event = new TestBotInteraction("scene", CALLER, GUILD, true, Map.of());

        scenes.showScene(event, null);

        assertEquals(CALLER_FOUNDRY, imageParams().get("userId"));
        assertTrue(event.getDeferredEphemeral());
    }

    @Test
    void aPlayerViewAlsoGetsAPrivateReply() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 1);
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, false, Map.of());

        scenes.showScene(event, null);

        assertTrue(event.getDeferredEphemeral());
    }

    @Test
    void anUnlinkedUserGetsNoRender() throws Exception {
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, false, Map.of());

        scenes.showScene(event, null);

        verify(relay, never()).getRaw(any(), any(), any());
    }

    @Test
    void aChosenSceneTravelsWithTheUserIdOfTheReader() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 1);
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, false, Map.of());

        scenes.showScene(event, "Scene00000000001");

        assertEquals(Map.of("userId", CALLER_FOUNDRY, "sceneId", "Scene00000000001"), imageParams());
    }

    @Test
    void noChosenSceneRendersTheActiveScene() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 1);
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, false, Map.of());

        scenes.showScene(event, "");

        assertEquals(Map.of("userId", CALLER_FOUNDRY), imageParams());
    }

    @Test
    void anOffscreenRenderGetsACaption() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 4);
        when(relay.getRaw(any(), eq("/scene/image"), any())).thenReturn(
            new FoundryRelayClient.RawAnswer(new byte[] {1}, Headers.of("X-Image-Offscreen", "true")));
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, true, Map.of());

        scenes.showScene(event, "Scene00000000001");

        CaptureHook hook = (CaptureHook) event.getHook();
        assertEquals(1, hook.getCapturedFileNames().size());
        assertEquals(Texts.OFFSCREEN_SCENE, hook.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aNormalRenderHasNoCaption() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 4);
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, true, Map.of());

        scenes.showScene(event, null);

        CaptureHook hook = (CaptureHook) event.getHook();
        assertEquals(1, hook.getCapturedFileNames().size());
        assertTrue(hook.getCapturedEmbeds().isEmpty());
    }

    @Test
    void anImageAboveTheUploadLimitOfTheServerGivesATextAndNoFile() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 4);
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, true, Map.of());
        long limit = event.getHook().maxFileSize();
        when(relay.getRaw(any(), eq("/scene/image"), any())).thenReturn(
            new FoundryRelayClient.RawAnswer(new byte[(int) limit + 1], Headers.of()));

        scenes.showScene(event, null);

        CaptureHook hook = (CaptureHook) event.getHook();
        assertTrue(hook.getCapturedFileNames().isEmpty());
        assertEquals("The image of the scene is " + ((limit + 1) / 1024) + " kB. This server accepts "
            + (limit / 1024) + " kB.", hook.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void anImageAtTheUploadLimitOfTheServerIsSent() throws Exception {
        link(CALLER, CALLER_FOUNDRY, 4);
        TestBotInteraction event = new TestBotInteraction("world", CALLER, GUILD, true, Map.of());
        when(relay.getRaw(any(), eq("/scene/image"), any())).thenReturn(
            new FoundryRelayClient.RawAnswer(new byte[(int) event.getHook().maxFileSize()], Headers.of()));

        scenes.showScene(event, null);

        assertEquals(1, ((CaptureHook) event.getHook()).getCapturedFileNames().size());
    }
}
