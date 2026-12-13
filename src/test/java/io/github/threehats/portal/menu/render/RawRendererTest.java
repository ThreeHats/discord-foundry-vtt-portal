package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RawRendererTest {

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) {
            n++;
        }
        return n;
    }

    @Test
    void aFenceInsideAValueDoesNotCloseTheCodeBlock() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("content", "```js\nalert(1)\n```` and **bold**");

        MessageEmbed embed = RawRenderer.render(node, "Chat").embeds().get(0);

        assertEquals(2, count(embed.getDescription(), "```"), embed.getDescription());
    }

    @Test
    void theFooterGivesTheNumberOfCharactersThatTheCardShows() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("text", "x".repeat(RawRenderer.MAX_BODY * 2));

        MessageEmbed embed = RawRenderer.render(node, "Long").embeds().get(0);

        String description = embed.getDescription();
        String shown = description.substring("```json\n".length(),
            description.length() - "\n```".length() - EmbedLimits.ELLIPSIS.length());
        assertTrue(embed.getFooter().getText().endsWith("first " + shown.length() + "."),
            embed.getFooter().getText());
    }
}
