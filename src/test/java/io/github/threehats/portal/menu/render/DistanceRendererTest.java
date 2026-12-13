package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.relay.FoundryRelayClient;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the card reads the recorded relay answers of {@code GET /measure-distance}. */
class DistanceRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The recorded answer. The relay keeps the module {@code data} level inside its own. */
    private static final String ANSWER = """
        { "type": "measure-distance-result", "requestId": "measure-distance_1",
          "data": { "distance": 35.35533905932738, "units": "ft",
                    "origin": { "x": 0, "y": 0 }, "target": { "x": 500, "y": 500 },
                    "sceneId": "s1" } }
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
    @DisplayName("the card shows the rounded distance in the grid units")
    void readsTheRecordedAnswer() {
        JsonNode answer = json(ANSWER);
        for (JsonNode node : new JsonNode[] {answer, FoundryRelayClient.unwrap(answer)}) {
            MessageEmbed embed = Renderers.render(RenderKind.DISTANCE, RenderInput
                .of(node).withTitle("Measure a distance")).embeds().get(0);

            assertEquals("Measure a distance", embed.getTitle());
            assertEquals("**35.4 ft**", embed.getDescription());
            assertEquals("x 0, y 0", field(embed, "From"));
            assertEquals("x 500, y 500", field(embed, "To"));
            assertTrue(embed.isSendable());
        }
    }

    @Test
    @DisplayName("an answer with no distance gives the status card")
    void reportsAnAnswerWithNoDistance() {
        MessageEmbed embed = DistanceRenderer.render(
            json("{ \"success\": false, \"error\": \"No active scene\" }"), "Measure a distance")
            .embeds().get(0);

        assertEquals("Measure a distance", embed.getTitle());
        assertEquals("No active scene", embed.getDescription());
    }
}
