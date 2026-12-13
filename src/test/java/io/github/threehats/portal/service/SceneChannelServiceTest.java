package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.FoundrySceneClient;
import okhttp3.Headers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that the scene channel shows the vision of the party, or no image. */
class SceneChannelServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USERS = "{\"data\":["
        + "{\"id\":\"gm\",\"role\":4},"
        + "{\"id\":\"assistant\",\"role\":3},"
        + "{\"id\":\"player\",\"role\":1},"
        + "{\"id\":\"trusted\",\"role\":2}]}";

    private FoundryRelayClient relay;
    private SceneChannelService service;
    private GuildConfig guild;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        FoundryCoreClient core = new FoundryCoreClient();
        set(core, "client", relay);
        FoundrySceneClient sceneClient = new FoundrySceneClient();
        set(sceneClient, "client", relay);
        service = new SceneChannelService();
        set(service, "coreClient", core);
        set(service, "sceneClient", sceneClient);
        guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";

        when(relay.getWithoutWorld(any(), eq("/key"))).thenReturn(MAPPER.readTree("{\"kind\":\"scoped\",\"userBinding\":null}"));
        when(relay.get(any(), eq("/users"), any())).thenReturn(MAPPER.readTree(USERS));
        ownedActors("player", "actorP");
        ownedActors("trusted", "actorT");
        ownedActors("gm", "actorGm");
        ownedActors("assistant", "actorA");
        when(relay.getRaw(any(), eq("/scene/image"), any())).thenReturn(raw(new byte[] {7}, false));
    }

    private static FoundryRelayClient.RawAnswer raw(byte[] bytes, boolean offscreen) {
        Headers headers = offscreen ? Headers.of("X-Image-Offscreen", "true") : Headers.of();
        return new FoundryRelayClient.RawAnswer(bytes, headers);
    }

    @Test
    void anOffscreenRenderIsMarkedAndItsCaptionSaysSo() throws Exception {
        scene("[{\"_id\":\"t1\",\"actorId\":\"actorP\"}]");
        when(relay.getRaw(any(), eq("/scene/image"), any())).thenReturn(raw(new byte[] {7}, true));

        FoundrySceneClient.SceneImage image = service.partyImage(guild, "scene1");

        assertTrue(image.offscreen());
        assertEquals("Scene: **Cave**\n-# " + Texts.OFFSCREEN_SCENE, SceneChannelService.caption("Cave", image));
    }

    @Test
    void aNormalRenderHasOnlyTheSceneName() throws Exception {
        scene("[{\"_id\":\"t1\",\"actorId\":\"actorP\"}]");

        FoundrySceneClient.SceneImage image = service.partyImage(guild, "scene1");

        assertFalse(image.offscreen());
        assertEquals("Scene: **Cave**", SceneChannelService.caption("Cave", image));
        assertEquals("Scene: **Cave**", SceneChannelService.caption("Cave", null));
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void ownedActors(String userId, String actorId) throws Exception {
        when(relay.get(any(), eq("/search"), argThat(p -> p != null && userId.equals(p.get("ownedByUserId")))))
            .thenReturn(MAPPER.readTree("{\"results\":[{\"id\":\"" + actorId + "\",\"uuid\":\"Actor." + actorId + "\"}]}"));
    }

    private void scene(String tokensJson) throws Exception {
        when(relay.get(any(), eq("/scene"), eq(Map.of("sceneId", "scene1"))))
            .thenReturn(MAPPER.readTree("{\"data\":{\"_id\":\"scene1\",\"tokens\":" + tokensJson + "}}"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theImageSelectsOnlyTheTokensThatPlayersOwn() throws Exception {
        scene("[{\"_id\":\"t1\",\"actorId\":\"actorP\"},{\"_id\":\"t2\",\"actorId\":\"actorGm\"},"
            + "{\"_id\":\"t3\",\"actorId\":\"actorT\"},{\"_id\":\"t4\",\"actorId\":\"actorA\"},"
            + "{\"_id\":\"t5\",\"actorId\":\"monster\"}]");

        assertArrayEquals(new byte[] {7}, service.partyImage(guild, "scene1").bytes());

        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(relay).getRaw(any(), eq("/scene/image"), params.capture());
        assertEquals("t1,t3", params.getValue().get("tokens"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theImageCallNamesTheSceneThatTheTokensComeFrom() throws Exception {
        scene("[{\"_id\":\"t1\",\"actorId\":\"actorP\"}]");

        service.partyImage(guild, "scene1");

        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(relay).getRaw(any(), eq("/scene/image"), params.capture());
        assertEquals("scene1", params.getValue().get("sceneId"));
        assertNull(params.getValue().get("active"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void withNoSceneIdBothCallsUseTheActiveScene() throws Exception {
        when(relay.get(any(), eq("/scene"), eq(Map.of("active", "true"))))
            .thenReturn(MAPPER.readTree("{\"data\":{\"_id\":\"scene1\",\"tokens\":[{\"_id\":\"t1\",\"actorId\":\"actorP\"}]}}"));

        assertArrayEquals(new byte[] {7}, service.partyImage(guild, null).bytes());

        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(relay).getRaw(any(), eq("/scene/image"), params.capture());
        assertEquals("true", params.getValue().get("active"));
        assertNull(params.getValue().get("sceneId"));
    }

    @Test
    void theOwnerSearchAsksForTheMaximumLimit() throws Exception {
        scene("[{\"_id\":\"t1\",\"actorId\":\"actorP\"}]");

        service.partyImage(guild, "scene1");

        verify(relay).get(any(), eq("/search"),
            argThat(p -> p != null && "player".equals(p.get("ownedByUserId")) && "500".equals(p.get("limit"))));
    }

    @Test
    void aSceneWithNoPlayerTokenMakesNoImageCall() throws Exception {
        scene("[{\"_id\":\"t2\",\"actorId\":\"actorGm\"},{\"_id\":\"t5\",\"actorId\":\"monster\"}]");

        assertNull(service.partyImage(guild, "scene1"));

        verify(relay, never()).getRaw(any(), any(), any());
    }

    @Test
    void aKeyWithAUserBindingMakesNoImageCall() throws Exception {
        when(relay.getWithoutWorld(any(), eq("/key")))
            .thenReturn(MAPPER.readTree("{\"kind\":\"scoped\",\"userBinding\":{\"userId\":\"player\",\"perClient\":null}}"));
        scene("[{\"_id\":\"t1\",\"actorId\":\"actorP\"}]");

        assertNull(service.partyImage(guild, "scene1"));

        verify(relay, never()).getRaw(any(), any(), any());
        verify(relay, never()).get(any(), eq("/scene"), any());
    }

    @Test
    void aFailedReadGivesNoImageAndNoError() throws Exception {
        when(relay.getWithoutWorld(any(), eq("/key"))).thenThrow(new RuntimeException("relay down"));

        assertNull(service.partyImage(guild, "scene1"));

        verify(relay, never()).getRaw(any(), any(), any());
    }

    @Test
    void aSecondSceneInsideAMinuteReadsTheKeyAndTheUsersOnce() throws Exception {
        scene("[{\"_id\":\"t1\",\"actorId\":\"actorP\"}]");

        service.partyImage(guild, "scene1");
        service.partyImage(guild, "scene1");

        verify(relay, times(1)).getWithoutWorld(any(), eq("/key"));
        verify(relay, times(1)).get(any(), eq("/users"), any());
    }

    /**
     * A transaction holds a connection of the pool until the method returns, and this method
     * waits for the relay. The request context gives each read a connection for its own time.
     */
    @Test
    void theRelayCallsRunWithNoDatabaseTransaction() throws Exception {
        java.lang.reflect.Method method = SceneChannelService.class.getMethod("onSceneActivated", GuildConfig.class, String.class, String.class);

        assertNull(method.getAnnotation(jakarta.transaction.Transactional.class));
        assertNull(SceneChannelService.class.getAnnotation(jakarta.transaction.Transactional.class));
        assertNotNull(method.getAnnotation(jakarta.enterprise.context.control.ActivateRequestContext.class));
    }
}
