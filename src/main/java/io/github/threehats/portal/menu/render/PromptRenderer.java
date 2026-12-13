package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Markdown;
import net.dv8tion.jda.api.EmbedBuilder;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * The answers to a player prompt.
 *
 * <p>{@code GET /players/prompt/{promptId}} answers with one entry per user:
 *
 * <pre>{@code
 * { "id": "prompt_1735689600000_0a1b2c3d", "kind": "prompt", "status": "pending",
 *   "requested": 2, "responded": 1,
 *   "detail": { "question": "Which tunnel?", "options": ["Left", "Right"] },
 *   "responses": [
 *     { "targetName": "Sam", "responded": true, "respondedBy": "Sam", "value": "Left" },
 *     { "targetName": "Alex", "responded": false, "respondedBy": null, "value": null } ] }
 * }</pre>
 *
 * <p>The card gives one line per user: the answer and the user that gave it, or a wait mark.
 * A GM can answer for a user, thus the line names {@code respondedBy} when it is not the user.
 * For a gm-only prompt, the relay hides the answer from a caller that is not a GM. The line
 * then says that the user answered, with no answer. An answer with no {@code responses} array
 * falls back to {@link RawRenderer}.
 */
public final class PromptRenderer {

    private PromptRenderer() {}

    /** How many user lines the card shows before it counts the rest. */
    public static final int MAX_LINES = 25;

    /** The longest text of the option list. */
    public static final int MAX_OPTIONS_TEXT = 600;

    /** The longest name that one line shows. */
    public static final int MAX_NAME = 80;

    /** The room that the count of the lines that the card does not show needs. */
    private static final int MORE_ROOM = 40;

    /** The longest answer that one line shows. */
    public static final int MAX_ANSWER = 200;

    /** Renders one status answer. */
    public static RenderResult render(JsonNode answer, String title) {
        JsonNode node = body(answer);
        if (node == null) {
            return RawRenderer.render(answer, title);
        }
        JsonNode detail = node.path("detail");
        String question = text(detail, "question");
        String status = text(node, "status");

        EmbedBuilder eb = EmbedFactory.base(
            EmbedLimits.trim(question != null ? question : title == null ? "Player prompt" : title,
                EmbedLimits.MAX_TITLE),
            color(status));

        JsonNode responses = node.get("responses");
        int requested = node.path("requested").asInt(responses.size());
        int responded = node.path("responded").asInt(countResponded(responses));

        StringBuilder body = new StringBuilder();
        body.append(statusLine(status)).append(' ')
            .append(responded).append(" of ").append(requested).append(" answered.");
        List<String> options = options(detail.path("options"));
        body.append(options.isEmpty() ? "\nFree text answer."
            : "\nOptions: " + EmbedLimits.trim(String.join(", ", options), MAX_OPTIONS_TEXT));
        body.append("\n");
        int shown = 0;
        for (JsonNode one : responses) {
            String line = line(one);
            // The count of the rest must always fit, thus a line that leaves no room for it
            // does not go in.
            if (shown == MAX_LINES || body.length() + line.length() + MORE_ROOM > EmbedLimits.MAX_DESCRIPTION) {
                body.append("\n- and ").append(responses.size() - shown).append(" more");
                break;
            }
            body.append("\n- ").append(line);
            shown++;
        }
        EmbedLimits.description(eb, body.toString());
        return RenderResult.of(EmbedLimits.seal(eb));
    }

    /** The object that holds the {@code responses} array, or null when the answer has none. */
    private static JsonNode body(JsonNode answer) {
        if (answer == null) {
            return null;
        }
        for (JsonNode candidate : new JsonNode[] {answer, answer.path("data")}) {
            if (candidate.path("responses").isArray()) {
                return candidate;
            }
        }
        return null;
    }

    /** One user line: the name, then the answer, a hidden answer, or a wait mark. */
    static String line(JsonNode response) {
        String name = text(response, "targetName");
        if (name == null) {
            name = text(response, "targetId");
        }
        StringBuilder out = new StringBuilder("**")
            .append(name == null ? "Unknown user" : Markdown.escape(EmbedLimits.trim(name, MAX_NAME)))
            .append("**: ");
        if (!response.path("responded").asBoolean(false)) {
            return out.append("no answer yet").toString();
        }
        String value = text(response, "value");
        if (value == null) {
            out.append("answered, answer hidden");
        } else {
            out.append('"').append(EmbedLimits.trim(value.replaceAll("\\s+", " "), MAX_ANSWER)).append('"');
        }
        String by = text(response, "respondedBy");
        if (by != null) {
            out.append(" (by ").append(Markdown.escape(EmbedLimits.trim(by, MAX_NAME))).append(')');
        }
        return out.toString();
    }

    private static List<String> options(JsonNode node) {
        List<String> out = new ArrayList<>();
        for (JsonNode one : node) {
            if (one.isValueNode() && !one.asText().isBlank()) {
                out.add(one.asText().trim());
            }
        }
        return out;
    }

    private static int countResponded(JsonNode responses) {
        int count = 0;
        for (JsonNode one : responses) {
            if (one.path("responded").asBoolean(false)) {
                count++;
            }
        }
        return count;
    }

    private static String statusLine(String status) {
        if ("answered".equals(status)) {
            return "Complete.";
        }
        if ("expired".equals(status)) {
            return "Expired.";
        }
        return "Waiting.";
    }

    private static Color color(String status) {
        if ("answered".equals(status)) {
            return EmbedFactory.COLOR_SUCCESS;
        }
        if ("expired".equals(status)) {
            return EmbedFactory.COLOR_WARN;
        }
        return EmbedFactory.COLOR_NORMAL;
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        if (value == null || !value.isValueNode() || value.isNull()) {
            return null;
        }
        String text = value.asText().trim();
        return text.isEmpty() ? null : text;
    }
}
