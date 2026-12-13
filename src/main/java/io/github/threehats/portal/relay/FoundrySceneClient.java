package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Map;

/** Calls the scene endpoints of the relay: one scene and the scene image. */
@ApplicationScoped
public class FoundrySceneClient {

    @Inject
    FoundryRelayClient client;

    /** One scene with its tokens, or the active scene when {@code sceneId} is null. */
    public JsonNode getScene(GuildConfig guild, String sceneId) {
        return FoundryRelayClient.unwrap(client.get(guild, "/scene", sceneParams(sceneId)));
    }

    /** The parameters that name one scene, or the active scene when {@code sceneId} is null. */
    public static Map<String, String> sceneParams(String sceneId) {
        return sceneId == null || sceneId.isBlank()
            ? Map.of("active", "true")
            : Map.of("sceneId", sceneId);
    }

    /**
     * One scene render.
     *
     * @param bytes     the image
     * @param offscreen true when the GM client did not show the scene. Such a render has
     *                  only the background, the foreground and the tiles: no tokens, lighting
     *                  or fog. The relay sets the header {@code X-Image-Offscreen}.
     */
    public record SceneImage(byte[] bytes, boolean offscreen) {}

    public SceneImage getSceneImage(GuildConfig guild, Map<String, String> params) {
        FoundryRelayClient.RawAnswer answer = client.getRaw(guild, "/scene/image", params);
        return new SceneImage(answer.bytes(), "true".equalsIgnoreCase(answer.headers().get("X-Image-Offscreen")));
    }
}
