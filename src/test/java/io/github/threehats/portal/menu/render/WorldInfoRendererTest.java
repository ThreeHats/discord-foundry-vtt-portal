package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.relay.FoundryRelayClient;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the card reads the recorded relay answers of {@code GET /world-info}. */
class WorldInfoRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The recorded answer, with the relay envelope. */
    private static final String ANSWER = """
        { "type": "world-info-result", "requestId": "world-info_1",
          "data": {
            "world": { "id": "test-world", "title": "Test World" },
            "paused": false,
            "system": { "id": "dnd5e", "title": "Dungeons & Dragons Fifth Edition", "version": "4.3.8" },
            "foundryVersion": "12.343",
            "modules": [
              { "id": "dae", "title": "DAE", "version": "12.0.29", "active": false },
              { "id": "foundry-rest-api", "title": "Foundry REST API", "version": "3.4.0", "active": true },
              { "id": "socketlib", "title": "socketlib", "version": "v1.1.4", "active": true } ],
            "users": [ { "id": "u1", "name": "Gamemaster", "role": 4, "isGM": true, "active": true } ],
            "activeScene": { "id": "s1", "name": "test-scene-updated" } } }
        """;

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String field(MessageEmbed embed, String name) {
        return embed.getFields().stream().filter(f -> name.equals(f.getName()))
            .map(MessageEmbed.Field::getValue).findFirst().orElse(null);
    }

    @Test
    @DisplayName("the card names the world, its system and its Foundry version")
    void readsTheRecordedAnswer() {
        MessageEmbed embed = Renderers.render(RenderKind.WORLD_INFO, RenderInput
            .of(FoundryRelayClient.unwrap(json(ANSWER))).withTitle("World information"))
            .embeds().get(0);

        assertEquals("Test World", embed.getTitle());
        assertEquals("Dungeons & Dragons Fifth Edition 4.3.8", field(embed, "Game system"));
        assertEquals("12.343", field(embed, "Foundry version"));
        assertEquals("test-scene-updated", field(embed, "Active scene"));
        assertEquals("1", field(embed, "Connected players"));
        assertEquals("2", field(embed, "Active modules"));
        assertEquals("No", field(embed, "Paused"));
        assertTrue(embed.isSendable());
    }

    @Test
    @DisplayName("the card reads only the keys of the module answer")
    void ignoresFlatKeys() {
        MessageEmbed embed = WorldInfoRenderer.render(json("""
            { "name": "Flat World", "systemTitle": "PF2e", "coreVersion": "11.315",
              "description": "<p>A long road.</p>", "players": [ {}, {} ] }
            """), "World information").embeds().get(0);

        assertEquals("World information", embed.getTitle());
        assertEquals("?", field(embed, "Game system"));
        assertEquals("?", field(embed, "Foundry version"));
        assertNull(field(embed, "Connected players"));
        assertNull(embed.getDescription());
    }
}
