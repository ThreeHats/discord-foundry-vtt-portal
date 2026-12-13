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

/** Proves that the answers to a player prompt read as one line per user. */
class PromptRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The status answer that the relay recorded for its documentation, one user and no answer yet. */
    private static final String RECORDED = """
        {"id": "prompt_1735689600000_0a1b2c3d", "kind": "prompt", "status": "pending",
         "visibility": "public", "messageId": "EXAMPLEID0000001", "createdAt": 1735689643000,
         "expiresAt": 1735689635000, "requested": 1, "responded": 0,
         "detail": {"question": "Which tunnel?", "options": ["Left", "Right"]},
         "responses": [{"targetId": "EXAMPLEID0000002", "targetName": "Gamemaster",
           "responded": false, "respondedBy": null, "respondedAt": null, "value": null}],
         "type": "player-prompt-status-result",
         "requestId": "player-prompt-status_1735689600000_1-0a1b2c3d"}
        """;

    /** A free text prompt after two of three users answered, one answer hidden by a gm-only card. */
    private static final String PARTLY = """
        {"data": {"id": "prompt_2", "kind": "prompt", "status": "pending",
         "requested": 3, "responded": 2,
         "detail": {"question": "What do you do?", "options": null},
         "responses": [
           {"targetName": "Sam", "responded": true, "respondedBy": "Gamemaster",
            "value": "I open\\nthe door"},
           {"targetName": "Alex", "responded": true, "respondedBy": null, "value": null},
           {"targetName": "Pip", "responded": false, "value": null}]}}
        """;

    private static MessageEmbed render(String answer) {
        try {
            JsonNode node = MAPPER.readTree(answer);
            return Renderers.render(RenderKind.PROMPT,
                RenderInput.of(node).withTitle("Read the answers to a prompt"))
                .embeds().get(0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("the recorded answer gives the question, the buttons and the user with no answer")
    void recordedAnswer() {
        MessageEmbed embed = render(RECORDED);

        assertEquals("Which tunnel?", embed.getTitle());
        assertEquals(EmbedFactory.COLOR_NORMAL, embed.getColor());
        assertEquals("Waiting. 0 of 1 answered.\nOptions: Left, Right\n\n- **Gamemaster**: no answer yet",
            embed.getDescription());
    }

    @Test
    @DisplayName("each user gets a line with the answer and who gave it, a hidden answer or a wait mark")
    void oneLinePerUser() {
        String description = render(PARTLY).getDescription();

        assertTrue(description.startsWith("Waiting. 2 of 3 answered.\nFree text answer."), description);
        assertTrue(description.contains("- **Sam**: \"I open the door\" (by Gamemaster)"), description);
        assertTrue(description.contains("- **Alex**: answered, answer hidden"), description);
        assertTrue(description.contains("- **Pip**: no answer yet"), description);
    }

    @Test
    @DisplayName("a complete prompt is green and an expired one is yellow")
    void colorFollowsTheStatus() {
        assertEquals(EmbedFactory.COLOR_SUCCESS, render(RECORDED.replace("\"pending\"", "\"answered\"")).getColor());
        assertEquals(EmbedFactory.COLOR_WARN, render(RECORDED.replace("\"pending\"", "\"expired\"")).getColor());
    }

    @Test
    @DisplayName("an answer with no responses falls back to the JSON summary")
    void otherShapeFallsBack() {
        MessageEmbed embed = render("{\"error\":\"Prompt not found\"}");

        assertEquals("Read the answers to a prompt", embed.getTitle());
        assertTrue(embed.getDescription().startsWith("```json"), embed.getDescription());
    }
}
