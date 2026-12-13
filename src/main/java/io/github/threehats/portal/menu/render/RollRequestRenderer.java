package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Markdown;
import net.dv8tion.jda.api.EmbedBuilder;

import java.awt.Color;

/**
 * The status of a roll request.
 *
 * <p>{@code GET /rolls/request/{rollRequestId}} answers with one entry per actor:
 *
 * <pre>{@code
 * { "id": "rollreq_1735689600000_0a1b2c3d", "kind": "roll-request", "status": "pending",
 *   "requested": 2, "responded": 1,
 *   "detail": { "formula": "1d20 + @abilities.dex.mod", "label": "Dexterity check" },
 *   "responses": [
 *     { "targetName": "Vex", "responded": true, "value": { "total": 17, "formula": "1d20 + 3" } },
 *     { "targetName": "Orin", "responded": false, "value": null } ] }
 * }</pre>
 *
 * <p>The card gives one line per actor: the total when the actor rolled, or a wait mark.
 * For a gm-only request, the relay hides the value from a caller that is not a GM. The line
 * then says that the actor rolled, with no total. An answer with no {@code responses} array
 * falls back to {@link RawRenderer}.
 */
public final class RollRequestRenderer {

    private RollRequestRenderer() {}

    /** How many actor lines the card shows before it counts the rest. */
    public static final int MAX_LINES = 25;

    /** The longest name that one line shows. */
    public static final int MAX_NAME = 80;

    /** Renders one status answer. */
    public static RenderResult render(JsonNode answer, String title) {
        JsonNode node = body(answer);
        if (node == null) {
            return RawRenderer.render(answer, title);
        }
        JsonNode detail = node.path("detail");
        String label = text(detail, "label");
        String formula = text(detail, "formula");
        String status = text(node, "status");

        EmbedBuilder eb = EmbedFactory.base(
            EmbedLimits.trim(label != null ? label : title == null ? "Roll request" : title, EmbedLimits.MAX_TITLE),
            color(status));

        JsonNode responses = node.get("responses");
        int requested = node.path("requested").asInt(responses.size());
        int responded = node.path("responded").asInt(countResponded(responses));

        StringBuilder body = new StringBuilder();
        body.append(statusLine(status)).append(' ')
            .append(responded).append(" of ").append(requested).append(" rolled.");
        if (formula != null) {
            body.append("\nFormula: `").append(formula.replace("`", "'")).append('`');
        }
        body.append("\n");
        int shown = 0;
        for (JsonNode one : responses) {
            if (shown == MAX_LINES) {
                body.append("\n- and ").append(responses.size() - MAX_LINES).append(" more");
                break;
            }
            body.append("\n- ").append(line(one));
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

    /** One actor line: the name, then the total, a hidden total, or a wait mark. */
    static String line(JsonNode response) {
        String name = text(response, "targetName");
        if (name == null) {
            name = text(response, "targetId");
        }
        StringBuilder out = new StringBuilder("**")
            .append(name == null ? "Unknown actor" : Markdown.escape(EmbedLimits.trim(name, MAX_NAME)))
            .append("**: ");
        if (!response.path("responded").asBoolean(false)) {
            return out.append("not rolled yet").toString();
        }
        JsonNode total = response.path("value").path("total");
        if (total.isNumber()) {
            out.append("rolled **").append(total.asText()).append("**");
        } else {
            out.append("rolled, total hidden");
        }
        String by = text(response, "respondedBy");
        if (by != null) {
            out.append(" (by ").append(Markdown.escape(EmbedLimits.trim(by, MAX_NAME))).append(')');
        }
        return out.toString();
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
