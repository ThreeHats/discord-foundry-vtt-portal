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

/** Proves that the card reads the answers of {@code GET /dnd5e/concentration}. */
class ConcentrationRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String CONCENTRATING = """
        { "type": "get-concentration-result", "requestId": "get-concentration_1",
          "data": { "actorUuid": "Actor.a1", "isConcentrating": true, "spell": "Bless",
                    "effect": { "id": "e1", "name": "Concentrating", "origin": "Actor.a1.Item.i1" } } }
        """;

    /** The recorded answer of an actor with no concentration. */
    private static final String NOT_CONCENTRATING = """
        { "type": "get-concentration-result", "requestId": "get-concentration_1",
          "data": { "actorUuid": "Actor.EXAMPLEID0000001", "isConcentrating": false,
                    "effect": null, "spell": null } }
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
    @DisplayName("the card shows the actor, the spell and the save DC")
    void showsTheActorTheSpellAndTheDc() {
        JsonNode answer = json(CONCENTRATING);
        for (JsonNode node : new JsonNode[] {answer, FoundryRelayClient.unwrap(answer)}) {
            MessageEmbed embed = Renderers.render(RenderKind.CONCENTRATION, RenderInput.of(node)
                .withTitle("Concentration status").withSubject("Mira")).embeds().get(0);

            assertEquals("Concentration status", embed.getTitle());
            assertEquals("**Concentrating** on Bless", embed.getDescription());
            assertEquals("Mira", field(embed, "Actor"));
            assertEquals("Bless", field(embed, "Spell"));
            assertEquals(ConcentrationRenderer.SAVE_DC, field(embed, "Save DC"));
            assertTrue(embed.isSendable());
        }
    }

    @Test
    @DisplayName("an actor with no concentration gets one line, no DC and no actor UUID")
    void readsTheRecordedIdleAnswer() {
        MessageEmbed embed = ConcentrationRenderer.render(json(NOT_CONCENTRATING), null, null)
            .embeds().get(0);

        assertEquals("Concentration", embed.getTitle());
        assertEquals("Not concentrating.", embed.getDescription());
        assertNull(field(embed, "Actor"));
        assertNull(field(embed, "Save DC"));
    }

    @Test
    @DisplayName("an answer with no concentration flag gives the status card")
    void reportsAnUnknownAnswer() {
        MessageEmbed embed = ConcentrationRenderer.render(
            json("{ \"success\": false, \"error\": \"Actor not found\" }"), "Concentration", null)
            .embeds().get(0);

        assertEquals("Concentration", embed.getTitle());
        assertEquals("Actor not found", embed.getDescription());
    }
}
