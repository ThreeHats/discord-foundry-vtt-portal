package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.EmbedBuilder;

/**
 * A JSON summary.
 *
 * <p>The menu uses this renderer when an overlay entry names none. A capability therefore
 * always shows something, and a missing overlay field is a plain gap on the screen instead
 * of a disappearance. That is the rule that keeps a capability from going missing in
 * silence.
 */
public final class RawRenderer {

    private RawRenderer() {}

    /** The room that the code block leaves for the JSON text. */
    public static final int MAX_BODY = EmbedLimits.MAX_DESCRIPTION - 20;

    /** Renders any answer as pretty JSON in a code block. */
    public static RenderResult render(JsonNode node, String title) {
        String body = fenceSafe(node == null ? "null" : node.toPrettyString());
        boolean cut = body.length() > MAX_BODY;
        EmbedBuilder eb = EmbedFactory.base(
            EmbedLimits.trim(title == null ? "Answer" : title, EmbedLimits.MAX_TITLE),
            EmbedFactory.COLOR_NORMAL);
        EmbedLimits.description(eb, "```json\n" + EmbedLimits.trim(body, MAX_BODY) + "\n```");
        if (cut) {
            eb.setFooter("The answer is " + body.length()
                + " characters. This card shows the first " + (MAX_BODY - 1) + ".");
        }
        return RenderResult.of(EmbedLimits.seal(eb));
    }

    /**
     * Puts a zero-width space into each pair of backticks, thus no run of three stays.
     *
     * <p>A string value in the answer can hold a code fence. Without the break, that fence
     * closes the code block early and Discord renders the rest of the JSON as markdown.
     */
    static String fenceSafe(String text) {
        return text.replace("``", "`\u200B`");
    }
}
