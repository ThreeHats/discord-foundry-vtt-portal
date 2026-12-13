package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the status of a roll request reads as one line per actor. */
class RollRequestRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The status answer that the relay recorded for its documentation, one actor and no roll yet. */
    private static final String RECORDED = """
        {"id": "rollreq_1735689600000_0a1b2c3d", "kind": "roll-request", "status": "pending",
         "visibility": "public", "messageId": "EXAMPLEID0000001", "createdAt": 1735689643000,
         "expiresAt": 1735689635000, "requested": 1, "responded": 0,
         "detail": {"formula": "1d20", "label": "Integration Perception Check"},
         "responses": [{"targetId": "Actor.EXAMPLEID0000002", "targetName": "Updated Test Actor",
           "responded": false, "respondedBy": null, "respondedAt": null, "value": null}],
         "type": "roll-request-status-result",
         "requestId": "roll-request-status_1735689600000_1-0a1b2c3d"}
        """;

    /** The same shape after two of three actors rolled, one of them through a gm-only card. */
    private static final String PARTLY = """
        {"data": {"id": "rollreq_2", "kind": "roll-request", "status": "pending",
         "requested": 3, "responded": 2,
         "detail": {"formula": "1d20 + @abilities.dex.mod", "label": "Dexterity check"},
         "responses": [
           {"targetName": "Vex", "responded": true, "respondedBy": "Sam",
            "value": {"total": 17, "formula": "1d20 + 3"}},
           {"targetName": "Orin", "responded": true, "respondedBy": null, "value": null},
           {"targetName": "Pip", "responded": false, "value": null}]}}
        """;

    private static MessageEmbed render(String answer) {
        try {
            JsonNode node = MAPPER.readTree(answer);
            return Renderers.render(RenderKind.ROLL_REQUEST,
                RenderInput.of(node).withTitle("Read a roll request"))
                .embeds().get(0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("the recorded answer names the actor that has not rolled")
    void recordedAnswer() {
        MessageEmbed embed = render(RECORDED);

        assertEquals("Integration Perception Check", embed.getTitle());
        assertEquals(EmbedFactory.COLOR_NORMAL, embed.getColor());
        assertEquals("Waiting. 0 of 1 rolled.\nFormula: `1d20`\n\n- **Updated Test Actor**: not rolled yet",
            embed.getDescription());
    }

    @Test
    @DisplayName("each actor gets a line with its total, a hidden total or a wait mark")
    void oneLinePerActor() {
        String description = render(PARTLY).getDescription();

        assertTrue(description.startsWith("Waiting. 2 of 3 rolled."), description);
        assertTrue(description.contains("- **Vex**: rolled **17** (by Sam)"), description);
        assertTrue(description.contains("- **Orin**: rolled, total hidden"), description);
        assertTrue(description.contains("- **Pip**: not rolled yet"), description);
    }

    @Test
    @DisplayName("a complete request is green and an expired one is yellow")
    void colorFollowsTheStatus() {
        assertEquals(EmbedFactory.COLOR_SUCCESS, render(RECORDED.replace("\"pending\"", "\"answered\"")).getColor());
        assertEquals(EmbedFactory.COLOR_WARN, render(RECORDED.replace("\"pending\"", "\"expired\"")).getColor());
    }

    @Test
    @DisplayName("an answer with no responses falls back to the JSON summary")
    void otherShapeFallsBack() {
        MessageEmbed embed = render("{\"error\":\"not found\"}");

        assertEquals("Read a roll request", embed.getTitle());
        assertTrue(embed.getDescription().startsWith("```json"), embed.getDescription());
    }
}
